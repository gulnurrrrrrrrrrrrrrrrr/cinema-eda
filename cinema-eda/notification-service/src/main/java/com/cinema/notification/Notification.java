package com.cinema.notification;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

/** Таблица notifications в PostgreSQL (база notificationdb). */
@Entity
@Table(name = "notifications")
public class Notification {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private UUID eventId;
    private String eventType;
    private UUID bookingId;
    private Long userId;
    private String message;
    private Instant createdAt;

    protected Notification() {
    }

    public Notification(UUID eventId, String eventType, UUID bookingId, Long userId, String message) {
        this.eventId = eventId;
        this.eventType = eventType;
        this.bookingId = bookingId;
        this.userId = userId;
        this.message = message;
        this.createdAt = Instant.now();
    }

    public Long getId() { return id; }
    public UUID getEventId() { return eventId; }
    public String getEventType() { return eventType; }
    public UUID getBookingId() { return bookingId; }
    public Long getUserId() { return userId; }
    public String getMessage() { return message; }
    public Instant getCreatedAt() { return createdAt; }
}
