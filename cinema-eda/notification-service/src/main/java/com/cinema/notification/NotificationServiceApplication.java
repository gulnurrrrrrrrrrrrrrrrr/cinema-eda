package com.cinema.notification;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** notification-service: только консьюмер, строит ленту уведомлений по всем событиям саги. */
@SpringBootApplication(scanBasePackages = "com.cinema")
public class NotificationServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(NotificationServiceApplication.class, args);
    }
}
