package com.cinema.notification;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
public class NotificationListener {

    private static final Logger log = LoggerFactory.getLogger(NotificationListener.class);

    private final NotificationRepository repository;
    private final ObjectMapper objectMapper;

    public NotificationListener(NotificationRepository repository, ObjectMapper objectMapper) {
        this.repository = repository;
        this.objectMapper = objectMapper;
    }

    @KafkaListener(topics = "ticket-booked", groupId = "notification-service-group")
    public void onTicketBooked(String message) throws JsonProcessingException {
        log.info("Получено событие TicketBooked: {}", message);
        BookingEvent event = objectMapper.readValue(message, BookingEvent.class);
        save(event.ticketId(), "Билет #" + event.ticketId() + " на фильм \"" + event.movieTitle() + "\" забронирован");
    }

    @KafkaListener(topics = "seat-reserved", groupId = "notification-service-group")
    public void onSeatReserved(String message) throws JsonProcessingException {
        log.info("Получено событие SeatReserved: {}", message);
        BookingEvent event = objectMapper.readValue(message, BookingEvent.class);
        save(event.ticketId(), "Место " + event.seatNumber() + " зарезервировано для билета #" + event.ticketId());
    }

    private void save(Long ticketId, String text) {
        repository.save(new Notification(ticketId, text));
        log.info("Уведомление сохранено: {}", text);
    }
}
