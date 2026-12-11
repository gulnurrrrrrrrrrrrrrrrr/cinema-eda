package com.cinema.seat;

// Входящее событие из топика ticket-booked
public record TicketBookedEvent(Long ticketId, Long userId, String movieTitle, String seatNumber, Integer price) {
}
