package com.cinema.payment;

// Входящее событие из топика seat-reserved
public record SeatReservedEvent(Long ticketId, Long userId, String movieTitle, String seatNumber, Integer price) {
}
