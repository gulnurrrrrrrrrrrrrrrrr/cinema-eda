package com.cinema.seat;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** seat-service: места по сеансам, удержания с истечением, карта мест (Redis + реплика). */
@SpringBootApplication(scanBasePackages = "com.cinema")
public class SeatServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(SeatServiceApplication.class, args);
    }
}
