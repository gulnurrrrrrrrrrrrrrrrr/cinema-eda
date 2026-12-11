package com.cinema.ticket.booking;

import com.cinema.common.events.EventTypes;
import com.cinema.common.events.NonRetryableEventException;
import com.cinema.common.events.Topics;
import com.cinema.common.outbox.OutboxWriter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Бронь и шаги саги бронирования (оркестратор - ticket-service).
 *
 *  1. POST /bookings: seat-service удерживает место (sync) -> бронь PENDING_PAYMENT + BookingCreated
 *  2. payment-service: PaymentSucceeded | PaymentFailed
 *  3. ticket-service: CONFIRMED + BookingConfirmed (seat-service продаёт место)
 *     или CANCELLED + BookingCancelled (компенсация: seat-service освобождает место,
 *     payment-service возвращает деньги, если списал)
 *  Таймаут: seat-service по расписанию снимает просроченные удержания -> SeatHoldExpired -> отмена.
 *
 * Каждое изменение статуса + событие пишутся в ОДНОЙ транзакции (transactional outbox).
 */
@Service
public class BookingService {

    private static final Logger log = LoggerFactory.getLogger(BookingService.class);

    /** Пишем BookingCreated версии 2 (с полем channel). Старые консьюмеры читают его как v1. */
    static final int BOOKING_CREATED_VERSION = 2;

    public record BookingCreated(UUID bookingId, long userId, long showId, String seat, BigDecimal amount,
                                 Instant holdExpiresAt, String channel) {
    }

    public record BookingConfirmed(UUID bookingId, long userId, long showId, String seat) {
    }

    public record BookingCancelled(UUID bookingId, long userId, long showId, String seat, String reason) {
    }

    private final BookingRepository bookings;
    private final OutboxWriter outbox;

    public BookingService(BookingRepository bookings, OutboxWriter outbox) {
        this.bookings = bookings;
        this.outbox = outbox;
    }

    @Transactional
    public Booking create(UUID bookingId, long userId, long showId, String seat, BigDecimal price,
                          String channel, Instant holdExpiresAt) {
        Booking booking = bookings.save(Booking.pending(bookingId, userId, showId, seat, price, channel, holdExpiresAt));
        outbox.write(Topics.BOOKING_EVENTS, EventTypes.BOOKING_CREATED, BOOKING_CREATED_VERSION, bookingId.toString(),
                new BookingCreated(bookingId, userId, showId, seat, price, holdExpiresAt, channel));
        log.info("Бронь {} создана: сеанс {}, место {}, {} ₸, статус PENDING_PAYMENT", bookingId, showId, seat, price);
        return booking;
    }

    // ---------- шаги саги (вызываются из BookingSagaListener внутри его транзакции) ----------

    @Transactional
    public void onPaymentSucceeded(UUID bookingId) {
        Booking b = load(bookingId);
        switch (b.getStatus()) {
            case Booking.PENDING_PAYMENT -> {
                b.confirm();
                outbox.write(Topics.BOOKING_EVENTS, EventTypes.BOOKING_CONFIRMED, 1, bookingId.toString(),
                        new BookingConfirmed(bookingId, b.getUserId(), b.getShowId(), b.getSeatLabel()));
                log.info("Сага: оплата прошла -> бронь {} CONFIRMED", bookingId);
            }
            case Booking.CANCELLED -> log.warn("Сага: оплата брони {} пришла после отмены ({}) - "
                    + "деньги вернёт payment-service по событию BookingCancelled", bookingId, b.getCancelReason());
            default -> log.info("Сага: бронь {} уже {}", bookingId, b.getStatus());
        }
    }

    @Transactional
    public void onPaymentFailed(UUID bookingId, String reason) {
        cancelIfPending(load(bookingId), "PAYMENT_FAILED", "оплата отклонена: " + reason);
    }

    @Transactional
    public void onSeatHoldExpired(UUID bookingId) {
        Booking b = load(bookingId);
        if (Booking.CONFIRMED.equals(b.getStatus())) {
            log.info("Сага: удержание брони {} истекло, но бронь уже подтверждена - seat-service продаст место "
                    + "по BookingConfirmed (или сообщит SeatAllocationFailed)", bookingId);
            return;
        }
        cancelIfPending(b, "HOLD_EXPIRED", "время удержания места истекло (таймаут оплаты)");
    }

    @Transactional
    public void onSeatAllocationFailed(UUID bookingId) {
        Booking b = load(bookingId);
        if (Booking.CANCELLED.equals(b.getStatus())) {
            return;
        }
        cancel(b, "SEAT_UNAVAILABLE", "место не удалось продать (занято другой бронью)");
    }

    private void cancelIfPending(Booking b, String reason, String text) {
        if (!Booking.PENDING_PAYMENT.equals(b.getStatus())) {
            log.info("Сага: бронь {} уже {}, отмена ({}) не нужна", b.getId(), b.getStatus(), reason);
            return;
        }
        cancel(b, reason, text);
    }

    private void cancel(Booking b, String reason, String text) {
        b.cancel(reason);
        outbox.write(Topics.BOOKING_EVENTS, EventTypes.BOOKING_CANCELLED, 1, b.getId().toString(),
                new BookingCancelled(b.getId(), b.getUserId(), b.getShowId(), b.getSeatLabel(), reason));
        log.warn("Сага: бронь {} CANCELLED - {} -> компенсация через BookingCancelled", b.getId(), text);
    }

    private Booking load(UUID bookingId) {
        return bookings.findById(bookingId)
                .orElseThrow(() -> new NonRetryableEventException("Бронь " + bookingId + " не найдена"));
    }
}
