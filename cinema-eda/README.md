# Cinema EDA — бронирование билетов в кинотеатре

Event-Driven система на Apache Kafka: 4 микросервиса на Java 21 / Spring Boot 3, у каждого своя база данных,
сага бронирования с компенсациями, transactional outbox, идемпотентные консьюмеры, DLQ, реплики PostgreSQL,
секционирование, Redis-кэш, circuit breaker.

![Архитектура](docs/architecture.jpg)

Исходник диаграммы: [docs/architecture.mmd](docs/architecture.mmd) (Mermaid).

## Запуск одной командой

```
docker compose up --build -d
```

Через 1–2 минуты все 14 контейнеров будут в статусе `healthy` (`docker compose ps`).
Первый запуск после старой версии проекта (Task 6): сначала `docker compose down -v`,
потому что primary-базам нужна инициализация репликации.

Остановка: `docker compose down`, полная очистка данных: `docker compose down -v`.

## Сервисы и порты

| Компонент | Порт на хосте | Назначение |
|---|---|---|
| ticket-service | 8081 | каталог, брони, сага (оркестратор), отчёты |
| seat-service | 8082 | места сеансов, удержания, карта мест |
| payment-service | 8083 | оплата (имитация шлюза), возвраты |
| notification-service | 8084 | уведомления (второй экземпляр без порта: профиль `scale`) |
| ticket-db / ticket-db-replica | 5543 / 5553 | PostgreSQL primary + streaming replica |
| seat-db / seat-db-replica | 5544 / 5554 | PostgreSQL primary + streaming replica |
| payment-db | 5545 | PostgreSQL |
| notification-db | 5436 | PostgreSQL (`notification_user` / `notification_pass`) |
| redis | 6379 | кэш |
| kafka-1, kafka-2, kafka-3 | только внутри сети Docker | Kafka KRaft, 3 брокера |

Пароль остальных БД: `postgres` / `postgres`. У каждого сервиса `GET /health` (UP / DEGRADED / DOWN).

## API

| Метод | URL | Что делает |
|---|---|---|
| GET | `:8081/movies` | фильмы (Redis → реплика), заголовки `X-Cache`, `X-Read-From` |
| POST | `:8081/movies` | добавить фильм → `MovieCreated` → инвалидация кэша |
| GET | `:8081/shows?date=2026-12-15&movieId=1` | сеансы (реплика) |
| POST | `:8081/shows` | новый сеанс → `ShowCreated` → seat-service создаёт места |
| POST | `:8081/bookings` | `{"userId":1,"showId":2500,"seat":"A5","channel":"MOBILE"}` → 201 / 409 / 503 |
| GET | `:8081/bookings/{id}` | статус брони (primary) |
| GET | `:8081/users/{id}/bookings?consistency=auto\|strong\|eventual` | брони пользователя, read-your-writes |
| GET | `:8081/reports/top-movies?from=&to=&limit=` | топ фильмов по выручке |
| GET | `:8081/reports/revenue-by-cinema?from=&to=` | выручка по кинотеатрам |
| GET | `:8082/shows/{showId}/seats` | карта мест и доступность (Redis → реплика) |
| GET | `:8083/payments?userId=`, `:8083/payments/booking/{id}` | платежи |
| GET | `:8084/notifications?userId=&bookingId=` | уведомления |
| GET | `:8081/admin/replication`, `:8081/admin/circuit-breaker`, `:808x/admin/outbox` | наблюдение |
| GET/POST | `:808x/admin/dlq/{topic}.DLT`, `.../replay` | просмотр и повторная обработка DLQ |
| POST | `:8082/admin/chaos?delayMs=3000`, `:8082/admin/holds/{id}/expire-now` | демо отказов и таймаута |

Демо-данные: 5 кинотеатров, 20 залов по 100 мест, 60 фильмов, 2700 сеансов (120 дней назад и 14 вперёд),
108 000 броней, 270 000 мест. Сеансы в будущем: id **2401–2700** (например, 2500).

## Демо-сценарий шаг за шагом

