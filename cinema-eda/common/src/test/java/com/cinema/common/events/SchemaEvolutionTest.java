package com.cinema.common.events;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Эволюция схемы BookingCreated: v2 добавляет НЕОБЯЗАТЕЛЬНОЕ поле channel.
 * Проверяем совместимость в обе стороны:
 *  - forward:  старый консьюмер (знает только v1, как payment-service) читает событие v2;
 *  - backward: новый консьюмер (знает v2, как notification-service) читает старое событие v1;
 *  - схема ловит ломающее изменение (удаление обязательного поля, неверное значение).
 */
class SchemaEvolutionTest {

    private final ObjectMapper mapper = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false); // как в Spring Boot по умолчанию
    private final SchemaRegistry registry = new SchemaRegistry();

    /** Как payment-service видит BookingCreated (только поля v1). */
    record OldConsumerView(UUID bookingId, long userId, long showId, String seat, BigDecimal amount,
                           Instant holdExpiresAt) {
    }

    /** Как notification-service видит BookingCreated (v2, с channel). */
    record NewConsumerView(UUID bookingId, long userId, long showId, String seat, BigDecimal amount,
                           Instant holdExpiresAt, String channel) {
    }

    private static final String V1 = """
            {"bookingId":"6f1c1a2e-0000-4000-8000-000000000001","userId":7,"showId":2500,"seat":"A5",
             "amount":2500.00,"holdExpiresAt":"2026-12-11T10:05:00Z"}""";

    private static final String V2 = """
            {"bookingId":"6f1c1a2e-0000-4000-8000-000000000001","userId":7,"showId":2500,"seat":"A5",
             "amount":2500.00,"holdExpiresAt":"2026-12-11T10:05:00Z","channel":"MOBILE"}""";

    private JsonNode json(String s) throws Exception {
        return mapper.readTree(s);
    }

    @Test
    void v2EventIsValidAgainstV2Schema() throws Exception {
        assertEquals(java.util.List.of(), registry.validatePayload("BookingCreated", 2, json(V2)));
    }

    @Test
    void forwardCompatible_v2EventPassesOldV1Schema() throws Exception {
        // старый консьюмер валидирует по v1: лишнее поле channel разрешено (additionalProperties не запрещены)
        assertEquals(java.util.List.of(), registry.validatePayload("BookingCreated", 1, json(V2)));
    }

    @Test
    void backwardCompatible_v1EventPassesNewV2Schema() throws Exception {
        // channel необязательный => старые события v1 валидны по схеме v2
        assertEquals(java.util.List.of(), registry.validatePayload("BookingCreated", 2, json(V1)));
    }

    @Test
    void oldConsumerReadsV2Event() throws Exception {
        OldConsumerView view = mapper.readValue(V2, OldConsumerView.class);
        assertEquals(7, view.userId());
        assertEquals("A5", view.seat());
        assertEquals(0, new BigDecimal("2500").compareTo(view.amount()));
    }

    @Test
    void newConsumerReadsV1EventWithDefault() throws Exception {
        NewConsumerView view = mapper.readValue(V1, NewConsumerView.class);
        assertNull(view.channel(), "в v1 поля channel нет - новый консьюмер должен подставить значение по умолчанию");
        assertEquals(2500, view.showId());
    }

    @Test
    void consumerKnowingOnlyV2AcceptsFutureV3ByLatestKnownSchema() throws Exception {
        String v3 = V2.replace("\"channel\":\"MOBILE\"", "\"channel\":\"WEB\",\"promoCode\":\"WINTER\"");
        assertEquals(java.util.List.of(), registry.validatePayload("BookingCreated", 3, json(v3)));
    }

    @Test
    void breakingChangesAreRejected() throws Exception {
        String withoutAmount = V1.replace("\"amount\":2500.00,", "");
        assertFalse(registry.validatePayload("BookingCreated", 1, json(withoutAmount)).isEmpty(),
                "удаление обязательного поля - ломающее изменение");
        String badChannel = V2.replace("MOBILE", "FAX");
        assertFalse(registry.validatePayload("BookingCreated", 2, json(badChannel)).isEmpty());
        String badSeat = V1.replace("\"A5\"", "\"5A\"");
        assertFalse(registry.validatePayload("BookingCreated", 1, json(badSeat)).isEmpty());
    }

    @Test
    void parserRejectsPoisonMessages() {
        EventParser parser = new EventParser(mapper, registry);
        assertThrows(NonRetryableEventException.class, () -> parser.parse("{not json"));
        assertThrows(NonRetryableEventException.class, () -> parser.parse("{\"eventType\":\"BookingCreated\"}"));
    }

    @Test
    void parserAcceptsValidEnvelope() {
        EventParser parser = new EventParser(mapper, registry);
        String envelope = """
                {"eventId":"0b6c3f9e-1111-4222-8333-444455556666","eventType":"BookingCreated","schemaVersion":2,
                 "occurredAt":"2026-12-11T10:00:00Z","correlationId":"abc12345",
                 "aggregateId":"6f1c1a2e-0000-4000-8000-000000000001","payload":%s}""".formatted(V2);
        EventEnvelope event = parser.parse(envelope);
        assertEquals(2, event.schemaVersion());
        assertEquals("MOBILE", event.payloadAs(mapper, NewConsumerView.class).channel());
        assertEquals(7, event.payloadAs(mapper, OldConsumerView.class).userId());
    }
}
