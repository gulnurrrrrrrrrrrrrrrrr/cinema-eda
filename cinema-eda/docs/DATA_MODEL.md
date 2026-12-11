# Модели данных и хранение

У каждого сервиса **своя** база. Между базами нет внешних ключей: `show_id` в seat-db и `booking_id` в payment-db
ссылаются на данные другого сервиса, и согласованность обеспечивают события. Схемы создаёт Flyway
(`src/main/resources/db/migration`). Общие таблицы `outbox` и `processed_events` лежат в
[common/.../db/common/V0_1__outbox_inbox.sql](../common/src/main/resources/db/common/V0_1__outbox_inbox.sql).

## ticket-db (ticket-service)

Файл схемы: [V1__schema.sql](../ticket-service/src/main/resources/db/migration/V1__schema.sql).

```
cinemas(id PK, name UNIQUE NOT NULL, city NOT NULL)
halls(id PK, cinema_id FK→cinemas, name, rows_count CHECK 1..26, seats_per_row CHECK 1..99, UNIQUE(cinema_id, name))
movies(id PK, title, genre, duration_min CHECK >0, release_year CHECK 1900..2100, UNIQUE(title, release_year))
shows(id PK, movie_id FK→movies, hall_id FK→halls, starts_at, base_price CHECK >=0, UNIQUE(hall_id, starts_at))
bookings(id, user_id CHECK >0, show_id FK→shows, seat_label CHECK '^[A-Z][0-9]{1,2}$', price CHECK >=0,
         status CHECK IN (PENDING_PAYMENT, CONFIRMED, CANCELLED), cancel_reason CHECK IN (...),
         CHECK ((status='CANCELLED') = (cancel_reason IS NOT NULL)), channel, hold_expires_at,
         created_at, updated_at, version,
         PRIMARY KEY (id, created_at)) PARTITION BY RANGE (created_at)
outbox, processed_events
```

## seat-db (seat-service)

Файл схемы: [V1__schema.sql](../seat-service/src/main/resources/db/migration/V1__schema.sql).

```
show_seats(id PK, show_id, seat_id, seat_label, status CHECK IN (AVAILABLE, HELD, SOLD),
           booking_id, user_id, hold_expires_at, updated_at, version,
           UNIQUE(show_id, seat_id), UNIQUE(show_id, seat_label),
           CHECK ((status='HELD') = (hold_expires_at IS NOT NULL)),      -- у удержания всегда есть срок
           CHECK ((status='AVAILABLE') = (booking_id IS NULL)))          -- у свободного места нет владельца
```

## payment-db и notification-db

```
payments(id PK, booking_id UNIQUE NOT NULL, user_id, amount CHECK >=0, status CHECK IN (PAID, FAILED, REFUNDED),
         failure_reason, CHECK ((status='FAILED') = (failure_reason IS NOT NULL)), created_at, updated_at)
notifications(id PK, event_id UNIQUE, event_type, booking_id, user_id, message, created_at)
```

## Индексы: каждый оправдан реальным запросом

| Индекс | Запрос, который он обслуживает |
|---|---|
| `bookings (user_id, created_at DESC)` | `GET /users/{id}/bookings`: брони пользователя, новые сверху |
| `bookings (created_at) INCLUDE (show_id, price) WHERE status='CONFIRMED'` | отчёты `top-movies`, `revenue-by-cinema`: частичный покрывающий индекс, index-only scan |
| `shows (movie_id, starts_at)` | `GET /shows?movieId=&date=` |
| `shows (starts_at)` | `GET /shows?date=` |
| `show_seats UNIQUE (show_id, seat_id)` | карта мест `WHERE show_id=? ORDER BY seat_id` и защита от дублей |
| `show_seats UNIQUE (show_id, seat_label)` | `SELECT ... FOR UPDATE` при удержании места |
| `show_seats (hold_expires_at) WHERE status='HELD'` | job истечения удержаний: в индексе единицы строк, а не 270 000 |
| `show_seats (booking_id) WHERE booking_id IS NOT NULL` | снятие удержания по брони (`DELETE /holds/{bookingId}`) |
| `payments UNIQUE (booking_id)`, `payments (user_id, created_at DESC)` | один платёж на бронь, `GET /payments?userId=` |
| `notifications (user_id, created_at DESC)`, `(booking_id)` | лента пользователя, история брони |
| `outbox (seq) WHERE published_at IS NULL` | relay выбирает только неотправленные |

## EXPLAIN ANALYZE (полный вывод: [results/explain.txt](results/explain.txt))

