#!/usr/bin/env bash
# EXPLAIN ANALYZE ключевых запросов: использование индексов и partition pruning.
source "$(dirname "$0")/lib.sh"
explain() { docker exec ticket-db psql -U postgres -d ticketdb -c "EXPLAIN (ANALYZE, BUFFERS, COSTS OFF) $1"; }
explain_seat() { docker exec seat-db psql -U postgres -d seatdb -c "EXPLAIN (ANALYZE, BUFFERS, COSTS OFF) $1"; }
MONTH_START=$(psql_ticket "SELECT date_trunc('month', now() - interval '1 month')::date")
MONTH_END=$(psql_ticket "SELECT date_trunc('month', now())::date")

title "Объём данных"
psql_ticket "SELECT 'movies', count(*) FROM movies UNION ALL SELECT 'shows', count(*) FROM shows
             UNION ALL SELECT 'bookings', count(*) FROM bookings" | sed 's/^/    /'
psql_seat "SELECT 'show_seats', count(*) FROM show_seats" | sed 's/^/    /'
step "Распределение броней по секциям (PARTITION BY RANGE created_at, по месяцам):"
psql_ticket "SELECT tableoid::regclass, count(*) FROM bookings GROUP BY 1 ORDER BY 1" | sed 's/^/    /'

title "1. Брони пользователя (GET /users/{id}/bookings): индекс idx_bookings_user_created"
explain "SELECT id, show_id, seat_label, status, created_at FROM bookings WHERE user_id = 42 ORDER BY created_at DESC LIMIT 50"

title "2. Выручка по кинотеатрам за прошлый месяц: partition pruning (читается 1 секция из 14)"
explain "SELECT c.name, count(*), sum(b.price)
  FROM bookings b JOIN shows s ON s.id = b.show_id JOIN halls h ON h.id = s.hall_id JOIN cinemas c ON c.id = h.cinema_id
  WHERE b.status = 'CONFIRMED' AND b.created_at >= '$MONTH_START' AND b.created_at < '$MONTH_END'
  GROUP BY c.name"

title "3. Тот же отчёт БЕЗ фильтра по дате: сканируются все секции (для сравнения)"
explain "SELECT count(*), sum(price) FROM bookings WHERE status = 'CONFIRMED'"

title "4. Топ фильмов за 7 дней: pruning + частичный покрывающий индекс idx_bookings_confirmed_created"
explain "SELECT m.title, count(*), sum(b.price)
  FROM bookings b JOIN shows s ON s.id = b.show_id JOIN movies m ON m.id = s.movie_id
  WHERE b.status = 'CONFIRMED' AND b.created_at >= now() - interval '7 days'
  GROUP BY m.title ORDER BY 3 DESC LIMIT 10"

title "5. Карта мест сеанса (seat-db): индекс uq_show_seat"
explain_seat "SELECT seat_label, status FROM show_seats WHERE show_id = 2500 ORDER BY seat_id"

title "6. Задача истечения удержаний (seat-db): частичный индекс idx_show_seats_expiring"
explain_seat "SELECT * FROM show_seats WHERE status = 'HELD' AND hold_expires_at < now() ORDER BY hold_expires_at LIMIT 100"