Все скрипты — bash (на Windows запускать в Git Bash). Каждый печатает ожидаемое и фактическое поведение и `PASS/FAIL`.
Сохранённые результаты лежат в [docs/results](docs/results).

1. `bash scripts/demo-flow.sh`: успешная бронь, отказ оплаты (userId=13) с компенсацией,
   таймаут удержания с отменой и возвратом денег, кэш, реплика, отчёты.
2. `bash scripts/concurrency-test.sh 100`: 100 параллельных запросов на одно место, ровно один 201.
3. `bash scripts/schema-evolution-test.sh`: JUnit-тест эволюции схем и проверка на живой системе (v1 ↔ v2).
4. Отказы:
   - `failure-kill-consumer.sh`: остановлен консьюмер;
   - `failure-kill-service.sh`: остановлен сервис, срабатывает circuit breaker;
   - `failure-slow-service.sh`: медленный сервис, таймауты и retry с jitter;
   - `failure-duplicate-message.sh`: дубликат сообщения;
   - `failure-replica-down.sh`: остановлена реплика;
   - `failure-redis-down.sh`: недоступен Redis;
   - `failure-kafka-down.sh`: упал 1 брокер, затем весь кластер.
5. `bash scripts/dlq-demo.sh`: retry → DLQ → просмотр → replay, плюс ядовитое сообщение.
6. `bash scripts/rebalance-demo.sh`: второй экземпляр notification-service и rebalancing группы.
7. `bash scripts/replication-lag-demo.sh`: лаг реплики и read-your-writes.
8. `bash scripts/explain.sh`: EXPLAIN ANALYZE, индексы, partition pruning.
9. `bash scripts/run-all.sh`: всё сразу, результаты в `docs/results/`.

Ручная проверка: импортировать в Postman коллекцию [postman/cinema-eda.json](postman/cinema-eda.json) и пройти
запросы по порядку.

Данные в базах напрямую:

```
docker exec -it ticket-db psql -U postgres -d ticketdb -c "select id, user_id, show_id, seat_label, status, cancel_reason from bookings order by created_at desc limit 5;"
docker exec -it seat-db psql -U postgres -d seatdb -c "select show_id, seat_label, status, booking_id, hold_expires_at from show_seats where status <> 'AVAILABLE' and show_id > 2400;"
docker exec -it payment-db psql -U postgres -d paymentdb -c "select booking_id, amount, status, failure_reason from payments order by created_at desc limit 5;"
docker exec -it notification-db psql -U notification_user -d notificationdb -c "select event_type, message from notifications order by id desc limit 10;"
docker exec -it ticket-db psql -U postgres -d ticketdb -c "select event_type, event_key, published_at from outbox order by seq desc limit 10;"
docker exec kafka-1 /opt/kafka/bin/kafka-topics.sh --bootstrap-server kafka-1:9092 --describe --topic booking-events
docker exec kafka-1 /opt/kafka/bin/kafka-consumer-groups.sh --bootstrap-server kafka-1:9092 --describe --all-groups
```

## Архитектурные решения и их обоснование

**Сага бронирования (оркестрация в ticket-service).**

```
POST /bookings ─► seat-service: удержать место (HTTP, FOR UPDATE, 5 мин) ─► бронь PENDING_PAYMENT + BookingCreated
BookingCreated ─► payment-service ─► PaymentSucceeded ─► ticket: CONFIRMED + BookingConfirmed ─► seat: SOLD
                                  └► PaymentFailed    ─► ticket: CANCELLED + BookingCancelled ─► seat: место свободно
таймаут: job seat-service ─► SeatHoldExpired ─► ticket: CANCELLED(HOLD_EXPIRED) ─► BookingCancelled
                                                 ─► payment: возврат, если деньги успели списать (PaymentRefunded)
```

Почему так:

- **Удержание места синхронное.** Пользователь сразу получает «место ваше» (201) или «занято» (409).
  Это единственный синхронный вызов, и он защищён таймаутами, retry с jitter и circuit breaker.
