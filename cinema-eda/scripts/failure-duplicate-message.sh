#!/usr/bin/env bash
# Отказ: дубликат сообщения. Два способа: повторная отправка из outbox (как после сбоя relay)
# и ручная повторная публикация того же сообщения в Kafka.
source "$(dirname "$0")/lib.sh"
SHOW=2606

title "Дубликат сообщения: идемпотентные консьюмеры (processed_events)"
info "ОЖИДАНИЕ: дубликат доставлен, консьюмеры пишут 'Дубликат события ... пропускаем';"
info "          платёж НЕ создаётся второй раз, уведомления НЕ дублируются, статус брони не меняется."

S=$(free_seat $SHOW)
R=$(book 35 $SHOW "$S" dup-demo)
B=$(body_of "$R" | jget "['bookingId']")
wait_for "booking_status $B" CONFIRMED 20 > /dev/null
EID=$(psql_ticket "SELECT event_id FROM outbox WHERE event_key='$B' AND event_type='BookingCreated'")
P_BEFORE=$(psql_payment "SELECT count(*) FROM payments WHERE booking_id='$B'")
N_BEFORE=$(psql_notif "SELECT count(*) FROM notifications WHERE booking_id='$B'")
info "Бронь $B CONFIRMED; событие BookingCreated eventId=$EID"
info "До: платежей=$P_BEFORE, уведомлений=$N_BEFORE"

step "1) Повторная отправка из outbox (relay упал после send, но до UPDATE published_at)"
curl -s -X POST "$TICKET/admin/outbox/$EID/republish"; echo
sleep 4

step "2) Повторная публикация того же сообщения напрямую в Kafka"
MSG=$(psql_ticket "SELECT payload::text FROM outbox WHERE event_id='$EID'")
echo "$B|$MSG" | docker exec -i kafka-1 /opt/kafka/bin/kafka-console-producer.sh --bootstrap-server kafka-1:9092 \
  --topic booking-events --property parse.key=true --property key.separator='|'
sleep 4

check "платежей по брони" "$P_BEFORE" "$(psql_payment "SELECT count(*) FROM payments WHERE booking_id='$B'")"
check "уведомлений по брони" "$N_BEFORE" "$(psql_notif "SELECT count(*) FROM notifications WHERE booking_id='$B'")"
check "статус брони" "CONFIRMED" "$(booking_status "$B")"
DUPS=$(docker compose logs --since 30s payment-service notification-service 2>/dev/null | grep -c "Дубликат события BookingCreated (eventId=$EID")
check_true "консьюмеры распознали дубликаты" "в логах >= 4 записей 'Дубликат' (2 доставки x 2 сервиса), найдено $DUPS" test "$DUPS" -ge 4
docker compose logs --since 30s payment-service notification-service 2>/dev/null | grep "Дубликат события" | cut -c1-170 | sed 's/^/    /'
summary
