package com.cinema.common.outbox;

import com.cinema.common.events.EventEnvelope;
import com.cinema.common.events.SchemaRegistry;
import com.cinema.common.tracing.CorrelationId;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Transactional outbox, часть 1: запись события в таблицу outbox
 * В ТОЙ ЖЕ транзакции, что и бизнес-изменение (Propagation.MANDATORY - без транзакции вызвать нельзя).
 * Либо сохраняется и бронь, и событие, либо ничего - нет "двойной записи" в БД и Kafka.
 */
@Component
public class OutboxWriter {

    private static final Logger log = LoggerFactory.getLogger(OutboxWriter.class);

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final SchemaRegistry schemas;

    public OutboxWriter(JdbcTemplate jdbc, ObjectMapper mapper, SchemaRegistry schemas) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.schemas = schemas;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public UUID write(String topic, String eventType, int schemaVersion, String key, Object payload) {
        JsonNode payloadNode = mapper.valueToTree(payload);
        List<String> errors = schemas.validatePayload(eventType, schemaVersion, payloadNode);
        if (!errors.isEmpty()) {
            throw new IllegalStateException(eventType + " v" + schemaVersion + " не соответствует схеме: " + errors);
        }
        EventEnvelope event = new EventEnvelope(UUID.randomUUID(), eventType, schemaVersion, Instant.now(),
                CorrelationId.current(), key, payloadNode);
        String json;
        try {
            json = mapper.writeValueAsString(event);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
        jdbc.update("""
                INSERT INTO outbox (event_id, topic, event_key, event_type, payload, correlation_id)
                VALUES (?, ?, ?, ?, ?::jsonb, ?)""",
                event.eventId(), topic, key, eventType, json, event.correlationId());
        log.info("Событие {} v{} записано в outbox (eventId={}, key={})", eventType, schemaVersion, event.eventId(), key);
        return event.eventId();
    }
}
