package com.cinema.ticket;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * ticket-service: каталог (фильмы, сеансы), бронирования, оркестратор саги бронирования, отчёты.
 * scanBasePackages = "com.cinema" - подключаем компоненты общего модуля common.
 */
@SpringBootApplication(scanBasePackages = "com.cinema")
public class TicketServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(TicketServiceApplication.class, args);
    }
}
