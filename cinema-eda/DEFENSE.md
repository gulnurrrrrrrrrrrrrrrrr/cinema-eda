# Шпаргалка к защите

Подготовка перед защитой (5 минут):

```
docker compose down -v
docker compose up --build -d
docker compose ps
bash scripts/demo-flow.sh
```

Порядок демонстрации:

1. Диаграмма [docs/architecture.jpg](docs/architecture.jpg).
2. `demo-flow.sh`.
3. `concurrency-test.sh`.
4. Отказы: duplicate, kill-consumer, kill-service.
5. `dlq-demo.sh`.
6. `replication-lag-demo.sh`.
7. `rebalance-demo.sh`.
8. `explain.sh`.

Готовые прогоны всех скриптов лежат в [docs/results](docs/results), сводка в `SUMMARY.txt`.

---

## 1. Архитектура (10)

**Что сделано**

- 4 микросервиса, у каждого своя БД:
  - ticket-service — каталог, брони, оркестратор саги, отчёты;
  - seat-service — места, удержания;
  - payment-service — оплата, возвраты;
  - notification-service — уведомления.
- Kafka-кластер из 3 брокеров.
- Реплики двух БД.
- Redis.
- Один синхронный вызов (удержание места), всё остальное асинхронно через Kafka.

**Файлы:** [docker-compose.yml](docker-compose.yml), [docs/architecture.mmd](docs/architecture.mmd) / `.jpg`, [README.md](README.md).

**Как показать:** диаграмма → `docker compose ps` (14 healthy) → `curl :8081/health` (все компоненты).

**Вопросы**

1. *Почему удержание места синхронное, а не через Kafka?*
   Пользователю нужен мгновенный ответ «место ваше / занято» (201/409). Остальные шаги (оплата, подтверждение,
   уведомления) асинхронные. Синхронный вызов защищён таймаутом, retry с jitter и circuit breaker.
2. *Оркестрация или хореография?*
   Оркестрация: ticket-service хранит состояние саги (статус брони) и решает, что делать дальше.
   Плюсы: логика в одном месте, легко отлаживать. Минус: оркестратор знает о шагах. Участники реагируют
   на события сами (хореография внутри шагов).
3. *Чем общий модуль `common` отличается от общей БД?*
   Это только инфраструктурный код (outbox, inbox, конверт событий, схемы), а не общие данные. Бизнес-классы
   payload у каждого сервиса свои (tolerant reader), а базы полностью раздельны.
4. *Что будет, если упадёт ticket-service?*
   Новые брони не принимаются. Уже начатые саги продолжатся, когда он поднимется: события ждут в Kafka,
   outbox — в БД. Остальные сервисы работают.
5. *Как масштабировать?*
   Сервисы stateless: несколько экземпляров. Консьюмеры масштабируются до числа партиций (3).
   Relay безопасен для нескольких экземпляров (`SKIP LOCKED`). Read-your-writes хранится в Redis.

## 2. Модели данных и хранение (15)

**Что сделано**

- Нормализованные схемы с PK, FK (внутри сервиса), UNIQUE и CHECK (статусы, формат места, согласованность
  статус/срок/владелец).
- Индексы под реальные запросы.
- Запросы: доступность мест, брони пользователя, топ фильмов, выручка кинотеатров.
- Seed: 60 фильмов, 2700 сеансов, 108k броней, 270k мест.

**Файлы**

- `*/src/main/resources/db/migration/V1__schema.sql`, `V2__seed.sql`;
- [docs/DATA_MODEL.md](docs/DATA_MODEL.md);
- [docs/results/explain.txt](docs/results/explain.txt);
- `ticket-service/.../report/ReportService.java`, `booking/BookingQueries.java`, `seat-service/.../SeatMapService.java`.

**Как показать**

- `bash scripts/explain.sh`;
- `curl ":8081/reports/top-movies?limit=5"`;
- `curl :8081/reports/revenue-by-cinema`;
- `curl :8082/shows/2500/seats`;
- `curl :8081/users/42/bookings`.

**Вопросы**

1. *Почему нет FK между show_seats и shows?*
   Это разные базы разных сервисов. Ссылочная целостность между сервисами — событийная: ShowCreated создаёт места.
2. *Зачем частичный индекс `WHERE status='CONFIRMED'`?*
   Отчёты считают только подтверждённые. Индекс меньше, а `INCLUDE (show_id, price)` даёт index-only scan.
