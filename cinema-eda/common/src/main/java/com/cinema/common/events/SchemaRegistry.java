package com.cinema.common.events;

import com.fasterxml.jackson.databind.JsonNode;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import com.networknt.schema.ValidationMessage;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Простой "реестр схем": JSON Schema файлы лежат в classpath:schemas/
 * (имя файла = тип события в kebab-case + версия, например booking-created.v2.json).
 *
 * Продюсер проверяет payload перед записью в outbox, консьюмер - при чтении из Kafka.
 * Если пришла версия новее, чем знает консьюмер, проверяем по последней известной
 * (совместимые изменения = только добавление необязательных полей).
 */
@Component
public class SchemaRegistry {

    private final JsonSchemaFactory factory = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V7);
    private final Map<String, Optional<JsonSchema>> cache = new ConcurrentHashMap<>();

    public List<String> validateEnvelope(JsonNode envelope) {
        JsonSchema schema = load("schemas/envelope.json")
                .orElseThrow(() -> new IllegalStateException("envelope.json не найден"));
        return validate(schema, envelope);
    }

    public List<String> validatePayload(String eventType, int version, JsonNode payload) {
        for (int v = version; v >= 1; v--) {
            Optional<JsonSchema> schema = load(path(eventType, v));
            if (schema.isPresent()) {
                return validate(schema.get(), payload);
            }
        }
        return List.of("Нет схемы для события " + eventType + " v" + version);
    }

    public static String path(String eventType, int version) {
        // BookingCreated -> booking-created
        String kebab = eventType.replaceAll("([a-z])([A-Z])", "$1-$2").toLowerCase();
        return "schemas/" + kebab + ".v" + version + ".json";
    }

    private List<String> validate(JsonSchema schema, JsonNode node) {
        return schema.validate(node).stream().map(ValidationMessage::getMessage).sorted().toList();
    }

    private Optional<JsonSchema> load(String resource) {
        return cache.computeIfAbsent(resource, r -> {
            try (InputStream in = getClass().getClassLoader().getResourceAsStream(r)) {
                return in == null ? Optional.empty() : Optional.of(factory.getSchema(in));
            } catch (IOException e) {
                throw new IllegalStateException("Не удалось прочитать схему " + r, e);
            }
        });
    }
}
