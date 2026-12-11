package com.cinema.ticket.booking;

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

/**
 * Оркестратор саги слушает результаты оплаты и события мест.
 * Одна транзакция БД: inbox (дубликат?) + смена статуса брони + событие в outbox.
 * Ошибка -> откат всего -> Kafka повторит сообщение (retry с backoff) -> затем DLQ.
 */
@Component
public class BookingSagaListener {

    private static final Logger log = LoggerFactory.getLogger(BookingSagaListener.class);

    /** Нужен только bookingId и причина - остальные поля события игнорируем. */
    record SagaEvent(UUID bookingId, String reason) {
    }

    private final EventParser parser;
    private final Inbox inbox;
    private final BookingService saga;
    private final ObjectMapper mapper;

    public BookingSagaListener(EventParser parser, Inbox inbox, BookingService saga, ObjectMapper mapper) {
        this.parser = parser;
        this.inbox = inbox;
        this.saga = saga;
        this.mapper = mapper;
    }

    @KafkaListener(topics = {Topics.PAYMENT_EVENTS, Topics.SEAT_EVENTS}, groupId = "ticket-service")
    @Transactional
    public void on(String message) {
        EventEnvelope event = parser.parse(message);
        if (!isRelevant(event.eventType())) {
            return;
        }
        log.info("Получено событие {} (eventId={}, bookingId={})", event.eventType(), event.eventId(), event.aggregateId());
        if (!inbox.firstTime(event)) {
            return;
        }
        SagaEvent e = event.payloadAs(mapper, SagaEvent.class);
        switch (event.eventType()) {
            case EventTypes.PAYMENT_SUCCEEDED -> saga.onPaymentSucceeded(e.bookingId());
            case EventTypes.PAYMENT_FAILED -> saga.onPaymentFailed(e.bookingId(), e.reason());
            case EventTypes.SEAT_HOLD_EXPIRED -> saga.onSeatHoldExpired(e.bookingId());
            case EventTypes.SEAT_ALLOCATION_FAILED -> saga.onSeatAllocationFailed(e.bookingId());
            default -> {
            }
        }
    }

    private static boolean isRelevant(String type) {
        return switch (type) {
            case EventTypes.PAYMENT_SUCCEEDED, EventTypes.PAYMENT_FAILED,
                 EventTypes.SEAT_HOLD_EXPIRED, EventTypes.SEAT_ALLOCATION_FAILED -> true;
            default -> false; // PaymentRefunded - информационное, саге не нужно
        };
    }
}