3. *Почему PK bookings — `(id, created_at)`?*
   PostgreSQL требует, чтобы уникальные ключи секционированной таблицы включали ключ секционирования.
4. *Как обеспечена уникальность места?*
   `UNIQUE(show_id, seat_id)` в seat-db плюс CHECK: свободное место ⇔ нет владельца, удержанное ⇔ есть срок.
5. *Как сгенерированы 100k+ строк быстро?*
   `generate_series` в SQL-миграции, детерминированные правила (одинаковые в двух БД, id брони = `md5(show, seat)`),
   около 2 секунд.

## 3. Кодирование и форматы данных (5)

**Что сделано**

- JSON + JSON Schema (draft-07) на каждый тип и версию.
- Проверка у продюсера (до outbox) и консьюмера (иначе DLQ).
- Эволюция BookingCreated v1→v2 (необязательный `channel`).
- JUnit-тест совместимости и проверка на живой системе.
- Сравнение форматов.

**Файлы**

- `common/src/main/resources/schemas/*.json`;
- `common/.../events/SchemaRegistry.java`, `EventParser.java`;
- `common/src/test/.../SchemaEvolutionTest.java`;
- [docs/EVENTS.md](docs/EVENTS.md).

**Как показать:** `bash scripts/schema-evolution-test.sh` (9 тестов + v2 → старый payment-service + v1 → новый notification-service).

**Вопросы**

1. *Почему JSON, а не Avro?*
   Наглядность (видно в DLQ, outbox, консоли), нет лишнего Schema Registry. Контракт всё равно явный.
   При росте нагрузки — Avro + Registry с режимом BACKWARD.
2. *Что такое backward / forward совместимость?*
   Backward: новый консьюмер читает старые данные (v2-читатель → v1-событие).
   Forward: старый консьюмер читает новые данные (v1-читатель → v2-событие). У нас обе.
3. *Какие изменения ломающие?*
   Удаление или переименование поля, смена типа, новое обязательное поле. Решение: новый eventType или топик
   и период двойной публикации.
4. *Что будет со старым консьюмером при v3?*
   Проверка по последней известной ему схеме; лишние поля игнорируются (тест `consumerKnowingOnlyV2AcceptsFutureV3`).
5. *Зачем schemaVersion в конверте?*
   Выбрать правильную схему и логику чтения без угадывания по содержимому.

## 4. Репликация и секционирование (10)

**Что сделано**

- Kafka: 3 брокера KRaft, топики с 3 партициями, RF=3, `min.insync.replicas=2`, `acks=all`.
- Rebalancing при добавлении второго экземпляра notification-service.
- PostgreSQL: primary + streaming replica для ticket-db и seat-db (`pg_basebackup`, слот репликации, hot standby).
- Read-only запросы (фильмы, сеансы, карта мест, отчёты) идут на реплику; read-your-writes после своей записи.
- RANGE-секционирование bookings по месяцам, pruning в EXPLAIN.

**Файлы**

- [docker-compose.yml](docker-compose.yml), `infra/postgres/*.sh`;
- `common/.../db/ReplicaRoutingConfig.java`, `DbRouting.java`, `ReplicationController.java`;
- `ticket-service/.../booking/ReadYourWrites.java`.

**Как показать:** `rebalance-demo.sh`, `replication-lag-demo.sh`, `failure-replica-down.sh`, `explain.sh`,
`curl :8081/admin/replication`.

**Вопросы**

1. *Как реализована маршрутизация на реплику?*
   `AbstractRoutingDataSource`: если транзакция `readOnly` и реплика жива — реплика, иначе primary.
   `LazyConnectionDataSourceProxy` откладывает выбор соединения до первого SQL, когда флаг транзакции уже известен.
2. *Как показать лаг?*
   `pg_wal_replay_pause()` на реплике: `pg_stat_replication` показывает `lag_bytes > 0`,
   `consistency=eventual` не видит новую бронь, `auto` (primary) видит.
3. *Как работает read-your-writes?*
   После брони в Redis ставится `ryw:user:{id}` на 30 с. Чтения этого пользователя в окне идут на primary.
4. *Что при отказе брокера?*
   ISR сокращается до 2, лидеры переезжают, запись идёт (`min.insync=2`). При двух упавших брокерах запись
   с `acks=all` невозможна — события ждут в outbox.
