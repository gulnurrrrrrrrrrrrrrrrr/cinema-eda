package com.cinema.payment;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/payments")
public class PaymentController {

    private final PaymentRepository repository;

    public PaymentController(PaymentRepository repository) {
        this.repository = repository;
    }

    /** Последние 100 платежей (или платежи пользователя). */
    @GetMapping
    public List<Payment> list(@RequestParam(required = false) Long userId) {
        return userId == null ? repository.findTop100ByOrderByCreatedAtDesc()
                : repository.findTop100ByUserIdOrderByCreatedAtDesc(userId);
    }

    @GetMapping("/booking/{bookingId}")
    public Payment byBooking(@PathVariable UUID bookingId) {
        return repository.findByBookingId(bookingId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Платежа по брони нет"));
    }
}
