package com.cinema.notification;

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
 * Подписан на ВСЕ топики саги. Это "новый" консьюмер в смысле эволюции схем:
 * он знает поле channel из BookingCreated v2, а для старых событий v1 подставляет значение по умолчанию.
 */
@Component
public class NotificationListener {

    private static final Logger log = LoggerFactory.getLogger(NotificationListener.class);

    /** Общий вид полей, которые встречаются в событиях саги (лишние игнорируются). */
    record SagaEvent(UUID bookingId, Long userId, Long showId, String seat, BigDecimal amount,
                     String reason, String channel) {
    }

    private final EventParser parser;
    private final Inbox inbox;
    private final NotificationRepository repository;
    private final ObjectMapper mapper;

    public NotificationListener(EventParser parser, Inbox inbox, NotificationRepository repository, ObjectMapper mapper) {
        this.parser = parser;
        this.inbox = inbox;
        this.repository = repository;
        this.mapper = mapper;
    }

    @KafkaListener(topics = {Topics.BOOKING_EVENTS, Topics.PAYMENT_EVENTS, Topics.SEAT_EVENTS},
            groupId = "notification-service")
    @Transactional
    public void on(String message) {
        EventEnvelope event = parser.parse(message);
        log.info("Получено событие {} v{} (eventId={}, key={})",
                event.eventType(), event.schemaVersion(), event.eventId(), event.aggregateId());
        if (!inbox.firstTime(event)) {
            return;
        }
        SagaEvent e = event.payloadAs(mapper, SagaEvent.class);
        String text = text(event.eventType(), e);
        if (text == null) {
            return;
        }
        repository.save(new Notification(event.eventId(), event.eventType(), e.bookingId(), e.userId(), text));
        log.info("Уведомление пользователю {}: {}", e.userId(), text);
    }

    private static String text(String type, SagaEvent e) {
        String b = "Бронь " + e.bookingId().toString().substring(0, 8);
        return switch (type) {
            case EventTypes.BOOKING_CREATED -> b + " создана: сеанс " + e.showId() + ", место " + e.seat()
                    + ", к оплате " + e.amount() + " ₸ (канал: " + (e.channel() != null ? e.channel() : "не указан, событие v1") + ")";
            case EventTypes.BOOKING_CONFIRMED -> b + " подтверждена, место " + e.seat() + " ваше";
            case EventTypes.BOOKING_CANCELLED -> b + " отменена: " + reason(e.reason());
            case EventTypes.PAYMENT_SUCCEEDED -> "Оплата " + e.amount() + " ₸ по брони " + short8(e) + " прошла";
            case EventTypes.PAYMENT_FAILED -> "Оплата по брони " + short8(e) + " отклонена: " + e.reason();
            case EventTypes.PAYMENT_REFUNDED -> "Возврат " + e.amount() + " ₸ по брони " + short8(e) + " выполнен";
            case EventTypes.SEAT_HOLD_EXPIRED -> "Время удержания места " + e.seat() + " по брони " + short8(e) + " истекло";
            case EventTypes.SEAT_ALLOCATION_FAILED -> "Место " + e.seat() + " по брони " + short8(e) + " не удалось закрепить";
            default -> null;
        };
    }

    private static String short8(SagaEvent e) {
        return e.bookingId().toString().substring(0, 8);
    }

    private static String reason(String r) {
        if (r == null) {
            return "без причины";
        }
        return switch (r) {
            case "PAYMENT_FAILED" -> "оплата не прошла";
            case "HOLD_EXPIRED" -> "время на оплату истекло";
            case "SEAT_UNAVAILABLE" -> "место недоступно, деньги будут возвращены";
            default -> r;
        };
    }
}
