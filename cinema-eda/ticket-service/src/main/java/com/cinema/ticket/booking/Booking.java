package com.cinema.ticket.booking;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Бронь (таблица bookings секционирована по created_at).
 * Статусы саги: PENDING_PAYMENT -> CONFIRMED | CANCELLED(reason).
 * @Version - optimistic locking: если два обработчика (например, "оплата прошла" и
 * "удержание истекло") одновременно меняют одну бронь, второй получит OptimisticLockException,
 * Kafka повторит событие, и оно обработается уже с актуальным статусом.
 */
@Entity
@Table(name = "bookings")
public class Booking {

    public static final String PENDING_PAYMENT = "PENDING_PAYMENT";
    public static final String CONFIRMED = "CONFIRMED";
    public static final String CANCELLED = "CANCELLED";

    @Id
    private UUID id;
    private Long userId;
    private Long showId;
    private String seatLabel;
    private BigDecimal price;
    private String status;
    private String cancelReason;
    private String channel;
    private Instant holdExpiresAt;
    private Instant createdAt;
    private Instant updatedAt;
    @Version
    private Integer version;

    protected Booking() {
    }

    public static Booking pending(UUID id, long userId, long showId, String seat, BigDecimal price,
                                  String channel, Instant holdExpiresAt) {
        Booking b = new Booking();
        b.id = id;
        b.userId = userId;
        b.showId = showId;
        b.seatLabel = seat;
        b.price = price;
        b.channel = channel;
        b.holdExpiresAt = holdExpiresAt;
        b.status = PENDING_PAYMENT;
        b.createdAt = Instant.now();
        b.updatedAt = b.createdAt;
        return b;
    }

    public void confirm() {
        status = CONFIRMED;
        updatedAt = Instant.now();
    }

    public void cancel(String reason) {
        status = CANCELLED;
        cancelReason = reason;
        updatedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public Long getUserId() { return userId; }
    public Long getShowId() { return showId; }
    public String getSeatLabel() { return seatLabel; }
    public BigDecimal getPrice() { return price; }
    public String getStatus() { return status; }
    public String getCancelReason() { return cancelReason; }
    public String getChannel() { return channel; }
    public Instant getHoldExpiresAt() { return holdExpiresAt; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public Integer getVersion() { return version; }
}
