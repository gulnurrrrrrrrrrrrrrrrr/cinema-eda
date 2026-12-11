package com.cinema.ticket;

// Событие "билет забронирован" -> топик ticket-booked
public record TicketBookedEvent(Long ticketId, Long userId, String movieTitle, String seatNumber, Integer price) {
}
