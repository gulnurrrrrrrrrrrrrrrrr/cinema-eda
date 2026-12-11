package com.cinema.payment;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** payment-service: оплата броней (имитация шлюза) и возвраты при отмене. */
@SpringBootApplication(scanBasePackages = "com.cinema")
public class PaymentServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(PaymentServiceApplication.class, args);
    }
}