5. *Почему ключ партиции bookingId, а не showId?*
   Нужен порядок событий одной брони (Created → Cancelled → refund). showId дал бы горячие партиции на
   популярных сеансах.

6. *(найдено при тестировании)* *Почему у брокеров статические IP?*
   После остановки всего кластера Docker раздал брокерам IP в другом порядке. Клиент Kafka держал закэшированный
   адрес узла 1, успешно подключался — но уже к kafka-2, и консьюмер зависал. Закреплённые `ipv4_address`
   это устраняют. В Kubernetes ту же роль играют стабильные DNS-имена StatefulSet.

## 5. Транзакции и согласованность (15)

**Что сделано**

- Двойное бронирование исключено: READ COMMITTED + `SELECT ... FOR UPDATE`, тест 100 параллельных запросов
  (ровно 1×201).
- Optimistic locking (`@Version`) для статуса брони.
- Сага с компенсациями: отказ оплаты → отмена и освобождение места; таймаут → отмена, освобождение и возврат денег;
  место потеряно → отмена и возврат.
- Удержание на 5 минут; job каждые 5 с снимает просроченные (`SKIP LOCKED`).

**Файлы**

- `seat-service/.../HoldService.java`, `ShowSeatRepository.java`, `HoldExpiryJob.java`;
- `ticket-service/.../booking/BookingService.java`, `BookingSagaListener.java`;
- `payment-service/.../PaymentService.java`.

**Как показать:** `bash scripts/concurrency-test.sh 100`, `bash scripts/demo-flow.sh` (сценарии 2 и 3).

**Вопросы**

1. *Почему не SERIALIZABLE?*
   Конфликт на одной строке: блокировка строки даёт ту же гарантию без ошибок сериализации и повторов.
   Остальные места не блокируются.
2. *Что если 100 запросов одновременно?*
   Первый берёт блокировку строки, остальные ждут. После коммита видят HELD и получают 409.
   Это доказано тестом и проверкой в обеих БД.
3. *Что если seat-service удержал место, а ticket-service упал до сохранения брони?*
   «Осиротевшее» удержание снимет job через 5 минут. Если сохранение просто не удалось, ticket-service
   сразу шлёт `DELETE /holds/{id}` (компенсация).
4. *Оплата пришла после таймаута?*
   Бронь уже CANCELLED, BookingCancelled стоит в той же партиции после BookingCreated. payment-service сначала
   списывает, затем возвращает деньги (PaymentRefunded). Сценарий 3 в `demo-flow.sh`.
5. *Зачем optimistic lock, если есть inbox?*
   Inbox защищает от повторной обработки одного события. Optimistic lock защищает от гонки двух разных событий
   одной брони (оплата и таймаут), обработанных параллельно.

## 6. Основы распределённых систем (10)

**Что сделано**

- Таймауты 1 с / 2 с.
- Retry: 3 попытки, экспонента 200 мс·2ⁿ, jitter ±50%.
- Circuit breaker: 50% из 10 вызовов, OPEN на 10 с, HALF_OPEN — 2 пробных вызова.
- `/health` с состоянием DEGRADED.
- Graceful degradation для payment, Kafka, БД, реплики, Redis.
- Redis-кэш с инвалидацией по событиям.
- Correlation ID через HTTP, Kafka и логи.
- Сценарии отказов.

**Файлы**

- `ticket-service/.../booking/SeatClient.java`;
- `common/.../cache/JsonCache.java`, `kafka/KafkaHealthIndicator.java`, `tracing/*`;
- `scripts/failure-*.sh`.

**Поведение при отказах**

| Отказ | Поведение |
|---|---|
| payment-service | Брони принимаются (PENDING_PAYMENT), события ждут в Kafka, после запуска сага завершается. Если ждать дольше 5 минут — отмена по таймауту и возврат. |
| seat-service | 503 после retry, далее circuit breaker сразу отвечает 503. Каталог и отчёты работают. |
| Kafka | Брони принимаются, события копятся в outbox, `/health` kafka = DEGRADED. |
| Реплика | Чтения на primary, `replica` = DEGRADED. |
| Redis | Чтения из БД (`X-Cache: BYPASS`), `cache` = DEGRADED. |
| Primary БД | `/health` = DOWN (503). Консьюмеры повторяют, затем DLQ, потом replay. |

