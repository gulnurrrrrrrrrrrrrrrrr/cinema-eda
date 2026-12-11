package com.cinema.seat;

import com.cinema.common.cache.JsonCache;
import com.fasterxml.jackson.core.type.TypeReference;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.util.List;

/**
 * Карта мест сеанса (доступность мест). Redis (TTL 60 с) -> при промахе читаем с РЕПЛИКИ.
 * Кэш инвалидируется при каждом изменении места: удержание, продажа (BookingConfirmed),
 * освобождение (BookingCancelled, истечение удержания), создание сеанса (ShowCreated).
 * Карта мест - подсказка для пользователя; окончательное решение принимает hold() на primary.
 */
@Service
public class SeatMapService {

    public record SeatDto(String seat, String status) {
    }

    public record SeatMap(long showId, int total, int available, int held, int sold, List<SeatDto> seats) {
    }

    private final JdbcTemplate jdbc;
    private final JsonCache cache;

    public SeatMapService(JdbcTemplate jdbc, JsonCache cache) {
        this.jdbc = jdbc;
        this.cache = cache;
    }

    public static String key(long showId) {
        return "seatmap:" + showId;
    }

    @Transactional(readOnly = true)
    public SeatMap seatMap(long showId) {
        return cache.get(key(showId), new TypeReference<SeatMap>() {
        }, Duration.ofSeconds(60), () -> load(showId));
    }

    private SeatMap load(long showId) {
        List<SeatDto> list = jdbc.query(
                "SELECT seat_label, status FROM show_seats WHERE show_id = ? ORDER BY seat_id",
                (rs, i) -> new SeatDto(rs.getString(1), rs.getString(2)), showId);
        int available = (int) list.stream().filter(s -> ShowSeat.AVAILABLE.equals(s.status())).count();
        int held = (int) list.stream().filter(s -> ShowSeat.HELD.equals(s.status())).count();
        return new SeatMap(showId, list.size(), available, held, list.size() - available - held, list);
    }
}
