package com.cinema.notification;

// Оба события (TicketBooked и SeatReserved) имеют одинаковые поля,
// поэтому для чтения используем один класс
public record BookingEvent(Long ticketId, Long userId, String movieTitle, String seatNumber, Integer price) {
}