**Как показать:**

- `bash scripts/failure-kill-service.sh`, `failure-slow-service.sh`, `failure-redis-down.sh`;
- `docker compose logs | grep cid=demo-001`.

**Вопросы**

1. *Зачем jitter?*
   Без него сотни клиентов повторяют в одни и те же моменты и добивают восстанавливающийся сервис
   (thundering herd).
2. *Почему retry безопасен?*
   Удержание идемпотентно по bookingId: повтор после таймаута вернёт тот же результат.
3. *Почему 409 не размыкает цепь?*
   Это бизнес-ответ здорового сервиса. Отказом считаются только таймауты, ошибки соединения и 5xx.
4. *Как инвалидируется кэш?*
   После коммита транзакции (`afterCommit`) при каждом изменении места, плюс по событиям BookingConfirmed,
   BookingCancelled, ShowCreated, MovieCreated. TTL — страховка.
5. *Как найти все логи одного запроса?*
   `X-Correlation-Id` → MDC → заголовок Kafka и поле `correlationId` в конверте → MDC у консьюмера.
   `docker compose logs | grep cid=<id>` показывает путь через все 4 сервиса.

## 7. Event-Driven архитектура (15)

**Что сделано**

- 10 типов событий, 4 топика + DLT.
- 3 продюсера, 4 консьюмера.
- Transactional outbox у каждого продюсера.
- Inbox (`processed_events`) у каждого консьюмера.
- Retry 1–2–4–8 с, затем DLQ; просмотр и replay DLQ.
- Конверт: eventId, eventType, occurredAt, schemaVersion, aggregateId (ключ).
- Партиционирование по bookingId.
- At-least-once + идемпотентность.

**Файлы:** `common/.../outbox/*`, `inbox/Inbox.java`, `kafka/KafkaInfraConfig.java`, `kafka/DlqController.java`,
[docs/EVENTS.md](docs/EVENTS.md).

**Как показать:** `failure-duplicate-message.sh`, `dlq-demo.sh`, `failure-kafka-down.sh`, `curl :8081/admin/outbox`.

**Вопросы**

1. *Зачем outbox, почему не `kafkaTemplate.send()` в коде?*
   Двойная запись (БД и Kafka) не атомарна: коммит прошёл, отправка нет — событие потеряно; и наоборот.
   Outbox пишется в той же транзакции.
2. *Откуда берутся дубликаты?*
   Relay упал между `send` и `UPDATE`; консьюмер упал до коммита offset; ручной replay из DLQ.
3. *Как отличаются временная и ядовитая ошибки?*
   Ядовитая (битый JSON, нарушение схемы) — `NonRetryableEventException`, сразу DLQ. Временная (БД недоступна) —
   4 повтора с экспоненциальной задержкой, затем DLQ.
4. *Replay из DLQ создаст дубликаты в других группах?*
   Да, сообщение возвращается в исходный топик, но остальные группы отбросят его по eventId. Это показано
   в `dlq-demo.sh`: платёж не задвоился.
5. *Как сохраняется порядок?*
   Ключ = bookingId → одна партиция → один поток консьюмера. Relay отправляет по `seq` и прерывает пачку
   при ошибке, чтобы не обогнать неотправленное событие.

## 8. Реализация (10)

**Что сделано**

- Многомодульный Maven, один Dockerfile.
- Flyway-миграции, Spring Boot 3 / Java 21.
- Чистое разделение: контроллер → сервис (транзакции) → репозиторий/SQL.
- JUnit-тесты схем.
- Все скрипты печатают ожидаемое и фактическое поведение и PASS/FAIL.
- Небольшие git-коммиты по фичам.

**Файлы:** весь репозиторий, `git log --oneline`.

**Вопросы**

1. *Почему JdbcTemplate для отчётов, а JPA для записи?*
   Отчёты — это SQL с JOIN и агрегатами, удобнее и прозрачнее для EXPLAIN. Запись сущностей с `@Version`
   удобнее в JPA.
2. *Как создаётся схема?*
   Flyway при старте: общие `db/common` (outbox/inbox) + `db/migration` сервиса. `ddl-auto: none`.
3. *Почему `@Transactional` на `@KafkaListener`?*
   Inbox, бизнес-изменение и outbox в одной транзакции. Ошибка откатывает всё, offset не коммитится,
   сообщение повторится.
