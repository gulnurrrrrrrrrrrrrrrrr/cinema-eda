#!/usr/bin/env bash
# Полный бизнес-сценарий саги: успех, отказ оплаты (компенсация), таймаут удержания (компенсация + возврат денег).
source "$(dirname "$0")/lib.sh"
SHOW=2501

title "1. Успешная бронь: hold -> оплата -> подтверждение -> место SOLD"
S=$(free_seat $SHOW)
R=$(book 7 $SHOW "$S" demo-happy)
info "POST /bookings -> $R"
check "HTTP код" "201" "$(code_of "$R")"
B=$(body_of "$R" | jget "['bookingId']")
step "GET /users/7/bookings сразу после своей записи -> read-your-writes (primary)"
curl -s -o /dev/null -D - "$TICKET/users/7/bookings" | grep -iE "x-read-from|x-consistency" | sed 's/^/    /'
check "статус брони" "CONFIRMED" "$(wait_for "booking_status $B" CONFIRMED 20)"
check "место в seat-service" "SOLD" "$(wait_for "psql_seat \"SELECT status FROM show_seats WHERE booking_id='$B'\"" SOLD 10)"
check "платёж в payment-service" "PAID" "$(psql_payment "SELECT status FROM payments WHERE booking_id='$B'")"
check "уведомлений (Created, PaymentSucceeded, Confirmed)" "3" \
  "$(wait_for "psql_notif \"SELECT count(*) FROM notifications WHERE booking_id='$B'\"" 3 10)"

title "2. Оплата отклонена (userId=13): компенсация - бронь CANCELLED, место снова AVAILABLE"
S=$(free_seat $SHOW)
R=$(book 13 $SHOW "$S" demo-declined)
info "POST /bookings -> $R"
B=$(body_of "$R" | jget "['bookingId']")
check "статус брони" "CANCELLED" "$(wait_for "booking_status $B" CANCELLED 20)"
check "причина отмены" "PAYMENT_FAILED" "$(psql_ticket "SELECT cancel_reason FROM bookings WHERE id='$B'")"
check "место освобождено" "AVAILABLE" \
  "$(wait_for "psql_seat \"SELECT status FROM show_seats WHERE show_id=$SHOW AND seat_label='$S'\"" AVAILABLE 10)"
check "платёж" "FAILED" "$(psql_payment "SELECT status FROM payments WHERE booking_id='$B'")"

title "3. Таймаут удержания: оплата 'зависла', удержание истекло -> отмена и ВОЗВРАТ денег"
info "Замедляем payment-service на 15 с (платёжный шлюз отвечает медленно)"
curl -s -X POST "$PAYMENT/admin/chaos?delayMs=15000" > /dev/null
S=$(free_seat $SHOW)
R=$(book 8 $SHOW "$S" demo-timeout)
B=$(body_of "$R" | jget "['bookingId']")
info "Бронь $B создана, статус $(booking_status "$B")"
info "Помечаем удержание истёкшим (задача seat-service освободит место в течение 5 с)"
curl -s -X POST "$SEAT/admin/holds/$B/expire-now"; echo
check "бронь отменена по таймауту" "CANCELLED" "$(wait_for "booking_status $B" CANCELLED 20)"
check "причина" "HOLD_EXPIRED" "$(psql_ticket "SELECT cancel_reason FROM bookings WHERE id='$B'")"
info "Ждём, пока 'медленная' оплата всё-таки пройдёт и придёт компенсация (возврат)..."
check "платёж после отмены возвращён" "REFUNDED" \
  "$(wait_for "psql_payment \"SELECT status FROM payments WHERE booking_id='$B'\"" REFUNDED 40)"
check "место свободно" "AVAILABLE" "$(psql_seat "SELECT status FROM show_seats WHERE show_id=$SHOW AND seat_label='$S'")"
curl -s -X POST "$PAYMENT/admin/chaos?delayMs=0" > /dev/null
step "Цепочка уведомлений по брони $B:"
curl -s "$NOTIF/notifications?bookingId=$B" | "$PY" -c "import sys,json; [print('    -', n['eventType'], ':', n['message']) for n in json.load(sys.stdin)]"

title "4. Запросы чтения"
step "GET /movies (2 раза: MISS -> HIT из Redis)"
docker exec redis redis-cli DEL movies:all > /dev/null
curl -s -o /dev/null -D - "$TICKET/movies" | grep -iE "x-cache|x-read-from" | sed 's/^/    /'
curl -s -o /dev/null -D - "$TICKET/movies" | grep -iE "x-cache|x-read-from" | sed 's/^/    /'
step "GET /shows/$SHOW/seats (доступность мест)"
curl -s "$SEAT/shows/$SHOW/seats" | "$PY" -c "import sys,json; d=json.load(sys.stdin); print('    ', {k: d[k] for k in ('showId','total','available','held','sold')})"
step "GET /reports/top-movies (топ-5 за 30 дней)"
curl -s "$TICKET/reports/top-movies?limit=5" | "$PY" -c "import sys,json; [print('    ', m['title'], m['tickets'], m['revenue']) for m in json.load(sys.stdin)]"
step "GET /reports/revenue-by-cinema"
curl -s "$TICKET/reports/revenue-by-cinema" | "$PY" -c "import sys,json; [print('    ', c['cinema'], c['city'], c['tickets'], c['revenue']) for c in json.load(sys.stdin)]"
step "GET /users/7/bookings?consistency=eventual (чтение с реплики)"
curl -s -o /dev/null -D - "$TICKET/users/7/bookings?consistency=eventual" | grep -iE "x-read-from|x-consistency" | sed 's/^/    /'

summary
