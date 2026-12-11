#!/usr/bin/env bash
# Retry с экспоненциальной задержкой -> DLQ -> просмотр -> replay; и "ядовитое" сообщение.
source "$(dirname "$0")/lib.sh"
SHOW=2609
dlq_count() { curl -s "$1/admin/dlq/$2" | "$PY" -c "import sys,json; print(len([m for m in json.load(sys.stdin) if m['failedGroup']=='$3']))"; }

title "1. Временная ошибка: БД notification-service недоступна"
info "ОЖИДАНИЕ: 4 повтора с задержками 1 с, 2 с, 4 с, 8 с; затем сообщение уходит в booking-events.DLT;"
info "          остальные сервисы не затронуты (бронь CONFIRMED). После восстановления БД - replay из DLQ,"
info "          уведомление создаётся; другие группы получают повтор, но отбрасывают его как дубликат."
BEFORE=$(dlq_count "$NOTIF" booking-events.DLT notification-service)
docker compose stop notification-db > /dev/null 2>&1
S=$(free_seat $SHOW)
R=$(book 51 $SHOW "$S" dlq-retry)
B=$(body_of "$R" | jget "['bookingId']")
check "сага не зависит от notification-service" "CONFIRMED" "$(wait_for "booking_status $B" CONFIRMED 30)"
step "Ждём исчерпания повторов (~30 с)..."
wait_for "dlq_count $NOTIF booking-events.DLT notification-service" $((BEFORE + 1)) 90 > /dev/null
step "Логи notification-service: попытки с растущей задержкой"
docker compose logs --since 120s notification-service 2>/dev/null | grep -E "Попытка|DLQ" | head -6 | cut -c1-175 | sed 's/^/    /'
check "сообщение попало в DLQ" "$((BEFORE + 1))" "$(dlq_count "$NOTIF" booking-events.DLT notification-service)"
step "GET /admin/dlq/booking-events.DLT (последнее сообщение):"
curl -s "$NOTIF/admin/dlq/booking-events.DLT" | "$PY" -c "
import sys,json; m=[x for x in json.load(sys.stdin) if x['failedGroup']=='notification-service'][-1]
print('    key=%s group=%s\n    error=%s' % (m['key'], m['failedGroup'], m['error'][:150]))"

step "Восстанавливаем БД и делаем replay"
docker compose start notification-db > /dev/null 2>&1
wait_healthy "$NOTIF" 90
sleep 20   # даём дообработаться событиям, которые ещё были в повторах
curl -s -X POST "$NOTIF/admin/dlq/booking-events.DLT/replay"; echo
curl -s -X POST "$NOTIF/admin/dlq/payment-events.DLT/replay"; echo
check "уведомления по брони восстановлены (Created, PaymentSucceeded, Confirmed)" "3" \
  "$(wait_for "psql_notif \"SELECT count(*) FROM notifications WHERE booking_id='$B'\"" 3 30)"
check "платёж не задвоился после replay" "1" "$(psql_payment "SELECT count(*) FROM payments WHERE booking_id='$B'")"

title "2. Ядовитое сообщение (битый JSON)"
info "ОЖИДАНИЕ: без повторов (NonRetryableEventException) сразу в DLQ во ВСЕХ группах-консьюмерах,"
info "          партиция не блокируется - следующая бронь проходит."
KEY="poison-$RANDOM"
echo "$KEY|{this is not json" | docker exec -i kafka-1 /opt/kafka/bin/kafka-console-producer.sh \
  --bootstrap-server kafka-1:9092 --topic booking-events --property parse.key=true --property key.separator='|'
sleep 5
POISON=$(curl -s "$NOTIF/admin/dlq/booking-events.DLT" | "$PY" -c "
import sys,json; ms=[x for x in json.load(sys.stdin) if x['key']=='$KEY']
print(len(ms)); [print('    ', x['failedGroup'], '->', x['error'][:90], file=sys.stderr) for x in ms]")
check "копий в DLQ (seat, payment, notification)" "3" "$POISON"
S=$(free_seat $SHOW)
R=$(book 52 $SHOW "$S" after-poison)
check "после ядовитого сообщения система работает" "CONFIRMED" "$(wait_for "booking_status $(body_of "$R" | jget "['bookingId']")" CONFIRMED 30)"
summary
