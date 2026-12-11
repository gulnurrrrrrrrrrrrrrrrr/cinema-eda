-- Общие таблицы надёжной доставки событий (создаются в БД КАЖДОГО сервиса, у каждого - свои).

-- Transactional outbox: событие пишется в той же транзакции, что и бизнес-данные,
-- relay потом отправляет его в Kafka. seq задаёт строгий порядок отправки.
CREATE TABLE outbox (
    seq            BIGSERIAL PRIMARY KEY,
    event_id       UUID         NOT NULL UNIQUE,
    topic          VARCHAR(100) NOT NULL,
    event_key      VARCHAR(100) NOT NULL,   -- ключ Kafka = бизнес-ключ (bookingId / showId)
    event_type     VARCHAR(50)  NOT NULL,
    payload        JSONB        NOT NULL,   -- весь конверт события
    correlation_id VARCHAR(64),
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    published_at   TIMESTAMPTZ,             -- NULL = ещё не отправлено
    attempts       INT          NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    last_error     TEXT
);
-- relay выбирает только неотправленные: маленький частичный индекс
CREATE INDEX idx_outbox_unpublished ON outbox (seq) WHERE published_at IS NULL;

-- Inbox для идемпотентных консьюмеров: PRIMARY KEY по eventId не даст обработать событие дважды.
CREATE TABLE processed_events (
    event_id     UUID        PRIMARY KEY,
    event_type   VARCHAR(50) NOT NULL,
    processed_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
