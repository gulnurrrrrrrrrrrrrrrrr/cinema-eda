package com.cinema.seat;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/seats")
public class SeatController {

    private final SeatRepository repository;

    public SeatController(SeatRepository repository) {
        this.repository = repository;
    }

    @GetMapping
    public List<Seat> getAll() {
        return repository.findAllByOrderByIdAsc();
    }
}
