package com.cinema.payment;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
public class SeatReservedListener {

    private static final Logger log = LoggerFactory.getLogger(SeatReservedListener.class);

    private final PaymentRepository repository;
    private final ObjectMapper objectMapper;

    public SeatReservedListener(PaymentRepository repository, ObjectMapper objectMapper) {
        this.repository = repository;
        this.objectMapper = objectMapper;
    }

    @KafkaListener(topics = "seat-reserved", groupId = "payment-service-group")
    public void onSeatReserved(String message) throws JsonProcessingException {
        log.info("Получено событие SeatReserved: {}", message);
        SeatReservedEvent event = objectMapper.readValue(message, SeatReservedEvent.class);

        // Имитация оплаты: сразу создаём платёж со статусом PAID
        Payment payment = new Payment();
        payment.setTicketId(event.ticketId());
        payment.setUserId(event.userId());
        payment.setAmount(event.price());
        payment.setStatus("PAID");
        repository.save(payment);
        log.info("Платёж #{} на сумму {} за билет #{} создан со статусом PAID",
                payment.getId(), payment.getAmount(), event.ticketId());
    }
}
