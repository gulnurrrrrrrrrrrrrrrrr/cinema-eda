-- ticket-service: каталог (кинотеатры, залы, фильмы, сеансы) и бронирования.

CREATE TABLE cinemas (
    id   BIGSERIAL PRIMARY KEY,
    name VARCHAR(100) NOT NULL UNIQUE,
    city VARCHAR(60)  NOT NULL
);

CREATE TABLE halls (
    id            BIGSERIAL PRIMARY KEY,
    cinema_id     BIGINT      NOT NULL REFERENCES cinemas (id),
    name          VARCHAR(50) NOT NULL,
    rows_count    INT         NOT NULL CHECK (rows_count BETWEEN 1 AND 26),
    seats_per_row INT         NOT NULL CHECK (seats_per_row BETWEEN 1 AND 99),
    UNIQUE (cinema_id, name)
);

CREATE TABLE movies (
    id           BIGSERIAL PRIMARY KEY,
    title        VARCHAR(200) NOT NULL,
    genre        VARCHAR(40)  NOT NULL,
    duration_min INT          NOT NULL CHECK (duration_min > 0),
    release_year INT          NOT NULL CHECK (release_year BETWEEN 1900 AND 2100),
    UNIQUE (title, release_year)
);

CREATE TABLE shows (
    id         BIGSERIAL PRIMARY KEY,
    movie_id   BIGINT        NOT NULL REFERENCES movies (id),
    hall_id    BIGINT        NOT NULL REFERENCES halls (id),
    starts_at  TIMESTAMPTZ   NOT NULL,
    base_price NUMERIC(10, 2) NOT NULL CHECK (base_price >= 0),
    UNIQUE (hall_id, starts_at)               -- в одном зале не может быть двух сеансов в одно время
);
-- GET /shows?movieId=..&date=..  (сеансы фильма на дату)
CREATE INDEX idx_shows_movie_starts ON shows (movie_id, starts_at);
-- GET /shows?date=..  (все сеансы на дату)
CREATE INDEX idx_shows_starts ON shows (starts_at);

-- Самая большая таблица -> секционирование по RANGE(created_at), по месяцам.
-- PRIMARY KEY обязан включать ключ секционирования, поэтому (id, created_at).
CREATE TABLE bookings (
    id              UUID          NOT NULL,
    user_id         BIGINT        NOT NULL CHECK (user_id > 0),
    show_id         BIGINT        NOT NULL REFERENCES shows (id),
    seat_label      VARCHAR(3)    NOT NULL CHECK (seat_label ~ '^[A-Z][0-9]{1,2}$'),
    price           NUMERIC(10, 2) NOT NULL CHECK (price >= 0),
    status          VARCHAR(20)   NOT NULL CHECK (status IN ('PENDING_PAYMENT', 'CONFIRMED', 'CANCELLED')),
    cancel_reason   VARCHAR(30)   CHECK (cancel_reason IN ('PAYMENT_FAILED', 'HOLD_EXPIRED', 'SEAT_UNAVAILABLE')),
    channel         VARCHAR(20)   CHECK (channel IN ('WEB', 'MOBILE', 'BOX_OFFICE')),
    hold_expires_at TIMESTAMPTZ,
    created_at      TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ   NOT NULL DEFAULT now(),
    version         INT           NOT NULL DEFAULT 0,   -- optimistic locking переходов статуса саги
    PRIMARY KEY (id, created_at),
    CONSTRAINT chk_cancel_reason CHECK ((status = 'CANCELLED') = (cancel_reason IS NOT NULL))
) PARTITION BY RANGE (created_at);

-- Секции: 6 месяцев назад .. 6 месяцев вперёд + DEFAULT на всё остальное.
DO $$
DECLARE
    m DATE := date_trunc('month', now() - interval '6 months')::date;
BEGIN
    WHILE m <= date_trunc('month', now() + interval '6 months')::date LOOP
        EXECUTE format('CREATE TABLE bookings_%s PARTITION OF bookings FOR VALUES FROM (%L) TO (%L)',
                       to_char(m, 'YYYY_MM'), m, (m + interval '1 month')::date);
        m := (m + interval '1 month')::date;
    END LOOP;
END $$;
CREATE TABLE bookings_default PARTITION OF bookings DEFAULT;

-- GET /users/{id}/bookings: брони пользователя, новые сверху
CREATE INDEX idx_bookings_user_created ON bookings (user_id, created_at DESC);
-- Отчёты (топ фильмов, выручка кинотеатров) считают только CONFIRMED за период:
-- частичный покрывающий индекс - index-only scan без чтения самой таблицы
CREATE INDEX idx_bookings_confirmed_created ON bookings (created_at) INCLUDE (show_id, price)
    WHERE status = 'CONFIRMED';
