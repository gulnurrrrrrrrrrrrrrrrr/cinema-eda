# События, схемы и гарантии доставки

## Топики

| Топик | Продюсер | События | Ключ | Консьюмеры (consumer group) |
|---|---|---|---|---|
| `booking-events` | ticket-service | BookingCreated (v2), BookingConfirmed, BookingCancelled | bookingId | payment-service, seat-service, notification-service |
| `payment-events` | payment-service | PaymentSucceeded, PaymentFailed, PaymentRefunded | bookingId | ticket-service, notification-service |
| `seat-events` | seat-service | SeatHoldExpired, SeatAllocationFailed | bookingId | ticket-service, notification-service |
| `catalog-events` | ticket-service | ShowCreated, MovieCreated | showId / movieId | seat-service, ticket-service-cache |
| `<topic>.DLT` | error handler любого консьюмера | исходное сообщение + причина | тот же | просмотр и replay через `/admin/dlq` |

Параметры всех топиков:

- **3 партиции.** В группе может параллельно работать до 3 консьюмеров.
- **replication factor 3, `min.insync.replicas=2`.** Продюсер пишет с `acks=all` и `enable.idempotence=true`:
  запись подтверждают минимум 2 брокера, поэтому потеря одного брокера не теряет данные и не останавливает запись.

Итого 10 бизнес-событий: 3 продюсера (ticket, seat, payment) и 4 консьюмера (все сервисы).

## Конверт события

Каждое сообщение имеет одинаковый конверт ([schemas/envelope.json](../common/src/main/resources/schemas/envelope.json)):

```json
{
  "eventId": "33f0e790-7f47-4903-86fe-325199c5d526",
  "eventType": "PaymentSucceeded",
  "schemaVersion": 1,
  "occurredAt": "2026-12-11T10:32:19.568Z",
  "correlationId": "demo-001",
  "aggregateId": "232b8bc3-207f-4e03-880e-3a8893eba3d1",
  "payload": { "paymentId": "...", "bookingId": "232b8bc3-...", "userId": 1, "amount": 1500.00 }
}
```

| Поле | Назначение |
|---|---|
| `eventId` | Ключ идемпотентности (inbox, `processed_events`). |
| `eventType` + `schemaVersion` | По ним выбирается JSON Schema для проверки. |
| `occurredAt` | Время события. |
| `aggregateId` | Бизнес-ключ; он же ключ Kafka-сообщения, поэтому порядок событий одной брони сохраняется. |
| `correlationId` | Сквозной id: тот же id приходит в заголовке Kafka `correlationId` и в HTTP-заголовке `X-Correlation-Id`, печатается в каждой строке лога `[cid=...]`. |

## Схемы и проверка

JSON Schema (draft-07) лежат в [common/src/main/resources/schemas](../common/src/main/resources/schemas),
по одному файлу на тип и версию: `booking-created.v1.json`, `booking-created.v2.json` и т.д.

- **Продюсер** проверяет payload по схеме до записи в outbox (`OutboxWriter`). Несоответствие — ошибка в коде,
  транзакция откатывается.
- **Консьюмер** проверяет конверт и payload при чтении (`EventParser`). Несоответствие, битый JSON или неизвестный
  тип считаются ядовитым сообщением: `NonRetryableEventException`, сразу DLQ, без повторов.
- **Неизвестная версия.** Если версия новее, чем знает консьюмер, проверка идёт по последней известной версии.
  Совместимые изменения — только добавление необязательных полей.

## Эволюция схемы: BookingCreated v1 → v2

В v2 добавлено **необязательное** поле `channel` (`WEB | MOBILE | BOX_OFFICE`). ticket-service пишет v2.

| Консьюмер | Знает версию | Что происходит |
|---|---|---|
| payment-service | только v1 (`BookingCreatedV1` без `channel`) | v2 читается: лишнее поле игнорируется (tolerant reader, `FAIL_ON_UNKNOWN_PROPERTIES=false`) |
| notification-service | v2 | читает `channel`; для старых событий v1 пишет «канал: не указан» |

Совместимость в обе стороны проверяют:

