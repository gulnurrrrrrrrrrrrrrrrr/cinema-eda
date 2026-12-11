-- seat-service: инвентарь мест по сеансам.
-- show_id - ссылка на сеанс в ДРУГОМ сервисе (ticket-service), поэтому без FOREIGN KEY:
-- между базами разных сервисов нет ссылочной целостности, согласованность обеспечивают события.

CREATE TABLE show_seats (
    id              BIGSERIAL PRIMARY KEY,
    show_id         BIGINT      NOT NULL CHECK (show_id > 0),
    seat_id         INT         NOT NULL CHECK (seat_id > 0),      -- номер места в зале 1..N
    seat_label      VARCHAR(3)  NOT NULL CHECK (seat_label ~ '^[A-Z][0-9]{1,2}$'),
    status          VARCHAR(10) NOT NULL CHECK (status IN ('AVAILABLE', 'HELD', 'SOLD')),
    booking_id      UUID,
    user_id         BIGINT,
    hold_expires_at TIMESTAMPTZ,
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    version         INT         NOT NULL DEFAULT 0,
    -- одно место сеанса существует ровно один раз (и это же индекс для карты мест по show_id)
    CONSTRAINT uq_show_seat UNIQUE (show_id, seat_id),
    CONSTRAINT uq_show_seat_label UNIQUE (show_id, seat_label),
    -- у удержанного места обязательно есть срок, у остальных - нет
    CONSTRAINT chk_hold_expiry CHECK ((status = 'HELD') = (hold_expires_at IS NOT NULL)),
    -- у свободного места нет владельца, у занятого - есть
    CONSTRAINT chk_owner CHECK ((status = 'AVAILABLE') = (booking_id IS NULL))
);

-- Задача снятия просроченных удержаний: WHERE status='HELD' AND hold_expires_at < now()
-- частичный индекс содержит только удержанные места (их единицы, а не 270 000 строк)
CREATE INDEX idx_show_seats_expiring ON show_seats (hold_expires_at) WHERE status = 'HELD';
-- Поиск места по брони (обработка BookingConfirmed/BookingCancelled, снятие удержания)
CREATE INDEX idx_show_seats_booking ON show_seats (booking_id) WHERE booking_id IS NOT NULL;
