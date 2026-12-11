package com.cinema.ticket.booking;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** Состояние circuit breaker вызова seat-service (для демонстрации отказов). */
@RestController
public class CircuitBreakerController {

    private final SeatClient seats;

    public CircuitBreakerController(SeatClient seats) {
        this.seats = seats;
    }

    @GetMapping("/admin/circuit-breaker")
    public Map<String, Object> state() {
        return seats.state();
    }
}
