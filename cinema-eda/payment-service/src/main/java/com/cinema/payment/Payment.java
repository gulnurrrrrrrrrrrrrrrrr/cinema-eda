package com.cinema.payment;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "payments")
public class Payment {

    public static final String PAID = "PAID";
    public static final String FAILED = "FAILED";
    public static final String REFUNDED = "REFUNDED";

    @Id
    private UUID id;
    private UUID bookingId;
    private Long userId;
    private BigDecimal amount;
    private String status;
    private String failureReason;
    private Instant createdAt;
    private Instant updatedAt;

    protected Payment() {
    }

    public static Payment of(UUID bookingId, long userId, BigDecimal amount, String failureReason) {
        Payment p = new Payment();
        p.id = UUID.randomUUID();
        p.bookingId = bookingId;
        p.userId = userId;
        p.amount = amount;
        p.status = failureReason == null ? PAID : FAILED;
        p.failureReason = failureReason;
        p.createdAt = Instant.now();
        p.updatedAt = p.createdAt;
        return p;
    }

    public void refund() {
        status = REFUNDED;
        updatedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public UUID getBookingId() { return bookingId; }
    public Long getUserId() { return userId; }
    public BigDecimal getAmount() { return amount; }
    public String getStatus() { return status; }
    public String getFailureReason() { return failureReason; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
