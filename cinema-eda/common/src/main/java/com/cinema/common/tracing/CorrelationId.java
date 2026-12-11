package com.cinema.common.tracing;

import org.slf4j.MDC;

import java.util.UUID;

/**
 * Correlation ID - сквозной идентификатор одного пользовательского сценария.
 * Хранится в MDC (попадает в каждую строку лога через %X{correlationId}),
 * передаётся в HTTP-заголовке X-Correlation-Id и в заголовке/конверте Kafka-сообщения.
 */
public final class CorrelationId {

    public static final String HEADER = "X-Correlation-Id";
    public static final String KAFKA_HEADER = "correlationId";
    public static final String MDC_KEY = "correlationId";

    private CorrelationId() {
    }

    public static String current() {
        String id = MDC.get(MDC_KEY);
        return id != null ? id : newId();
    }

    public static void set(String id) {
        MDC.put(MDC_KEY, id == null || id.isBlank() ? newId() : id);
    }

    public static void clear() {
        MDC.remove(MDC_KEY);
    }

    public static String newId() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