- [SchemaEvolutionTest](../common/src/test/java/com/cinema/common/events/SchemaEvolutionTest.java): 9 тестов;
- `scripts/schema-evolution-test.sh` на живой системе: событие v1 публикуется вручную в Kafka.

Результат: [results/schema-evolution-test.txt](results/schema-evolution-test.txt).

Правила эволюции, которые мы соблюдаем:

- **Совместимо:** добавить необязательное поле.
- **Ломающие изменения:** удалить или переименовать поле, сделать поле обязательным, сменить тип.
  Такие изменения требуют нового `eventType` или нового топика и периода двойной публикации.

## JSON vs Avro vs Protobuf

| | JSON + JSON Schema (выбрано) | Avro + Schema Registry | Protobuf |
|---|---|---|---|
| Размер и скорость | Текст, больше и медленнее | Компактный бинарный формат | Компактный бинарный формат, очень быстрый |
| Читаемость | Видно глазами в логах, DLQ, `kafka-console-consumer`, в БД (`jsonb`) | Нужен декодер и схема | Нужен декодер и `.proto` |
| Схема | Отдельно (JSON Schema), проверка в коде | Обязательна, writer и reader schema, Registry проверяет совместимость при регистрации | Обязательна (`.proto`), совместимость по номерам полей |
| Эволюция | Вручную по правилам: только необязательные поля | Встроенная (default-значения), режимы BACKWARD / FORWARD / FULL | Встроенная: новые номера полей, неизвестные поля сохраняются |
| Инфраструктура | Ничего лишнего | + Schema Registry (ещё один сервис, точка отказа) | Генерация кода, Registry опционален |

**Почему JSON.**

- Учебная система с небольшим потоком событий: важнее наглядность. На защите сообщение видно в DLQ, в outbox
  (`jsonb`) и в консоли Kafka без дополнительных инструментов.
- Контракт всё равно явный: версионированные JSON Schema с проверкой у продюсера и консьюмера.
- Совместимость проверяет тест.

**Когда перейти на Avro.** При росте нагрузки (размер сообщения и CPU на сериализацию) и числа команд,
когда нужна автоматическая проверка совместимости при регистрации схемы. Тогда разумно взять Avro и
Confluent / Apicurio Schema Registry с режимом совместимости `BACKWARD`.

## Гарантия доставки

**At-least-once + идемпотентные консьюмеры = эффект ровно один раз.**

1. **Transactional outbox.** Бизнес-изменение и событие пишутся в одной транзакции БД, поэтому событие
   не потеряется, даже если Kafka недоступна.
2. **Relay.** Каждые 500 мс берёт строки `published_at IS NULL` (`FOR UPDATE SKIP LOCKED`, по порядку `seq`),
   отправляет их с `acks=all` и помечает отправленными. Сбой между `send` и `UPDATE` даёт повторную отправку
   (дубликат допустим).
3. **Консьюмер.** Offset коммитится после успешной транзакции (повтор после падения — снова дубликат).
   В той же транзакции, что и обработка, выполняется
   `INSERT INTO processed_events(event_id) ... ON CONFLICT DO NOTHING`. 0 строк — дубликат, пропускаем.
4. **Ошибки обработки.**
   - Временные: `DefaultErrorHandler` повторяет 4 раза с экспоненциальной задержкой 1, 2, 4, 8 с,
     затем `<topic>.DLT`.
   - Ядовитые: сразу в DLT.
   - DLQ можно посмотреть (`GET /admin/dlq/{topic}.DLT`) и переиграть (`POST .../replay`, отдельная
     consumer group `dlq-replayer`, каждое сообщение переигрывается один раз).
5. **Порядок.** Ключ = bookingId, внутри партиции порядок сохраняется. В консьюмере 1 поток на партицию.
   При повторе DefaultErrorHandler делает seek на ту же запись, поэтому порядок не нарушается.

**Почему не exactly-once транзакции Kafka.**

- Они работают только в связке Kafka→Kafka.
- У нас побочный эффект — запись в PostgreSQL, и атомарность «БД + Kafka» дают outbox и inbox.
