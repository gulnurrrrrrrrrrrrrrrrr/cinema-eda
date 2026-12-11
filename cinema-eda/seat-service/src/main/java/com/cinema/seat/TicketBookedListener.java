package com.cinema.seat;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

import java.util.Optional;

@Component
public class TicketBookedListener {

    private static final Logger log = LoggerFactory.getLogger(TicketBookedListener.class);

    private final SeatRepository repository;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;

    public TicketBookedListener(SeatRepository repository, KafkaTemplate<String, String> kafkaTemplate,
                                ObjectMapper objectMapper) {
        this.repository = repository;
        this.kafkaTemplate = kafkaTemplate;
        this.objectMapper = objectMapper;
    }

    @KafkaListener(topics = "ticket-booked", groupId = "seat-service-group")
    public void onTicketBooked(String message) throws JsonProcessingException {
        log.info("Получено событие TicketBooked: {}", message);
        TicketBookedEvent event = objectMapper.readValue(message, TicketBookedEvent.class);

        // Проверяем место в своей БД
        Optional<Seat> found = repository.findBySeatNumber(event.seatNumber());
        if (found.isEmpty()) {
            log.warn("Отказ: место {} не существует (билет #{})", event.seatNumber(), event.ticketId());
            return;
        }
        Seat seat = found.get();
        if (!"FREE".equals(seat.getStatus())) {
            log.warn("Отказ: место {} уже занято (билет #{})", event.seatNumber(), event.ticketId());
            return;
        }

        // Место свободно -> резервируем
        seat.setStatus("RESERVED");
        seat.setTicketId(event.ticketId());
        repository.save(seat);
        log.info("Место {} зарезервировано для билета #{}", seat.getSeatNumber(), event.ticketId());

        // Публикуем событие SeatReserved
        SeatReservedEvent reserved = new SeatReservedEvent(event.ticketId(), event.userId(),
                event.movieTitle(), event.seatNumber(), event.price());
        String json = objectMapper.writeValueAsString(reserved);
        kafkaTemplate.send("seat-reserved", event.ticketId().toString(), json);
        log.info("Опубликовано событие SeatReserved в топик seat-reserved: {}", json);
    }
}