**1. Отчёт за прошлый месяц: partition pruning.** Из 14 секций читается только `bookings_2026_11`:

```
HashAggregate (actual time=22.769..22.775 rows=5 loops=1)
  ->  Hash Join ...
        ->  Seq Scan on bookings_2026_11 b (actual time=0.018..10.776 rows=25642 loops=1)
              Filter: ((created_at >= '2026-11-01') AND (created_at < '2026-12-01') AND (status = 'CONFIRMED'))
Execution Time: 22.857 ms
```

Для сравнения: тот же агрегат без фильтра по дате идёт через `Parallel Append` по **всем** секциям.

**2. Топ фильмов за 7 дней: pruning во время выполнения + index-only scan по частичному покрывающему индексу:**

```
Append (actual time=0.190..0.987 rows=2894 loops=1)
  Subplans Removed: 6                                    <- секции отброшены (now() вычисляется при выполнении)
  ->  Index Only Scan using bookings_2026_12_created_at_show_id_price_idx on bookings_2026_12
        Index Cond: (created_at >= (now() - '7 days'::interval))
        Heap Fetches: 46
Execution Time: ~2.6 ms
```

**3. Брони пользователя: индекс `(user_id, created_at DESC)` в каждой секции:**

```
->  Bitmap Index Scan on bookings_2026_10_user_id_created_at_idx (actual time=0.076..0.076 rows=7 loops=1)
      Index Cond: (user_id = 42)
Execution Time: 0.768 ms
```

**4. Карта мест (seat-db, 270 000 строк):**

```
Index Scan using uq_show_seat on show_seats (actual time=0.138..0.177 rows=100 loops=1)
  Index Cond: (show_id = 2500)
Execution Time: 0.208 ms
```

**5. Job истечения удержаний:** `Index Scan using idx_show_seats_expiring`, 0.034 ms.

## Секционирование bookings

| Вопрос | Ответ |
|---|---|
| Метод | `PARTITION BY RANGE (created_at)`, секция на месяц (−6…+6 месяцев) + `bookings_default` |
| Почему range по дате | Отчёты всегда за период (pruning), историю удобно архивировать `DETACH PARTITION`, старые секции не меняются и хорошо кэшируются |
| Почему не hash(user_id) | Hash равномерно размазывает запись, но отчёты за период читали бы все секции. Hash нужен при шардировании по узлам, у нас один узел |
| Риск горячей секции | Все вставки идут в текущий месяц. На одном узле это нормально: индексы текущей секции небольшие и в памяти. В распределённой системе пришлось бы делить ещё и по hash |
| Ограничение | PK и UNIQUE обязаны включать `created_at`, поэтому PK `(id, created_at)`. Уникальность «одно место — одна бронь» обеспечивает seat-db (`UNIQUE(show_id, seat_id)`) |
| Обслуживание | Секции на год создаёт миграция. В production их создаёт заранее pg_partman или cron. `bookings_default` страхует от вставки вне диапазона |

## Объём данных (seed)

[ticket V2__seed.sql](../ticket-service/src/main/resources/db/migration/V2__seed.sql),
[seat V2__seed.sql](../seat-service/src/main/resources/db/migration/V2__seed.sql)

| Таблица | Строк |
|---|---|
| movies | 60 |
| shows | 2 700 |
| bookings | ~108 000 (5 месячных секций) |
| show_seats | 270 000 |

Данные детерминированы: правило «место занято» и id брони (`md5(show, seat)`) одинаковы в ticket-db и seat-db,
поэтому две независимые базы согласованы между собой. Популярность фильмов искажена квадратичной функцией
(`popularity^2`), чтобы топ продаж был содержательным.

## Транзакции и согласованность

| Механизм | Где | Зачем |
|---|---|---|
| READ COMMITTED + `SELECT ... FOR UPDATE` | `HoldService.hold` | ровно один победитель на место (тест: 100 параллельных запросов → 1×201, 99×409) |
| Идемпотентное удержание по bookingId | `HoldService.hold` | повтор после таймаута возвращает тот же результат, не 409 |
| Optimistic locking (`@Version`) | `Booking` | «оплата прошла» и «удержание истекло» одновременно: один из двух получит конфликт, Kafka повторит событие |
| `FOR UPDATE SKIP LOCKED` | outbox relay, job истечения | несколько экземпляров не берут одну строку и не ждут друг друга |
| Outbox в той же транзакции | все продюсеры | бизнес-данные и событие атомарны |
| Inbox в той же транзакции | все консьюмеры | обработка и отметка «обработано» атомарны |
