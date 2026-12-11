package com.cinema.payment;

import com.cinema.common.chaos.ChaosController;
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

import java.math.BigDecimal;
import java.util.UUID;

/**
 * payment-service - "старый" консьюмер в смысле эволюции схем: он знает только поля BookingCreated v1
 * (в BookingCreatedV1 нет поля channel из v2). Событие v2 читается без ошибок - лишние поля игнорируются.
 */
@Component
public class BookingEventsListener {

    private static final Logger log = LoggerFactory.getLogger(BookingEventsListener.class);

    /** Представление BookingCreated v1 (поле channel из v2 сюда сознательно не добавлено). */
    record BookingCreatedV1(UUID bookingId, long userId, long showId, String seat, BigDecimal amount) {
    }

    record BookingCancelled(UUID bookingId, String reason) {
    }

    private final EventParser parser;
    private final Inbox inbox;
    private final PaymentService payments;
    private final ObjectMapper mapper;

    public BookingEventsListener(EventParser parser, Inbox inbox, PaymentService payments, ObjectMapper mapper) {
        this.parser = parser;
        this.inbox = inbox;
        this.payments = payments;
        this.mapper = mapper;
    }

    @KafkaListener(topics = Topics.BOOKING_EVENTS, groupId = "payment-service")
    @Transactional
    public void on(String message) {
        EventEnvelope event = parser.parse(message);
        String type = event.eventType();
        if (!type.equals(EventTypes.BOOKING_CREATED) && !type.equals(EventTypes.BOOKING_CANCELLED)) {
            return;
        }
        log.info("Получено событие {} v{} (eventId={}, bookingId={})",
                type, event.schemaVersion(), event.eventId(), event.aggregateId());
        if (!inbox.firstTime(event)) {
            return;
        }
        if (type.equals(EventTypes.BOOKING_CREATED)) {
            ChaosController.maybeDelay(); // демонстрация "медленного платёжного шлюза"
            BookingCreatedV1 e = event.payloadAs(mapper, BookingCreatedV1.class);
            payments.charge(e.bookingId(), e.userId(), e.amount());
        } else {
            BookingCancelled e = event.payloadAs(mapper, BookingCancelled.class);
            payments.refundIfPaid(e.bookingId(), e.reason());
        }
    }
}
