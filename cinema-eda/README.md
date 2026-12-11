# Cinema EDA — бронирование билетов (Kafka)

## Запуск

```
docker compose up --build
```

Остановка с удалением данных: `docker compose down -v`

## Порты

| Сервис               | Порт | База данных              | Порт БД |
|----------------------|------|--------------------------|---------|
| ticket-service       | 8081 | PostgreSQL `ticketdb`    | 5543    |
| seat-service         | 8082 | PostgreSQL `seatdb`      | 5544    |
| payment-service      | 8083 | PostgreSQL `paymentdb`   | 5545    |
| notification-service | 8084 | PostgreSQL `notificationdb` | 5436 |
| Kafka                | 9092 (внутри Docker-сети) |  |  |

Пользователь PostgreSQL: `postgres` / `postgres` (для `notificationdb`: `notification_user` / `notification_pass`).

## Порядок проверки

1. Импортировать `postman/cinema-eda.json` в Postman.
2. `POST /tickets` (место A5) → билет сохранён со статусом PENDING.
3. Выполнить 4 GET-запроса: билет в ticket-service, место A5 = RESERVED в seat-service,
   платёж PAID в payment-service, 2 уведомления в notification-service.
4. Повторный `POST /tickets` на A5 → в логах seat-service отказ «место A5 уже занято»,
   нового платежа нет, есть только уведомление «Билет забронирован».
5. Логи: `docker compose logs -f ticket-service seat-service payment-service notification-service`

Данные прямо в базах:

```
docker exec -it ticket-db psql -U postgres -d ticketdb -c "select * from ticket;"
docker exec -it seat-db psql -U postgres -d seatdb -c "select * from seat order by id;"
docker exec -it payment-db psql -U postgres -d paymentdb -c "select * from payment;"
docker exec -it notification-db psql -U notification_user -d notificationdb -c "select * from notifications;"
```
