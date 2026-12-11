#!/usr/bin/env bash
# Эволюция схемы BookingCreated v1 -> v2 (добавлено необязательное поле channel).
# 1) JUnit-тест SchemaEvolutionTest (в Maven-контейнере);
# 2) живая система: продюсер пишет v2, "старый" консьюмер payment-service (знает только v1) его обрабатывает;
#    вручную публикуем событие v1 - "новый" консьюмер notification-service его обрабатывает без channel.
source "$(dirname "$0")/lib.sh"

title "1. JUnit: SchemaEvolutionTest"
SRC=$(pwd -W 2>/dev/null || pwd)
docker run --rm -v "$SRC:/build" -v cinema-m2:/root/.m2 -w /build maven:3.9-eclipse-temurin-21 \
  mvn -B -q -pl common test > /dev/null 2>&1
cat common/target/surefire-reports/*SchemaEvolutionTest.txt 2>/dev/null | sed 's/^/    /'
check "тесты эволюции схем" "Tests run: 9, Failures: 0, Errors: 0" \
  "$(grep -o 'Tests run: [0-9]*, Failures: [0-9]*, Errors: [0-9]*' common/target/surefire-reports/*SchemaEvolutionTest.txt)"

title "2. v2-событие обрабатывается старым консьюмером (payment-service знает только v1)"
SHOW=2602
S=$(free_seat $SHOW)
R=$(curl -s -X POST "$TICKET/bookings" -H 'Content-Type: application/json' \
  -d "{\"userId\":21,\"showId\":$SHOW,\"seat\":\"$S\",\"channel\":\"BOX_OFFICE\"}")
B=$(echo "$R" | jget "['bookingId']")
sleep 3
V=$(psql_ticket "SELECT payload->>'schemaVersion' || ' channel=' || (payload->'payload'->>'channel') FROM outbox WHERE event_key='$B' AND event_type='BookingCreated'")
info "outbox ticket-service: BookingCreated v$V"
check "версия события" "2 channel=BOX_OFFICE" "$V"
check "payment-service (v1-консьюмер) провёл оплату" "PAID" "$(wait_for "psql_payment \"SELECT status FROM payments WHERE booking_id='$B'\"" PAID 15)"
check "notification-service (v2-консьюмер) прочитал channel" "1" \
  "$(wait_for "psql_notif \"SELECT count(*) FROM notifications WHERE booking_id='$B' AND message LIKE '%BOX_OFFICE%'\"" 1 10)"

title "3. v1-событие обрабатывается новым консьюмером (notification-service, channel отсутствует)"
# Та же бронь $B, но событие в старом формате v1 и с новым eventId: payment-service не спишет деньги
# второй раз (платёж по брони уже есть), а notification-service создаст уведомление без channel.
EID=$("$PY" -c "import uuid; print(uuid.uuid4())")
BID=$B
NOW=$(date -u +%Y-%m-%dT%H:%M:%SZ)
MSG="{\"eventId\":\"$EID\",\"eventType\":\"BookingCreated\",\"schemaVersion\":1,\"occurredAt\":\"$NOW\",\"correlationId\":\"schema-v1\",\"aggregateId\":\"$BID\",\"payload\":{\"bookingId\":\"$BID\",\"userId\":21,\"showId\":$SHOW,\"seat\":\"$S\",\"amount\":1500,\"holdExpiresAt\":\"$NOW\"}}"
echo "$BID|$MSG" | docker exec -i kafka-1 /opt/kafka/bin/kafka-console-producer.sh --bootstrap-server kafka-1:9092 \
  --topic booking-events --property parse.key=true --property key.separator='|'
info "Опубликовано старое событие v1 без поля channel (eventId=$EID)"
check "уведомление по v1-событию создано" "1" \
  "$(wait_for "psql_notif \"SELECT count(*) FROM notifications WHERE event_id='$EID'\"" 1 15)"
info "Текст: $(psql_notif "SELECT message FROM notifications WHERE event_id='$EID'")"
check "payment-service не списал повторно (1 платёж на бронь)" "1" "$(psql_payment "SELECT count(*) FROM payments WHERE booking_id='$B'")"
summary
