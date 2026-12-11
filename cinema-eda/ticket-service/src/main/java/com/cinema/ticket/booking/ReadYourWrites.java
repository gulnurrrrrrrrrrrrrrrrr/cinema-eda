package com.cinema.ticket.booking;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Read-your-writes поверх асинхронной реплики.
 * После того как пользователь создал бронь, его собственные чтения в течение окна (30 с)
 * идут на primary - иначе реплика с лагом могла бы "не показать" только что созданную бронь.
 * Флаг хранится в Redis (видят все экземпляры сервиса) + локально (если Redis недоступен).
 */
@Component
public class ReadYourWrites {

    private final StringRedisTemplate redis;
    private final Duration window;
    private final Map<Long, Long> local = new ConcurrentHashMap<>();

    public ReadYourWrites(StringRedisTemplate redis, @Value("${booking.read-your-writes-window}") Duration window) {
        this.redis = redis;
        this.window = window;
    }

    public void markWrite(long userId) {
        local.put(userId, System.currentTimeMillis() + window.toMillis());
        try {
            redis.opsForValue().set(key(userId), "1", window);
        } catch (Exception ignored) {
            // Redis недоступен - достаточно локального флага
        }
    }

    public boolean recentlyWrote(long userId) {
        Long until = local.get(userId);
        if (until != null && until > System.currentTimeMillis()) {
            return true;
        }
        try {
            return Boolean.TRUE.equals(redis.hasKey(key(userId)));
        } catch (Exception e) {
            return false;
        }
    }

    private static String key(long userId) {
        return "ryw:user:" + userId;
    }
}
