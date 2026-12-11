-- Демонстрационные данные (детерминированные, чтобы seat-db и ticket-db были согласованы).
-- 5 кинотеатров, 20 залов по 100 мест, 60 фильмов,
-- 2700 сеансов (120 дней назад .. 14 дней вперёд, по сеансу в каждом зале в день),
-- ~108 000 исторических броней (≈45% мест прошедших сеансов).

INSERT INTO cinemas (id, name, city) VALUES
    (1, 'Aurora Cinema', 'Almaty'),
    (2, 'Mega Screen', 'Almaty'),
    (3, 'Silk Way Cinema', 'Astana'),
    (4, 'Northern Lights', 'Astana'),
    (5, 'Riverside Cinema', 'Shymkent');
SELECT setval('cinemas_id_seq', 5);

-- По 4 зала в кинотеатре, каждый 10 рядов (A..J) x 10 мест
INSERT INTO halls (id, cinema_id, name, rows_count, seats_per_row)
SELECT h, (h - 1) / 4 + 1, 'Hall ' || ((h - 1) % 4 + 1), 10, 10
FROM generate_series(1, 20) AS h;
SELECT setval('halls_id_seq', 20);

INSERT INTO movies (id, title, genre, duration_min, release_year) VALUES
    (1, 'Inception', 'Sci-Fi', 148, 2010),
    (2, 'Interstellar', 'Sci-Fi', 169, 2014),
    (3, 'The Dark Knight', 'Action', 152, 2008),
    (4, 'Dune: Part Two', 'Sci-Fi', 166, 2024),
    (5, 'Oppenheimer', 'Drama', 180, 2023),
    (6, 'Barbie', 'Comedy', 114, 2023),
    (7, 'Avatar: The Way of Water', 'Sci-Fi', 192, 2022),
    (8, 'Top Gun: Maverick', 'Action', 130, 2022),
    (9, 'Spider-Man: Across the Spider-Verse', 'Animation', 140, 2023),
    (10, 'Inside Out 2', 'Animation', 96, 2024),
    (11, 'Deadpool & Wolverine', 'Action', 128, 2024),
    (12, 'Joker', 'Drama', 122, 2019),
    (13, 'Parasite', 'Thriller', 132, 2019),
    (14, 'Everything Everywhere All at Once', 'Comedy', 139, 2022),
    (15, 'The Batman', 'Action', 176, 2022),
    (16, 'Gladiator II', 'Action', 148, 2024),
    (17, 'Wicked', 'Musical', 160, 2024),
    (18, 'Moana 2', 'Animation', 100, 2024),
    (19, 'Kung Fu Panda 4', 'Animation', 94, 2024),
    (20, 'Godzilla x Kong', 'Action', 115, 2024),
    (21, 'Furiosa', 'Action', 148, 2024),
    (22, 'Civil War', 'Thriller', 109, 2024),
    (23, 'The Wild Robot', 'Animation', 102, 2024),
    (24, 'Alien: Romulus', 'Horror', 119, 2024),
    (25, 'Twisters', 'Action', 122, 2024),
    (26, 'Conclave', 'Drama', 120, 2024),
    (27, 'Anora', 'Drama', 139, 2024),
    (28, 'The Substance', 'Horror', 141, 2024),
    (29, 'Poor Things', 'Comedy', 141, 2023),
    (30, 'Killers of the Flower Moon', 'Drama', 206, 2023),
    (31, 'The Holdovers', 'Comedy', 133, 2023),
    (32, 'Past Lives', 'Drama', 106, 2023),
    (33, 'Mission: Impossible - Dead Reckoning', 'Action', 163, 2023),
    (34, 'John Wick: Chapter 4', 'Action', 169, 2023),
    (35, 'Guardians of the Galaxy Vol. 3', 'Sci-Fi', 150, 2023),
    (36, 'Elemental', 'Animation', 101, 2023),
    (37, 'The Super Mario Bros. Movie', 'Animation', 92, 2023),
    (38, 'Napoleon', 'Drama', 158, 2023),
    (39, 'Wonka', 'Musical', 116, 2023),
    (40, 'Arrival', 'Sci-Fi', 116, 2016),
    (41, 'La La Land', 'Musical', 128, 2016),
    (42, 'Mad Max: Fury Road', 'Action', 120, 2015),
    (43, 'Whiplash', 'Drama', 106, 2014),
    (44, 'The Grand Budapest Hotel', 'Comedy', 99, 2014),
    (45, 'Gravity', 'Sci-Fi', 91, 2013),
    (46, 'Blade Runner 2049', 'Sci-Fi', 164, 2017),
    (47, 'Get Out', 'Horror', 104, 2017),
    (48, 'Coco', 'Animation', 105, 2017),
    (49, 'Dunkirk', 'Drama', 106, 2017),
    (50, 'Soul', 'Animation', 100, 2020),
    (51, 'Tenet', 'Sci-Fi', 150, 2020),
    (52, 'Knives Out', 'Thriller', 130, 2019),
    (53, '1917', 'Drama', 119, 2019),
    (54, 'Ford v Ferrari', 'Drama', 152, 2019),
    (55, 'Spirited Away', 'Animation', 125, 2001),
    (56, 'The Matrix', 'Sci-Fi', 136, 1999),
    (57, 'Pulp Fiction', 'Thriller', 154, 1994),
    (58, 'The Shawshank Redemption', 'Drama', 142, 1994),
    (59, 'Forrest Gump', 'Drama', 142, 1994),
    (60, 'The Lion King', 'Animation', 88, 1994);
