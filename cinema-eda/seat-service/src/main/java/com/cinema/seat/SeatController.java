package com.cinema.seat;

import com.cinema.common.cache.JsonCache;
import com.cinema.common.chaos.ChaosController;
import com.cinema.common.db.DbRouting;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;
import java.util.UUID;

@RestController
public class SeatController {

    public record HoldRequest(UUID bookingId, Long showId, String seat, Long userId) {
    }

    private final HoldService holds;
    private final SeatMapService seatMaps;

    public SeatController(HoldService holds, SeatMapService seatMaps) {
        this.holds = holds;
        this.seatMaps = seatMaps;
    }

    /** Синхронный вызов из ticket-service: удержать место на время оплаты. 201 / 409 / 404. */
    @PostMapping("/holds")
    public ResponseEntity<HoldService.HoldResult> hold(@RequestBody HoldRequest r) {
        ChaosController.maybeDelay(); // демонстрация "медленного сервиса"
        if (r.bookingId() == null || r.showId() == null || r.seat() == null || r.userId() == null) {
            throw new IllegalArgumentException("Нужны bookingId, showId, seat, userId");
        }
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(holds.hold(r.bookingId(), r.showId(), r.seat(), r.userId()));
    }

    @DeleteMapping("/holds/{bookingId}")
    public ResponseEntity<Void> release(@PathVariable UUID bookingId) {
        holds.releaseHold(bookingId);
        return ResponseEntity.noContent().build();
    }

    /** Карта мест сеанса + сводка доступности. */
    @GetMapping("/shows/{showId}/seats")
    public ResponseEntity<SeatMapService.SeatMap> seatMap(@PathVariable long showId) {
        SeatMapService.SeatMap map = seatMaps.seatMap(showId);
        String cache = JsonCache.lastResult();
        String from = "HIT".equals(cache) ? "redis" : DbRouting.lastTarget();
        if (map.total() == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Мест для сеанса " + showId + " нет");
        }
        return ResponseEntity.ok().header("X-Cache", cache).header("X-Read-From", from).body(map);
    }

    /** Демо таймаута саги: удержание считается истёкшим, задача освободит место в течение 5 с. */
    @PostMapping("/admin/holds/{bookingId}/expire-now")
    public Map<String, Object> expireNow(@PathVariable UUID bookingId) {
        int n = holds.expireNow(bookingId);
        if (n == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Активного удержания для брони нет");
        }
        return Map.of("bookingId", bookingId, "status", "удержание помечено истёкшим, задача освободит место");
    }
}
