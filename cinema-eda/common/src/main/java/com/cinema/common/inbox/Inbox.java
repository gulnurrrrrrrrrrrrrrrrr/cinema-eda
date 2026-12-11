package com.cinema.common.inbox;

import com.cinema.common.events.EventEnvelope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Идемпотентный консьюмер (inbox). В той же транзакции, что и обработка события,
 * вставляем eventId в processed_events (PRIMARY KEY). Если строка уже есть - это дубликат
 * (повторная доставка Kafka / повторная отправка outbox) и мы его пропускаем.
 * Итог: at-least-once доставка + идемпотентность = эффект "ровно один раз".
 */
@Component
public class Inbox {

    private static final Logger log = LoggerFactory.getLogger(Inbox.class);

    private final JdbcTemplate jdbc;

    public Inbox(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** true - событие новое, его нужно обработать; false - дубликат. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean firstTime(EventEnvelope event) {
        int inserted = jdbc.update("""
                INSERT INTO processed_events (event_id, event_type) VALUES (?, ?)
                ON CONFLICT (event_id) DO NOTHING""", event.eventId(), event.eventType());
        if (inserted == 0) {
            log.warn("Дубликат события {} (eventId={}) - уже обработано, пропускаем", event.eventType(), event.eventId());
            return false;
        }
        return true;
    }
}
