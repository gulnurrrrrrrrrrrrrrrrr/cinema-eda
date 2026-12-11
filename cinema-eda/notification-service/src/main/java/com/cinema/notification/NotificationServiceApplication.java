package com.cinema.notification;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class NotificationServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(NotificationServiceApplication.class, args);
    }

    // Топики создаются автоматически при старте сервиса (если их ещё нет)
    @Bean
    public NewTopic ticketBookedTopic() {
        return new NewTopic("ticket-booked", 1, (short) 1);
    }

    @Bean
    public NewTopic seatReservedTopic() {
        return new NewTopic("seat-reserved", 1, (short) 1);
    }
}
