package com.cinema.ticket.booking;

import com.cinema.common.db.DbRouting;
import com.cinema.ticket.catalog.CatalogService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@RestController
public class BookingController {

    private static final Logger log = LoggerFactory.getLogger(BookingController.class);
    private static final Set<String> CHANNELS = Set.of("WEB", "MOBILE", "BOX_OFFICE");

    public record BookingRequest(Long userId, Long showId, String seat, String channel) {
    }

    private final CatalogService catalog;
    private final SeatClient seats;
    private final BookingService bookings;
    private final BookingQueries queries;
    private final ReadYourWrites readYourWrites;

    public BookingController(CatalogService catalog, SeatClient seats, BookingService bookings,
                             BookingQueries queries, ReadYourWrites readYourWrites) {
        this.catalog = catalog;
        this.seats = seats;
        this.bookings = bookings;
        this.queries = queries;
        this.readYourWrites = readYourWrites;
    }

    /**
     * Шаг 1 саги. Синхронно удерживаем место в seat-service (там SELECT ... FOR UPDATE),
     * затем в одной транзакции сохраняем бронь + BookingCreated в outbox.
     * 201 - место удержано на 5 минут, ждём оплату; 409 - место занято; 503 - seat-service недоступен.
     */
    @PostMapping("/bookings")
    public ResponseEntity<Map<String, Object>> book(@RequestBody BookingRequest r) {
        if (r.userId() == null || r.userId() <= 0 || r.showId() == null || r.seat() == null
                || !r.seat().matches("^[A-Z][0-9]{1,2}$")) {
            throw new IllegalArgumentException("Нужны userId > 0, showId и seat вида A5");
        }
        String channel = r.channel() == null ? "WEB" : r.channel();
        if (!CHANNELS.contains(channel)) {
            throw new IllegalArgumentException("channel: WEB | MOBILE | BOX_OFFICE");
        }
        CatalogService.ShowForBooking show = catalog.showForBooking(r.showId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Сеанс " + r.showId() + " не найден"));
        if (show.startsAt().isBefore(Instant.now())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Сеанс " + r.showId() + " уже начался");
        }

        UUID bookingId = UUID.randomUUID();
        SeatClient.HoldResponse hold = seats.hold(bookingId, r.showId(), r.seat(), r.userId());
        Booking booking;
        try {
            booking = bookings.create(bookingId, r.userId(), r.showId(), r.seat(), show.price(), channel, hold.expiresAt());
        } catch (RuntimeException e) {
            log.error("Не удалось сохранить бронь {}: {} -> снимаем удержание места", bookingId, e.getMessage());
            seats.releaseQuietly(bookingId);
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Не удалось сохранить бронь, повторите");
        }
        readYourWrites.markWrite(r.userId());
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                "bookingId", booking.getId(),
                "status", booking.getStatus(),
                "showId", booking.getShowId(),
                "seat", booking.getSeatLabel(),
                "price", booking.getPrice(),
                "holdExpiresAt", hold.expiresAt()));
    }

    /** Статус брони - всегда с primary (клиент опрашивает результат своей же операции). */
    @GetMapping("/bookings/{id}")
    public BookingQueries.BookingView booking(@PathVariable UUID id) {
        return DbRouting.onPrimary(() -> queries.byId(id))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Бронь не найдена"));
    }

    /**
     * Брони пользователя.
     * consistency=auto (по умолчанию): если пользователь недавно бронировал - primary (read-your-writes), иначе реплика;
     * consistency=strong - всегда primary; consistency=eventual - всегда реплика (для демонстрации лага).
     */
    @GetMapping("/users/{userId}/bookings")
    public ResponseEntity<List<BookingQueries.BookingView>> userBookings(@PathVariable long userId,
                                                                        @RequestParam(defaultValue = "auto") String consistency,
                                                                        @RequestParam(defaultValue = "50") int limit) {
        boolean primary = switch (consistency) {
            case "strong" -> true;
            case "eventual" -> false;
            default -> readYourWrites.recentlyWrote(userId);
        };
        int safeLimit = Math.min(Math.max(limit, 1), 500);
        List<BookingQueries.BookingView> body = primary
                ? DbRouting.onPrimary(() -> queries.byUser(userId, safeLimit))
                : queries.byUser(userId, safeLimit);
        return ResponseEntity.ok()
                .header("X-Read-From", DbRouting.lastTarget())
                .header("X-Consistency", primary ? "read-your-writes(primary)" : "eventual(replica)")
                .body(body);
    }
}
