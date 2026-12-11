package com.cinema.common.cache;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.util.function.Supplier;

/**
 * Redis-кэш по схеме cache-aside: get -> если нет, читаем из БД и кладём в Redis с TTL.
 * Инвалидация - evict() из обработчиков событий (после коммита транзакции).
 *
 * Graceful degradation: если Redis недоступен, кэш просто пропускается (читаем из БД),
 * а следующие 10 секунд даже не пытаемся к нему ходить, чтобы не тормозить запросы.
 */
@Component("cache")
@ConditionalOnProperty(name = "cache.enabled", havingValue = "true")
public class JsonCache implements HealthIndicator {

    private static final Logger log = LoggerFactory.getLogger(JsonCache.class);
    private static final ThreadLocal<String> LAST_RESULT = new ThreadLocal<>();

    private final StringRedisTemplate redis;
    private final ObjectMapper mapper;
    private volatile long skipUntil = 0;
    private volatile String lastError = null;

    public JsonCache(StringRedisTemplate redis, ObjectMapper mapper) {
        this.redis = redis;
        this.mapper = mapper;
    }

    public <T> T get(String key, TypeReference<T> type, Duration ttl, Supplier<T> loader) {
        if (available()) {
            try {
                String cached = redis.opsForValue().get(key);
                if (cached != null) {
                    LAST_RESULT.set("HIT");
                    return mapper.readValue(cached, type);
                }
            } catch (Exception e) {
                markDown(e);
            }
        }
        T value = loader.get();
        LAST_RESULT.set(available() ? "MISS" : "BYPASS");
        if (available()) {
            try {
                redis.opsForValue().set(key, mapper.writeValueAsString(value), ttl);
            } catch (Exception e) {
                markDown(e);
            }
        }
        return value;
    }

    /** Удалить ключ после коммита текущей транзакции (иначе параллельное чтение может положить старые данные). */
    public void evictAfterCommit(String key) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    evict(key);
                }
            });
        } else {
            evict(key);
        }
    }

    public void evict(String key) {
        if (!available()) {
            return;
        }
        try {
            redis.delete(key);
            log.info("Кэш инвалидирован: {}", key);
        } catch (Exception e) {
            markDown(e);
        }
    }

    /** HIT / MISS / BYPASS для последнего get() в этом потоке (заголовок X-Cache). */
    public static String lastResult() {
        String r = LAST_RESULT.get();
        LAST_RESULT.remove();
        return r == null ? "NONE" : r;
    }

    private boolean available() {
        return System.currentTimeMillis() >= skipUntil;
    }

    private void markDown(Exception e) {
        skipUntil = System.currentTimeMillis() + 10_000;
        lastError = e.getMessage();
        log.warn("Redis недоступен ({}), работаем без кэша 10 секунд", e.getMessage());
    }

    @Override
    public Health health() {
        try {
            String pong = redis.execute((org.springframework.data.redis.core.RedisCallback<String>) c -> c.ping());
            return Health.up().withDetail("redis", pong).build();
        } catch (Exception e) {
            return Health.status("DEGRADED")
                    .withDetail("error", String.valueOf(e.getMessage() != null ? e.getMessage() : lastError))
                    .withDetail("impact", "кэш отключён, чтения идут в БД")
                    .build();
        }
    }
}
