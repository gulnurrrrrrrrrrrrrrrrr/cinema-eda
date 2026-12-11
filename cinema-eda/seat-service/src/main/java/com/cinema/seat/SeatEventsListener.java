package com.cinema.seat;

import com.cinema.common.events.EventEnvelope;
import com.cinema.common.events.EventParser;
import com.cinema.common.events.EventTypes;
import com.cinema.common.events.Topics;
import com.cinema.common.inbox.Inbox;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/** seat-service как консьюмер: шаги саги (продать / освободить место) и создание мест нового сеанса. */
@Component
public class SeatEventsListener {

    private static final Logger log = LoggerFactory.getLogger(SeatEventsListener.class);

    /** Поля BookingConfirmed / BookingCancelled, которые нужны seat-service. */
    record BookingEvent(UUID bookingId, long userId, long showId, String seat, String reason) {
    }

    record ShowCreated(long showId, int rows, int seatsPerRow) {
    }

    private final EventParser parser;
    private final Inbox inbox;
    private final HoldService holds;
    private final ObjectMapper mapper;

    public SeatEventsListener(EventParser parser, Inbox inbox, HoldService holds, ObjectMapper mapper) {
        this.parser = parser;
        this.inbox = inbox;
        this.holds = holds;
        this.mapper = mapper;
    }

    @KafkaListener(topics = {Topics.BOOKING_EVENTS, Topics.CATALOG_EVENTS}, groupId = "seat-service")
    @Transactional
    public void on(String message) {
        EventEnvelope event = parser.parse(message);
        String type = event.eventType();
        if (!type.equals(EventTypes.BOOKING_CONFIRMED) && !type.equals(EventTypes.BOOKING_CANCELLED)
                && !type.equals(EventTypes.SHOW_CREATED)) {
            return; // BookingCreated, MovieCreated - не для seat-service
        }
        log.info("Получено событие {} (eventId={}, key={})", type, event.eventId(), event.aggregateId());
        if (!inbox.firstTime(event)) {
            return;
        }
        switch (type) {
            case EventTypes.BOOKING_CONFIRMED -> {
                BookingEvent e = event.payloadAs(mapper, BookingEvent.class);
                holds.sell(e.bookingId(), e.userId(), e.showId(), e.seat());
            }
            case EventTypes.BOOKING_CANCELLED -> {
                BookingEvent e = event.payloadAs(mapper, BookingEvent.class);
                holds.releaseForCancelledBooking(e.bookingId(), e.showId(), e.seat(), e.reason());
            }
            case EventTypes.SHOW_CREATED -> {
                ShowCreated e = event.payloadAs(mapper, ShowCreated.class);
                holds.createSeats(e.showId(), e.rows(), e.seatsPerRow());
            }
            default -> {
            }
        }
    }
}
