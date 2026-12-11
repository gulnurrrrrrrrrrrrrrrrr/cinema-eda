package com.cinema.seat;

import com.cinema.common.cache.JsonCache;
import com.cinema.common.events.EventTypes;
import com.cinema.common.events.NonRetryableEventException;
import com.cinema.common.events.Topics;
import com.cinema.common.outbox.OutboxWriter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Управление местами.
 *
 * Защита от двойного бронирования: READ COMMITTED + SELECT ... FOR UPDATE на строку места.
 * Почему не SERIALIZABLE: конфликт всегда на ОДНОЙ известной строке, блокировка строки
 * даёт ту же гарантию без ошибок сериализации и повторов всей транзакции; остальные места
 * при этом бронируются параллельно. Дополнительная страховка - UNIQUE(show_id, seat_id)
 * и CHECK-ограничения статуса в схеме.
 */
@Service
public class HoldService {

    private static final Logger log = LoggerFactory.getLogger(HoldService.class);

    public record HoldResult(UUID bookingId, long showId, String seat, String status, Instant expiresAt) {
    }

    public record SeatHoldExpired(UUID bookingId, long userId, long showId, String seat) {
    }

    public record SeatAllocationFailed(UUID bookingId, long userId, long showId, String seat, String reason) {
    }

    private final ShowSeatRepository seats;
    private final OutboxWriter outbox;
    private final JsonCache cache;
    private final JdbcTemplate jdbc;
    private final Duration holdDuration;

