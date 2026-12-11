package com.cinema.seat;

// Исходящее событие "место зарезервировано" -> топик seat-reserved
public record SeatReservedEvent(Long ticketId, Long userId, String movieTitle, String seatNumber, Integer price) {
}
