package com.cinema.seat;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

/** Место конкретного сеанса: AVAILABLE -> HELD (ждём оплату) -> SOLD, или HELD -> AVAILABLE. */
@Entity
@Table(name = "show_seats")
public class ShowSeat {

    public static final String AVAILABLE = "AVAILABLE";
    public static final String HELD = "HELD";
    public static final String SOLD = "SOLD";

    @Id
    private Long id;
    private Long showId;
    private Integer seatId;
    private String seatLabel;
    private String status;
    private UUID bookingId;
    private Long userId;
    private Instant holdExpiresAt;
    private Instant updatedAt;
    @Version
    private Integer version;

    protected ShowSeat() {
    }

    public void hold(UUID bookingId, long userId, Instant expiresAt) {
        this.status = HELD;
        this.bookingId = bookingId;
        this.userId = userId;
        this.holdExpiresAt = expiresAt;
        this.updatedAt = Instant.now();
    }

    public void sell(UUID bookingId, long userId) {
        this.status = SOLD;
        this.bookingId = bookingId;
        this.userId = userId;
        this.holdExpiresAt = null;
        this.updatedAt = Instant.now();
    }

    public void release() {
        this.status = AVAILABLE;
        this.bookingId = null;
        this.userId = null;
        this.holdExpiresAt = null;
        this.updatedAt = Instant.now();
    }

    public boolean ownedBy(UUID booking) {
        return booking != null && booking.equals(bookingId);
    }

    public Long getId() { return id; }
    public Long getShowId() { return showId; }
    public Integer getSeatId() { return seatId; }
    public String getSeatLabel() { return seatLabel; }
    public String getStatus() { return status; }
    public UUID getBookingId() { return bookingId; }
    public Long getUserId() { return userId; }
    public Instant getHoldExpiresAt() { return holdExpiresAt; }
}
