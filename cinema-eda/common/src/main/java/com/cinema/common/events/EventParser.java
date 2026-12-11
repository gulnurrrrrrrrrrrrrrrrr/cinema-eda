package com.cinema.common.events;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.util.List;

/** Разбор входящего сообщения: JSON -> проверка конверта и payload по JSON Schema -> EventEnvelope. */
@Component
public class EventParser {

    private final ObjectMapper mapper;
    private final SchemaRegistry schemas;

    public EventParser(ObjectMapper mapper, SchemaRegistry schemas) {
        this.mapper = mapper;
        this.schemas = schemas;
    }

    public EventEnvelope parse(String json) {
        JsonNode root;
        try {
            root = mapper.readTree(json);
        } catch (JsonProcessingException e) {
            throw new NonRetryableEventException("Некорректный JSON: " + e.getOriginalMessage());
        }
        if (root == null || !root.isObject()) {
            throw new NonRetryableEventException("Сообщение не является JSON-объектом");
        }
        List<String> envelopeErrors = schemas.validateEnvelope(root);
        if (!envelopeErrors.isEmpty()) {
            throw new NonRetryableEventException("Конверт не соответствует схеме: " + envelopeErrors);
        }
        EventEnvelope event;
        try {
            event = mapper.treeToValue(root, EventEnvelope.class);
        } catch (JsonProcessingException e) {
            throw new NonRetryableEventException("Не удалось прочитать конверт: " + e.getOriginalMessage());
        }
        List<String> payloadErrors = schemas.validatePayload(event.eventType(), event.schemaVersion(), event.payload());
        if (!payloadErrors.isEmpty()) {
            throw new NonRetryableEventException(
                    event.eventType() + " v" + event.schemaVersion() + " не соответствует схеме: " + payloadErrors);
        }
        return event;
    }
}
