package com.cinema.ticket.catalog;

import com.cinema.common.cache.JsonCache;
import com.cinema.common.events.EventEnvelope;
import com.cinema.common.events.EventParser;
import com.cinema.common.events.EventTypes;
import com.cinema.common.events.Topics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Инвалидация кэша списка фильмов по событию MovieCreated.
 * Отдельная consumer group: событие получает каждый сервис, которому важен каталог,
 * а при нескольких экземплярах ticket-service общий Redis достаточно очистить один раз.
 * Операция идемпотентна (удаление ключа), поэтому inbox здесь не нужен.
 */
@Component
public class CatalogCacheListener {

    private static final Logger log = LoggerFactory.getLogger(CatalogCacheListener.class);

    private final EventParser parser;
    private final JsonCache cache;

    public CatalogCacheListener(EventParser parser, JsonCache cache) {
        this.parser = parser;
        this.cache = cache;
    }

    @KafkaListener(topics = Topics.CATALOG_EVENTS, groupId = "ticket-service-cache")
    public void on(String message) {
        EventEnvelope event = parser.parse(message);
        if (EventTypes.MOVIE_CREATED.equals(event.eventType())) {
            log.info("Получено событие MovieCreated (movieId={}) -> инвалидируем кэш списка фильмов", event.aggregateId());
            cache.evict(CatalogService.MOVIES_CACHE_KEY);
        }
    }
}
