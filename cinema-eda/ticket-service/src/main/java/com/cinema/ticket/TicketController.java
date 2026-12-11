package com.cinema.ticket;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/tickets")
public class TicketController {

    private static final Logger log = LoggerFactory.getLogger(TicketController.class);

    private final TicketRepository repository;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;

    public TicketController(TicketRepository repository, KafkaTemplate<String, String> kafkaTemplate,
                            ObjectMapper objectMapper) {
        this.repository = repository;
        this.kafkaTemplate = kafkaTemplate;
        this.objectMapper = objectMapper;
    }

    @PostMapping
    public Ticket bookTicket(@RequestBody Ticket request) throws JsonProcessingException {
        // 1. Сохраняем билет в свою БД со статусом PENDING
        request.setId(null);
        request.setStatus("PENDING");
        Ticket ticket = repository.save(request);
        log.info("Билет #{} сохранён в БД со статусом PENDING", ticket.getId());

        // 2. Публикуем событие TicketBooked в Kafka (асинхронно, сервис не ждёт ответа)
        TicketBookedEvent event = new TicketBookedEvent(ticket.getId(), ticket.getUserId(),
                ticket.getMovieTitle(), ticket.getSeatNumber(), ticket.getPrice());
        String json = objectMapper.writeValueAsString(event);
        kafkaTemplate.send("ticket-booked", ticket.getId().toString(), json);
        log.info("Опубликовано событие TicketBooked в топик ticket-booked: {}", json);

        return ticket;
    }

    @GetMapping
    public List<Ticket> getAll() {
        return repository.findAll();
    }
}
