-- notification-service: уведомления пользователям по событиям саги.
-- Таблица notifications из Task 6 (ticket_id, message) заменяется новой схемой.
DROP TABLE IF EXISTS notifications;

CREATE TABLE notifications (
    id         BIGSERIAL    PRIMARY KEY,
    event_id   UUID         NOT NULL UNIQUE,   -- одно уведомление на событие (вторая линия защиты от дублей)
    event_type VARCHAR(50)  NOT NULL,
    booking_id UUID         NOT NULL,
    user_id    BIGINT       NOT NULL CHECK (user_id > 0),
    message    VARCHAR(500) NOT NULL,
    created_at TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- GET /notifications?userId=..  (лента пользователя, новые сверху)
CREATE INDEX idx_notifications_user_created ON notifications (user_id, created_at DESC);
-- GET /notifications?bookingId=..  (история одной брони)
CREATE INDEX idx_notifications_booking ON notifications (booking_id);
