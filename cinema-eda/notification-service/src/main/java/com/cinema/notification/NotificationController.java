package com.cinema.notification;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/notifications")
public class NotificationController {

    private final NotificationRepository repository;

    public NotificationController(NotificationRepository repository) {
        this.repository = repository;
    }

    /** Последние 100 уведомлений, либо по пользователю, либо по брони. */
    @GetMapping
    public List<Notification> list(@RequestParam(required = false) Long userId,
                                   @RequestParam(required = false) UUID bookingId) {
        if (bookingId != null) {
            return repository.findByBookingIdOrderById(bookingId);
        }
        if (userId != null) {
            return repository.findTop100ByUserIdOrderByCreatedAtDesc(userId);
        }
        return repository.findTop100ByOrderByIdDesc();
    }
}
