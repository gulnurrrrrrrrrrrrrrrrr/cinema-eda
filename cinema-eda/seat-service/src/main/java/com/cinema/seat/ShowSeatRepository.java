package com.cinema.seat;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ShowSeatRepository extends JpaRepository<ShowSeat, Long> {

    /**
     * Пессимистическая блокировка строки места. Параллельные транзакции на ЭТО ЖЕ место
     * ждут здесь, пока первая не закоммитит, и затем видят уже обновлённый статус HELD.
     */
    @Query(value = "SELECT * FROM show_seats WHERE show_id = :showId AND seat_label = :seat FOR UPDATE",
            nativeQuery = true)
    Optional<ShowSeat> lockSeat(@Param("showId") long showId, @Param("seat") String seat);

    @Query(value = "SELECT * FROM show_seats WHERE booking_id = :bookingId FOR UPDATE", nativeQuery = true)
    Optional<ShowSeat> lockByBooking(@Param("bookingId") UUID bookingId);

    /** SKIP LOCKED: если место прямо сейчас обрабатывается другой транзакцией - пропускаем, возьмём в следующий раз. */
    @Query(value = """
            SELECT * FROM show_seats
            WHERE status = 'HELD' AND hold_expires_at < now()
            ORDER BY hold_expires_at
            LIMIT :limit
            FOR UPDATE SKIP LOCKED""", nativeQuery = true)
    List<ShowSeat> lockExpiredHolds(@Param("limit") int limit);
}
