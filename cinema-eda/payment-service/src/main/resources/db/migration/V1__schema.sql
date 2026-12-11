-- payment-service: платежи по броням.
-- booking_id - ссылка на бронь в ДРУГОМ сервисе, поэтому без FOREIGN KEY;
-- UNIQUE(booking_id) гарантирует не более одного платежа на бронь даже при повторной доставке события.

CREATE TABLE payments (
    id             UUID          PRIMARY KEY,
    booking_id     UUID          NOT NULL UNIQUE,
    user_id        BIGINT        NOT NULL CHECK (user_id > 0),
    amount         NUMERIC(10, 2) NOT NULL CHECK (amount >= 0),
    status         VARCHAR(10)   NOT NULL CHECK (status IN ('PAID', 'FAILED', 'REFUNDED')),
    failure_reason VARCHAR(200),
    created_at     TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at     TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT chk_failure_reason CHECK ((status = 'FAILED') = (failure_reason IS NOT NULL))
);

-- GET /payments?userId=..  (платежи пользователя, новые сверху)
CREATE INDEX idx_payments_user_created ON payments (user_id, created_at DESC);
