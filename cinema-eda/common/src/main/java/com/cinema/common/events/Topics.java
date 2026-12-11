package com.cinema.common.events;

import java.util.List;

/** Топики Kafka. Ключ сообщения = бизнес-ключ, поэтому все события одной брони идут в одну партицию по порядку. */
public final class Topics {

    /** BookingCreated / BookingConfirmed / BookingCancelled, ключ = bookingId, продюсер ticket-service */
    public static final String BOOKING_EVENTS = "booking-events";
    /** PaymentSucceeded / PaymentFailed / PaymentRefunded, ключ = bookingId, продюсер payment-service */
    public static final String PAYMENT_EVENTS = "payment-events";
    /** SeatHoldExpired / SeatAllocationFailed, ключ = bookingId, продюсер seat-service */
    public static final String SEAT_EVENTS = "seat-events";
    /** ShowCreated (ключ showId) / MovieCreated (ключ movieId), продюсер ticket-service */
    public static final String CATALOG_EVENTS = "catalog-events";

    /** Суффикс dead-letter топиков: booking-events.DLT и т.д. */
    public static final String DLT_SUFFIX = ".DLT";

    public static final List<String> ALL = List.of(BOOKING_EVENTS, PAYMENT_EVENTS, SEAT_EVENTS, CATALOG_EVENTS);

    private Topics() {
    }
}
