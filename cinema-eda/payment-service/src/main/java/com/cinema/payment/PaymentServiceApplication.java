package com.cinema.payment;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class PaymentServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(PaymentServiceApplication.class, args);
    }

    // Топик создаётся автоматически при старте сервиса (если его ещё нет)
    @Bean
    public NewTopic seatReservedTopic() {
        return new NewTopic("seat-reserved", 1, (short) 1);
    }
}
