package com.cinema.seat;

import org.apache.kafka.clients.admin.NewTopic;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class SeatServiceApplication {

    private static final Logger log = LoggerFactory.getLogger(SeatServiceApplication.class);

    public static void main(String[] args) {
        SpringApplication.run(SeatServiceApplication.class, args);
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

    // При старте создаём места A1-A10 и B1-B10 со статусом FREE (если таблица пустая)
    @Bean
    public CommandLineRunner initSeats(SeatRepository repository) {
        return args -> {
            if (repository.count() == 0) {
                for (String row : new String[]{"A", "B"}) {
                    for (int i = 1; i <= 10; i++) {
                        Seat seat = new Seat();
                        seat.setSeatNumber(row + i);
                        seat.setStatus("FREE");
                        repository.save(seat);
                    }
                }
                log.info("Созданы места A1-A10 и B1-B10 со статусом FREE");
            }
        };
    }
}
