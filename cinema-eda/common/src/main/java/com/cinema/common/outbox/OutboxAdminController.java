package com.cinema.common.outbox;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Наблюдение за outbox + повторная отправка события (демо доставки дубликата). */
@RestController
@RequestMapping("/admin/outbox")
@ConditionalOnProperty(name = "outbox.relay.enabled", havingValue = "true")
public class OutboxAdminController {

    private final JdbcTemplate jdbc;

    public OutboxAdminController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping
    public Map<String, Object> stats() {
        return jdbc.queryForMap("""
                SELECT count(*) FILTER (WHERE published_at IS NULL)     AS pending,
                       count(*) FILTER (WHERE published_at IS NOT NULL) AS published,
                       max(attempts)                                   AS max_attempts
                FROM outbox""");
    }

    @GetMapping("/latest")
    public List<Map<String, Object>> latest(@RequestParam(required = false) String eventType,
                                            @RequestParam(defaultValue = "10") int limit) {
        return jdbc.queryForList("""
                SELECT seq, event_id, topic, event_key, event_type, correlation_id, created_at, published_at, attempts
                FROM outbox
                WHERE (?::text IS NULL OR event_type = ?)
                ORDER BY seq DESC LIMIT ?""", eventType, eventType, limit);
    }

    /** Сбрасывает published_at: relay отправит то же событие (тот же eventId) ещё раз. */
    @PostMapping("/{eventId}/republish")
    public ResponseEntity<Map<String, Object>> republish(@PathVariable UUID eventId) {
        int n = jdbc.update("UPDATE outbox SET published_at = NULL WHERE event_id = ?", eventId);
        return n == 0 ? ResponseEntity.notFound().build()
                : ResponseEntity.ok(Map.of("eventId", eventId, "status", "будет отправлено повторно"));
    }
}
