package com.cinema.ticket.catalog;

import com.cinema.common.cache.JsonCache;
import com.cinema.common.events.EventTypes;
import com.cinema.common.events.Topics;
import com.cinema.common.outbox.OutboxWriter;
import com.fasterxml.jackson.core.type.TypeReference;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

@Service
public class CatalogService {

    public static final String MOVIES_CACHE_KEY = "movies:all";

    public record MovieDto(long id, String title, String genre, int durationMin, int releaseYear) {
    }

    public record ShowDto(long id, long movieId, String movieTitle, long hallId, String hall, String cinema,
                          String city, Instant startsAt, BigDecimal basePrice) {
    }

    public record CinemaDto(long id, String name, String city, long halls) {
    }

    /** Данные сеанса, нужные для бронирования. */
    public record ShowForBooking(long id, Instant startsAt, BigDecimal price) {
    }

    public record MovieCreated(long movieId, String title) {
    }

    public record ShowCreated(long showId, long movieId, long hallId, Instant startsAt, int rows, int seatsPerRow) {
    }

    private final JdbcTemplate jdbc;
    private final JsonCache cache;
    private final OutboxWriter outbox;
    private final MovieRepository movies;
    private final ShowRepository shows;
    private final HallRepository halls;

    public CatalogService(JdbcTemplate jdbc, JsonCache cache, OutboxWriter outbox,
                          MovieRepository movies, ShowRepository shows, HallRepository halls) {
        this.jdbc = jdbc;
        this.cache = cache;
        this.outbox = outbox;
        this.movies = movies;
        this.shows = shows;
        this.halls = halls;
    }

    /** Список фильмов: Redis -> (промах) -> реплика. Инвалидируется событием MovieCreated. */
    @Transactional(readOnly = true)
    public List<MovieDto> movies() {
        return cache.get(MOVIES_CACHE_KEY, new TypeReference<List<MovieDto>>() {
        }, Duration.ofMinutes(10), () -> jdbc.query(
                "SELECT id, title, genre, duration_min, release_year FROM movies ORDER BY title",
                (rs, i) -> new MovieDto(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getInt(4), rs.getInt(5))));
    }

    /** Сеансы на дату (и опционально по фильму) - чтение с реплики. */
    @Transactional(readOnly = true)
    public List<ShowDto> shows(Long movieId, LocalDate date) {
        Instant from = date.atStartOfDay().toInstant(ZoneOffset.UTC);
        Instant to = date.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC);
        return jdbc.query("""
                SELECT s.id, s.movie_id, m.title, s.hall_id, h.name, c.name, c.city, s.starts_at, s.base_price
                FROM shows s
                JOIN movies m ON m.id = s.movie_id
                JOIN halls h ON h.id = s.hall_id
                JOIN cinemas c ON c.id = h.cinema_id
                WHERE s.starts_at >= ? AND s.starts_at < ?
                  AND (?::bigint IS NULL OR s.movie_id = ?)
                ORDER BY s.starts_at, s.id""",
                (rs, i) -> new ShowDto(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getLong(4), rs.getString(5),
                        rs.getString(6), rs.getString(7), rs.getTimestamp(8).toInstant(), rs.getBigDecimal(9)),
                java.sql.Timestamp.from(from), java.sql.Timestamp.from(to), movieId, movieId);
    }

    @Transactional(readOnly = true)
    public List<CinemaDto> cinemas() {
        return jdbc.query("""
                SELECT c.id, c.name, c.city, count(h.id)
                FROM cinemas c LEFT JOIN halls h ON h.cinema_id = c.id
                GROUP BY c.id ORDER BY c.id""",
                (rs, i) -> new CinemaDto(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getLong(4)));
    }

    /** Без транзакции => primary (бронирование должно видеть актуальные данные). */
    public Optional<ShowForBooking> showForBooking(long showId) {
        return jdbc.query("SELECT id, starts_at, base_price FROM shows WHERE id = ?",
                (rs, i) -> new ShowForBooking(rs.getLong(1), rs.getTimestamp(2).toInstant(), rs.getBigDecimal(3)),
                showId).stream().findFirst();
    }

    @Transactional
    public Movie createMovie(String title, String genre, int durationMin, int releaseYear) {
        try {
            Movie movie = movies.saveAndFlush(new Movie(title, genre, durationMin, releaseYear));
            outbox.write(Topics.CATALOG_EVENTS, EventTypes.MOVIE_CREATED, 1, String.valueOf(movie.getId()),
                    new MovieCreated(movie.getId(), movie.getTitle()));
            return movie;
        } catch (DataIntegrityViolationException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Фильм уже существует или данные некорректны");
        }
    }

    /** Новый сеанс: seat-service получит ShowCreated и создаст места (rows x seatsPerRow). */
    @Transactional
    public Show createShow(long movieId, long hallId, Instant startsAt, BigDecimal basePrice) {
        if (!movies.existsById(movieId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Фильм " + movieId + " не найден");
        }
        Hall hall = halls.findById(hallId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Зал " + hallId + " не найден"));
        if (startsAt.isBefore(Instant.now())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Сеанс должен быть в будущем");
        }
        try {
            Show show = shows.saveAndFlush(new Show(movieId, hallId, startsAt, basePrice));
            outbox.write(Topics.CATALOG_EVENTS, EventTypes.SHOW_CREATED, 1, String.valueOf(show.getId()),
                    new ShowCreated(show.getId(), movieId, hallId, startsAt, hall.getRowsCount(), hall.getSeatsPerRow()));
            return show;
        } catch (DataIntegrityViolationException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "В зале " + hallId + " уже есть сеанс в " + startsAt);
        }
    }
}
