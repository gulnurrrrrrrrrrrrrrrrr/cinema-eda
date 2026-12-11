package com.cinema.ticket.catalog;

import jakarta.persistence.*;

@Entity
@Table(name = "halls")
public class Hall {

    @Id
    private Long id;
    private Long cinemaId;
    private String name;
    private Integer rowsCount;
    private Integer seatsPerRow;

    protected Hall() {
    }

    public Long getId() { return id; }
    public Long getCinemaId() { return cinemaId; }
    public String getName() { return name; }
    public Integer getRowsCount() { return rowsCount; }
    public Integer getSeatsPerRow() { return seatsPerRow; }
}
