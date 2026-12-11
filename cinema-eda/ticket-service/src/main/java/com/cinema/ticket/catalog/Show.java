package com.cinema.ticket.catalog;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "shows")
public class Show {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long movieId;
    private Long hallId;
    private Instant startsAt;
    private BigDecimal basePrice;

    protected Show() {
    }

    public Show(Long movieId, Long hallId, Instant startsAt, BigDecimal basePrice) {
        this.movieId = movieId;
        this.hallId = hallId;
        this.startsAt = startsAt;
        this.basePrice = basePrice;
    }

    public Long getId() { return id; }
    public Long getMovieId() { return movieId; }
    public Long getHallId() { return hallId; }
    public Instant getStartsAt() { return startsAt; }
    public BigDecimal getBasePrice() { return basePrice; }
}