4. *Как устроен Dockerfile?*
   Этап сборки общий для всех сервисов (кэшируется один раз), финальный этап копирует jar нужного сервиса
   по `ARG SERVICE`.
5. *Как сервис узнаёт, что он DEGRADED?*
   Собственные health-индикаторы (kafka, replica, cache, seatServiceCircuit) возвращают статус DEGRADED.
   Он настроен между DOWN и UP и отдаётся с HTTP 200.

## 9. Демонстрация (10)

Сценарий на 10 минут:

1. `docker compose ps`, диаграмма (1 мин).
2. `demo-flow.sh`: успех, отказ оплаты, таймаут с возвратом. Затем `grep cid=demo-happy` по логам
   и данные в 4 БД через команды из README (3 мин).
3. `concurrency-test.sh` (1 мин).
4. `failure-kill-service.sh` и `failure-duplicate-message.sh` (2 мин).
5. `dlq-demo.sh` или `failure-kafka-down.sh` (2 мин).
6. `replication-lag-demo.sh` и `explain.sh` (1 мин).

Запасной план: если что-то не запускается, показать сохранённые выводы в `docs/results/*.txt`.

---

## Финальный чек-лист

| Требование | Реализовано | Где проверено |
|---|---|---|
| ≥4 сервиса, своя БД у каждого | ✅ 4 сервиса, 4 primary + 2 реплики | `docker compose ps` |
| PK/FK/UNIQUE/CHECK/NOT NULL | ✅ | `V1__schema.sql` ×4 |
| Индексы + EXPLAIN ANALYZE ≥2 | ✅ 6 запросов | results/explain.txt |
| Запросы: доступность, брони пользователя, топ фильмов, выручка | ✅ | results/demo-flow.txt |
| Seed 50+ фильмов, 1000+ сеансов, 100k+ строк | ✅ 60 / 2700 / 108k / 270k | results/explain.txt |
| Нет двойного бронирования (FOR UPDATE), уровень изоляции обоснован | ✅ | results/concurrency-test.txt |
| Сага + компенсации (отказ, таймаут) | ✅ | results/demo-flow.txt |
| Удержание 5 мин + job снятия | ✅ | results/demo-flow.txt (сценарий 3) |
| Тест конкурентности 50–100 запросов | ✅ 100 → 1×201 | results/concurrency-test.txt |
| Outbox в каждом продюсере | ✅ ticket, seat, payment | results/failure-kafka-down.txt |
| Inbox, уникальный eventId | ✅ | results/failure-duplicate-message.txt |
| Retry + backoff + DLQ, просмотр и replay | ✅ | results/dlq-demo.txt |
| eventId, eventType, occurredAt, schemaVersion, ключ | ✅ | envelope.json |
| Партиционирование по бизнес-ключу | ✅ bookingId | docs/EVENTS.md |
| Гарантия доставки задокументирована | ✅ | docs/EVENTS.md |
| JSON Schema + эволюция v2 + тест | ✅ | results/schema-evolution-test.txt |
| Сравнение JSON/Avro/Protobuf | ✅ | docs/EVENTS.md |
| Kafka multi-broker, RF>1, rebalancing | ✅ 3 брокера, RF=3 | results/rebalance-demo.txt, failure-kafka-down.txt |
| PG primary + streaming replica, чтения на реплику, лаг, read-your-writes | ✅ | results/replication-lag-demo.txt, failure-replica-down.txt |
| Секционирование + pruning | ✅ | results/explain.txt |
| Таймауты, retry+jitter, circuit breaker | ✅ | results/failure-slow-service.txt, failure-kill-service.txt |
| /health + деградация (payment, Kafka, БД, Redis) | ✅ | results/failure-*.txt, dlq-demo.txt |
| Redis-кэш с инвалидацией событиями | ✅ | results/failure-redis-down.txt, demo-flow.txt |
| Correlation ID через HTTP, Kafka и логи | ✅ | `docker compose logs \| grep cid=` |
| Сценарии отказов: consumer, service, дубликат, медленный сервис, реплика | ✅ | results/failure-*.txt |
| Диаграмма Mermaid + JPG | ✅ | docs/architecture.mmd / .jpg |
| README, DEFENSE, Postman | ✅ | этот файл, README.md, postman/ |
