package com.cinema.ticket.catalog;

import jakarta.persistence.*;

@Entity
@Table(name = "movies")
public class Movie {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String title;
    private String genre;
    private Integer durationMin;
    private Integer releaseYear;

    protected Movie() {
    }

    public Movie(String title, String genre, Integer durationMin, Integer releaseYear) {
        this.title = title;
        this.genre = genre;
        this.durationMin = durationMin;
        this.releaseYear = releaseYear;
    }

    public Long getId() { return id; }
    public String getTitle() { return title; }
    public String getGenre() { return genre; }
    public Integer getDurationMin() { return durationMin; }
    public Integer getReleaseYear() { return releaseYear; }
}