- **Оплата и подтверждение асинхронные.** Медленный или упавший платёжный шлюз не блокирует бронирование.

**Почему Kafka.**

- Журнал с хранением и повторным чтением: консьюмер после падения продолжает со своего offset.
- Независимые consumer groups: одно событие получают payment, seat и notification.
- Порядок внутри партиции по ключу.
- Репликация (RF=3).

RabbitMQ удаляет сообщение после подтверждения и не даёт перечитать историю для нового консьюмера или replay.

**Почему PostgreSQL.**

- Транзакции ACID, а саге нужна атомарность «бизнес-данные + outbox».
- Строчные блокировки `FOR UPDATE` и `SKIP LOCKED`.
- CHECK, UNIQUE и FK-ограничения.
- Декларативное секционирование и встроенная streaming-репликация.

**Уровень изоляции READ COMMITTED + `SELECT ... FOR UPDATE`.**

- Конфликт всегда на одной известной строке (место сеанса). Блокировка строки сериализует только конкурентов
  за это место, остальные места бронируются параллельно.
- SERIALIZABLE дал бы ту же корректность, но ценой ошибок сериализации и повторов всей транзакции под нагрузкой.
- Страховка на уровне схемы: `UNIQUE(show_id, seat_id)` и CHECK статусов.
- Для переходов статуса брони (оплата и таймаут могут прийти одновременно) используется optimistic locking (`version`).

**Ключ партиционирования Kafka = bookingId.**

- Все события одной брони попадают в одну партицию, поэтому `BookingCreated` всегда обрабатывается раньше `BookingCancelled`.
  На этом построена компенсация: возврат денег после позднего платежа.
- Брони распределены равномерно, горячих партиций нет.
- `catalog-events` идёт с ключом showId/movieId.

**Секционирование bookings: RANGE(created_at) по месяцам.**

- Отчёты и архивирование всегда идут по периоду: partition pruning читает 1–2 секции вместо всех,
  а старые месяцы можно отсоединить (`DETACH`) без `DELETE`.
- Риск горячей секции: все новые записи идут в текущий месяц. На одном узле это не узкое место:
  индексы небольшие, VACUUM работает по секциям.
- При шардировании по узлам ключом стал бы hash(user_id).

**Гарантия доставки: at-least-once + идемпотентные консьюмеры.**

- Outbox relay может отправить событие повторно (упал после `send`, но до `UPDATE`), Kafka может доставить повторно.
- Каждый консьюмер в той же транзакции вставляет `eventId` в `processed_events (PRIMARY KEY)` и пропускает дубликаты.
- В итоге эффект ровно один раз.

**Реплики и read-your-writes.**

- Чтения каталога, карты мест и отчётов идут на streaming-реплику (`@Transactional(readOnly = true)`).
- Пользователь, который только что бронировал, 30 секунд читает свои брони с primary (флаг в Redis).
- Если реплика недоступна, чтения автоматически идут на primary.

Подробнее:

- [docs/DATA_MODEL.md](docs/DATA_MODEL.md): схемы, индексы, EXPLAIN;
- [docs/EVENTS.md](docs/EVENTS.md): события, схемы, форматы, гарантии;
- [DEFENSE.md](DEFENSE.md): шпаргалка к защите.

## Структура

```
cinema-eda/
├── docker-compose.yml, Dockerfile, pom.xml   (многомодульный Maven, один Dockerfile на все сервисы)
├── common/            общая инфраструктура: конверт событий, JSON Schema, outbox, inbox, DLQ, трассировка,
│                      маршрутизация на реплику, Redis-кэш, health; тест эволюции схем
├── ticket-service/    каталог, брони, сага, отчёты; Flyway: схема + 108k броней
├── seat-service/      места, удержания, job истечения; Flyway: 270k мест
├── payment-service/   оплата и возвраты
├── notification-service/
├── infra/postgres/    инициализация primary и запуск реплики
├── scripts/           демо, тест конкурентности, сценарии отказов
├── postman/           коллекция для ручной демонстрации
└── docs/              диаграмма, модели данных, события, результаты прогонов
```
