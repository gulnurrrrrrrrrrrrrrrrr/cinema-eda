package com.cinema.ticket.report;

import com.cinema.common.db.DbRouting;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

/**
 * Аналитика продаж (читается с реплики, чтобы тяжёлые запросы не мешали бронированию).
 * Фильтр по created_at => partition pruning: Postgres читает только секции нужных месяцев.
 */
@RestController
public class ReportController {

    public record TopMovie(long movieId, String title, long tickets, BigDecimal revenue) {
    }

    public record CinemaRevenue(long cinemaId, String cinema, String city, long tickets, BigDecimal revenue) {
    }

    private final ReportService self;

    public ReportController(ReportService reports) {
        this.self = reports;
    }

    @GetMapping("/reports/top-movies")
    public ResponseEntity<List<TopMovie>> topMovies(@RequestParam(required = false) LocalDate from,
                                                    @RequestParam(required = false) LocalDate to,
                                                    @RequestParam(defaultValue = "10") int limit) {
        List<TopMovie> body = self.queryTopMovies(start(from), end(to), Math.min(Math.max(limit, 1), 100));
        return ResponseEntity.ok().header("X-Read-From", DbRouting.lastTarget()).body(body);
    }

    @GetMapping("/reports/revenue-by-cinema")
    public ResponseEntity<List<CinemaRevenue>> revenueByCinema(@RequestParam(required = false) LocalDate from,
                                                               @RequestParam(required = false) LocalDate to) {
        List<CinemaRevenue> body = self.queryRevenue(start(from), end(to));
        return ResponseEntity.ok().header("X-Read-From", DbRouting.lastTarget()).body(body);
    }

    private static Timestamp start(LocalDate from) {
        LocalDate d = from != null ? from : LocalDate.now().minusDays(30);
        return Timestamp.from(d.atStartOfDay().toInstant(ZoneOffset.UTC));
    }

    private static Timestamp end(LocalDate to) {
        LocalDate d = to != null ? to : LocalDate.now();
        return Timestamp.from(d.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC));
    }
}
