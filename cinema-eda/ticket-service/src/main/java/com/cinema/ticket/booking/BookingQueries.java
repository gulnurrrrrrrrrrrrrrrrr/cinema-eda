package com.cinema.ticket.booking;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Чтения броней. readOnly = true => по умолчанию реплика;
 * вызывающий код оборачивает в DbRouting.onPrimary(...) для read-your-writes.
 */
@Service
public class BookingQueries {

    public record BookingView(UUID id, long userId, long showId, String movieTitle, Instant showStartsAt,
                              String seat, BigDecimal price, String status, String cancelReason, String channel,
                              Instant holdExpiresAt, Instant createdAt) {
    }

    private static final String SELECT = """
            SELECT b.id, b.user_id, b.show_id, m.title, s.starts_at, b.seat_label, b.price, b.status,
                   b.cancel_reason, b.channel, b.hold_expires_at, b.created_at
            FROM bookings b
            JOIN shows s ON s.id = b.show_id
            JOIN movies m ON m.id = s.movie_id
            """;

    private static final RowMapper<BookingView> MAPPER = (rs, i) -> new BookingView(
            rs.getObject(1, UUID.class), rs.getLong(2), rs.getLong(3), rs.getString(4),
            rs.getTimestamp(5).toInstant(), rs.getString(6), rs.getBigDecimal(7), rs.getString(8),
            rs.getString(9), rs.getString(10),
            rs.getTimestamp(11) == null ? null : rs.getTimestamp(11).toInstant(),
            rs.getTimestamp(12).toInstant());

    private final JdbcTemplate jdbc;

    public BookingQueries(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Брони пользователя (индекс idx_bookings_user_created в каждой секции). */
    @Transactional(readOnly = true)
    public List<BookingView> byUser(long userId, int limit) {
        return jdbc.query(SELECT + " WHERE b.user_id = ? ORDER BY b.created_at DESC LIMIT ?", MAPPER, userId, limit);
    }

    @Transactional(readOnly = true)
    public Optional<BookingView> byId(UUID id) {
        return jdbc.query(SELECT + " WHERE b.id = ?", MAPPER, id).stream().findFirst();
    }
}