    public HoldService(ShowSeatRepository seats, OutboxWriter outbox, JsonCache cache, JdbcTemplate jdbc,
                       @Value("${seat.hold-duration}") Duration holdDuration) {
        this.seats = seats;
        this.outbox = outbox;
        this.cache = cache;
        this.jdbc = jdbc;
        this.holdDuration = holdDuration;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public HoldResult hold(UUID bookingId, long showId, String seatLabel, long userId) {
        ShowSeat seat = seats.lockSeat(showId, seatLabel)                       // <-- FOR UPDATE
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "Место " + seatLabel + " сеанса " + showId + " не найдено"));
        if (seat.ownedBy(bookingId)) {
            // повтор того же запроса (retry после таймаута) - идемпотентно возвращаем тот же результат
            log.info("Повторный запрос удержания {} для брони {} - уже {}", seatLabel, bookingId, seat.getStatus());
            return result(seat);
        }
        if (!ShowSeat.AVAILABLE.equals(seat.getStatus())) {
            log.warn("Отказ: место {} сеанса {} уже {} (бронь {} отклонена)", seatLabel, showId, seat.getStatus(), bookingId);
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Место " + seatLabel + " уже занято");
        }
        seat.hold(bookingId, userId, Instant.now().plus(holdDuration));
        seats.save(seat);
        cache.evictAfterCommit(SeatMapService.key(showId));
        log.info("Место {} сеанса {} удержано для брони {} до {}", seatLabel, showId, bookingId, seat.getHoldExpiresAt());
        return result(seat);
    }

    /** Компенсация из ticket-service, если бронь не сохранилась. */
    @Transactional
    public boolean releaseHold(UUID bookingId) {
        return seats.lockByBooking(bookingId)
                .filter(s -> ShowSeat.HELD.equals(s.getStatus()))
                .map(s -> {
                    s.release();
                    cache.evictAfterCommit(SeatMapService.key(s.getShowId()));
                    log.info("Удержание места {} (бронь {}) снято по запросу", s.getSeatLabel(), bookingId);
                    return true;
                }).orElse(false);
    }

    /** BookingConfirmed: продать место. */
    @Transactional
    public void sell(UUID bookingId, long userId, long showId, String seatLabel) {
        ShowSeat seat = seats.lockSeat(showId, seatLabel)
                .orElseThrow(() -> new NonRetryableEventException("Место " + seatLabel + " сеанса " + showId + " не найдено"));
        if (seat.ownedBy(bookingId)) {
            if (ShowSeat.HELD.equals(seat.getStatus())) {
                seat.sell(bookingId, userId);
                log.info("Место {} сеанса {} ПРОДАНО по брони {}", seatLabel, showId, bookingId);
            }
        } else if (ShowSeat.AVAILABLE.equals(seat.getStatus())) {
            // удержание успело истечь, но место никто не занял - продаём
            seat.sell(bookingId, userId);
            log.info("Удержание брони {} истекло, но место {} свободно - ПРОДАНО", bookingId, seatLabel);
        } else {
            outbox.write(Topics.SEAT_EVENTS, EventTypes.SEAT_ALLOCATION_FAILED, 1, bookingId.toString(),
                    new SeatAllocationFailed(bookingId, userId, showId, seatLabel, "место занято бронью " + seat.getBookingId()));
            log.warn("Место {} уже занято другой бронью - SeatAllocationFailed для {}", seatLabel, bookingId);
            return;
        }
        seats.save(seat);
        cache.evictAfterCommit(SeatMapService.key(showId));
    }

    /** BookingCancelled: компенсация - освободить место, если оно принадлежит этой брони. */
    @Transactional
    public void releaseForCancelledBooking(UUID bookingId, long showId, String seatLabel, String reason) {
        ShowSeat seat = seats.lockSeat(showId, seatLabel).orElse(null);
        if (seat == null || !seat.ownedBy(bookingId)) {
            log.info("Бронь {} отменена ({}), место {} ей уже не принадлежит - освобождать нечего", bookingId, reason, seatLabel);
            return;
        }
        seat.release();
        seats.save(seat);
        cache.evictAfterCommit(SeatMapService.key(showId));
        log.info("Компенсация: бронь {} отменена ({}) -> место {} сеанса {} освобождено", bookingId, reason, seatLabel, showId);
    }

    /** Таймаут саги: снимаем просроченные удержания и сообщаем об этом событием SeatHoldExpired. */
    @Transactional
    public int releaseExpiredHolds() {
        List<ShowSeat> expired = seats.lockExpiredHolds(100);
        for (ShowSeat seat : expired) {
            UUID bookingId = seat.getBookingId();
            long userId = seat.getUserId() == null ? 1 : seat.getUserId();
            seat.release();
            seats.save(seat);
            outbox.write(Topics.SEAT_EVENTS, EventTypes.SEAT_HOLD_EXPIRED, 1, bookingId.toString(),
                    new SeatHoldExpired(bookingId, userId, seat.getShowId(), seat.getSeatLabel()));
            cache.evictAfterCommit(SeatMapService.key(seat.getShowId()));
            log.warn("Удержание места {} сеанса {} (бронь {}) истекло -> место освобождено, SeatHoldExpired",
                    seat.getSeatLabel(), seat.getShowId(), bookingId);
        }
        return expired.size();
    }

    /** ShowCreated: создать места нового сеанса. ON CONFLICT DO NOTHING - повтор события безопасен. */
    @Transactional
    public int createSeats(long showId, int rows, int seatsPerRow) {
        int created = jdbc.update("""
                INSERT INTO show_seats (show_id, seat_id, seat_label, status)
                SELECT ?, (r - 1) * ? + n, chr(64 + r) || n, 'AVAILABLE'
                FROM generate_series(1, ?) AS r, generate_series(1, ?) AS n
                ON CONFLICT (show_id, seat_id) DO NOTHING""", showId, seatsPerRow, rows, seatsPerRow);
        cache.evictAfterCommit(SeatMapService.key(showId));
        log.info("Для сеанса {} создано {} мест ({} рядов x {})", showId, created, rows, seatsPerRow);
        return created;
    }

    /** Для демонстрации таймаута: сделать удержание просроченным прямо сейчас (дальше работает обычная задача). */
    @Transactional
    public int expireNow(UUID bookingId) {
        return jdbc.update("""
                UPDATE show_seats SET hold_expires_at = now() - interval '1 second'
                WHERE booking_id = ? AND status = 'HELD'""", bookingId);
    }

    private static HoldResult result(ShowSeat s) {
        return new HoldResult(s.getBookingId(), s.getShowId(), s.getSeatLabel(), s.getStatus(), s.getHoldExpiresAt());
    }
}
