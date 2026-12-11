-- Места для 2700 сеансов x 100 мест = 270 000 строк.
-- Сеансы те же, что в ticket-db (id = день * 20 + зал), правило занятости и id брони совпадают
-- с ticket-service/V2__seed.sql: прошедшие сеансы (id <= 2400) заполнены примерно на 45%.

INSERT INTO show_seats (show_id, seat_id, seat_label, status, booking_id, user_id, updated_at)
SELECT show_id,
       seat,
       chr(65 + (seat - 1) / 10) || ((seat - 1) % 10 + 1),
       CASE WHEN sold THEN 'SOLD' ELSE 'AVAILABLE' END,
       CASE WHEN sold THEN md5('booking-' || show_id || '-' || seat)::uuid END,
       CASE WHEN sold THEN 1 + ((show_id * 7 + seat * 13) % 5000) END,
       now()
FROM (
    SELECT d * 20 + h AS show_id,
           seat,
           (d * 20 + h) <= 2400
               AND ((d * 20 + h) * 31 + seat * 17) % 100 < 45
               AND ((d * 20 + h) + seat) % 20 <> 0 AS sold     -- отменённые брони место не занимают
    FROM generate_series(0, 134) AS d, generate_series(1, 20) AS h, generate_series(1, 100) AS seat
) AS x;

ANALYZE show_seats;
