package com.cinema.common.events;

/** Все бизнес-события системы. */
public final class EventTypes {

    public static final String BOOKING_CREATED = "BookingCreated";
    public static final String BOOKING_CONFIRMED = "BookingConfirmed";
    public static final String BOOKING_CANCELLED = "BookingCancelled";

    public static final String PAYMENT_SUCCEEDED = "PaymentSucceeded";
    public static final String PAYMENT_FAILED = "PaymentFailed";
    public static final String PAYMENT_REFUNDED = "PaymentRefunded";

    public static final String SEAT_HOLD_EXPIRED = "SeatHoldExpired";
    public static final String SEAT_ALLOCATION_FAILED = "SeatAllocationFailed";

    public static final String SHOW_CREATED = "ShowCreated";
    public static final String MOVIE_CREATED = "MovieCreated";

    private EventTypes() {
    }
}
