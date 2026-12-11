package com.cinema.ticket.report;

import com.cinema.ticket.report.ReportController.CinemaRevenue;
import com.cinema.ticket.report.ReportController.TopMovie;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.util.List;

/** SQL отчётов. readOnly = true => запросы уходят на реплику. */
@Service
public class ReportService {

    private final JdbcTemplate jdbc;

    public ReportService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public List<TopMovie> queryTopMovies(Timestamp from, Timestamp to, int limit) {
        return jdbc.query("""
                SELECT m.id, m.title, count(*) AS tickets, sum(b.price) AS revenue
                FROM bookings b
                JOIN shows s  ON s.id = b.show_id
                JOIN movies m ON m.id = s.movie_id
                WHERE b.status = 'CONFIRMED' AND b.created_at >= ? AND b.created_at < ?
                GROUP BY m.id, m.title
                ORDER BY revenue DESC
                LIMIT ?""",
                (rs, i) -> new TopMovie(rs.getLong(1), rs.getString(2), rs.getLong(3), rs.getBigDecimal(4)),
                from, to, limit);
    }

    @Transactional(readOnly = true)
    public List<CinemaRevenue> queryRevenue(Timestamp from, Timestamp to) {
        return jdbc.query("""
                SELECT c.id, c.name, c.city, count(*) AS tickets, sum(b.price) AS revenue
                FROM bookings b
                JOIN shows s   ON s.id = b.show_id
                JOIN halls h   ON h.id = s.hall_id
                JOIN cinemas c ON c.id = h.cinema_id
                WHERE b.status = 'CONFIRMED' AND b.created_at >= ? AND b.created_at < ?
                GROUP BY c.id, c.name, c.city
                ORDER BY revenue DESC""",
                (rs, i) -> new CinemaRevenue(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getLong(4),
                        rs.getBigDecimal(5)),
                from, to);
    }

}
