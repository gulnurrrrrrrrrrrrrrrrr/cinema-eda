package com.cinema.ticket;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class TicketServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(TicketServiceApplication.class, args);
    }

    // Топик создаётся автоматически при старте сервиса (если его ещё нет)
    @Bean
    public NewTopic ticketBookedTopic() {
        return new NewTopic("ticket-booked", 1, (short) 1);
    }
}
