package com.cinema.common.events;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.UUID;

/**
 * Конверт любого события в системе (см. common/src/main/resources/schemas/envelope.json).
 *
 * eventId       - уникальный id события, по нему консьюмеры отсекают дубликаты (inbox)
 * eventType     - тип события, например BookingCreated
 * schemaVersion - версия схемы payload (эволюция схем)
 * occurredAt    - когда произошло
 * correlationId - сквозной id запроса для логов (HTTP -> Kafka -> HTTP)
 * aggregateId   - бизнес-ключ (bookingId / showId), он же ключ Kafka-сообщения => порядок в партиции
 * payload       - бизнес-данные события
 */
public record EventEnvelope(UUID eventId,
                            String eventType,
                            int schemaVersion,
                            Instant occurredAt,
                            String correlationId,
                            String aggregateId,
                            JsonNode payload) {

    /** Читает payload в класс консьюмера (лишние поля игнорируются - tolerant reader). */
    public <T> T payloadAs(ObjectMapper mapper, Class<T> type) {
        return mapper.convertValue(payload, type);
    }
}
