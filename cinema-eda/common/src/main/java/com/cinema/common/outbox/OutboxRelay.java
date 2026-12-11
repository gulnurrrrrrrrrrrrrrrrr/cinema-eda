package com.cinema.common.outbox;

import com.cinema.common.tracing.CorrelationId;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Transactional outbox, часть 2: relay. Каждые 500 мс берёт неотправленные события
 * (FOR UPDATE SKIP LOCKED - несколько экземпляров не возьмут одну строку), отправляет в Kafka
 * по порядку (seq) и помечает published_at.
 *
 * Гарантия: at-least-once. Если сервис упадёт после send() но до UPDATE - событие уйдёт повторно,
 * поэтому все консьюмеры идемпотентны (таблица processed_events).
 * Если Kafka недоступна - события спокойно копятся в outbox, бизнес-операции продолжают работать.
 */
@Component
@ConditionalOnProperty(name = "outbox.relay.enabled", havingValue = "true")
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    private final JdbcTemplate jdbc;
    private final KafkaTemplate<String, String> kafka;
    private final TransactionTemplate tx;

    public OutboxRelay(JdbcTemplate jdbc, KafkaTemplate<String, String> kafka, TransactionTemplate tx) {
        this.jdbc = jdbc;
        this.kafka = kafka;
        this.tx = tx;
    }

    @Scheduled(fixedDelayString = "${outbox.relay.interval-ms:500}")
    public void publishPending() {
        try {
            tx.executeWithoutResult(status -> publishBatch());
        } catch (Exception e) {
            log.warn("Outbox relay: ошибка цикла публикации: {}", e.getMessage());
        }
    }

    private void publishBatch() {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT seq, event_id, topic, event_key, event_type, payload::text AS payload, correlation_id
                FROM outbox
                WHERE published_at IS NULL
                ORDER BY seq
                LIMIT 100
                FOR UPDATE SKIP LOCKED""");
        for (Map<String, Object> row : rows) {
            long seq = ((Number) row.get("seq")).longValue();
            String correlationId = (String) row.get("correlation_id");
            CorrelationId.set(correlationId);
            try {
                ProducerRecord<String, String> record = new ProducerRecord<>(
                        (String) row.get("topic"), (String) row.get("event_key"), (String) row.get("payload"));
                record.headers().add(CorrelationId.KAFKA_HEADER, bytes(correlationId));
                record.headers().add("eventType", bytes((String) row.get("event_type")));
                record.headers().add("eventId", bytes(row.get("event_id").toString()));

                RecordMetadata meta = kafka.send(record).get(10, TimeUnit.SECONDS).getRecordMetadata();
                jdbc.update("UPDATE outbox SET published_at = now(), attempts = attempts + 1 WHERE seq = ?", seq);
                log.info("Опубликовано событие {} в {} (key={}, partition={}, offset={})",
                        row.get("event_type"), meta.topic(), row.get("event_key"), meta.partition(), meta.offset());
            } catch (Exception e) {
                // Kafka недоступна: оставляем событие в outbox, повторим в следующем цикле.
                // Прерываем пачку, чтобы не нарушить порядок событий.
                jdbc.update("UPDATE outbox SET attempts = attempts + 1, last_error = ? WHERE seq = ?",
                        String.valueOf(e.getMessage()), seq);
                log.warn("Outbox relay: Kafka недоступна, событие {} остаётся в outbox: {}",
                        row.get("event_type"), e.getMessage());
                break;
            } finally {
                CorrelationId.clear();
            }
        }
    }

    private static byte[] bytes(String s) {
        return s == null ? new byte[0] : s.getBytes(StandardCharsets.UTF_8);
    }
}