SELECT setval('movies_id_seq', 60);

-- id сеанса = день * 20 + зал (день 0 = 120 дней назад, день 120 = сегодня).
-- Фильм выбирается с перекосом popularity^2: фильмы с маленьким id идут чаще (интереснее топ продаж).
INSERT INTO shows (id, movie_id, hall_id, starts_at, base_price)
SELECT d * 20 + h,
       1 + floor(60 * power(((d * 20 + h) * 7919 % 1000) / 1000.0, 2))::int,
       h,
       (current_date - 120 + d) + time '12:00' + (h % 5) * interval '2 hours',
       1500 + (h % 4) * 500
FROM generate_series(0, 134) AS d, generate_series(1, 20) AS h;
SELECT setval('shows_id_seq', 2700);

-- Исторические брони прошедших сеансов. Правило "место занято" то же, что в seat-db (V2__seed.sql),
-- id брони = md5(show, seat) - тоже совпадает с seat-db.
INSERT INTO bookings (id, user_id, show_id, seat_label, price, status, cancel_reason, channel,
                      created_at, updated_at, version)
SELECT md5('booking-' || s.id || '-' || seat)::uuid,
       1 + ((s.id * 7 + seat * 13) % 5000),
       s.id,
       chr(65 + (seat - 1) / 10) || ((seat - 1) % 10 + 1),
       s.base_price,
       CASE WHEN (s.id + seat) % 20 = 0 THEN 'CANCELLED' ELSE 'CONFIRMED' END,
       CASE WHEN (s.id + seat) % 20 = 0 THEN 'PAYMENT_FAILED' END,
       CASE (s.id + seat) % 3 WHEN 0 THEN 'WEB' WHEN 1 THEN 'MOBILE' ELSE 'BOX_OFFICE' END,
       s.starts_at - ((s.id * seat) % 168) * interval '1 hour',
       s.starts_at - ((s.id * seat) % 168) * interval '1 hour',
       0
FROM shows s, generate_series(1, 100) AS seat
WHERE s.id <= 2400                                   -- прошедшие сеансы (дни 0..119)
  AND (s.id * 31 + seat * 17) % 100 < 45;

ANALYZE;
