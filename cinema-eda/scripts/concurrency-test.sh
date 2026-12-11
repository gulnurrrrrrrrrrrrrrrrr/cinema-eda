#!/usr/bin/env bash
# Тест конкурентности: N параллельных запросов на ОДНО и то же место.
# Ожидание: ровно 1 ответ 201, остальные 409; в БД ровно одна активная бронь и одно занятое место.
source "$(dirname "$0")/lib.sh"
N=${1:-100}
SHOW=${2:-2600}
SEAT_LABEL=$(free_seat "$SHOW")
TMP=".race-tmp-$$"; mkdir -p "$TMP"   # относительный путь: понятен и bash, и curl.exe на Windows

title "Конкурентность: $N параллельных POST /bookings на сеанс $SHOW, место $SEAT_LABEL"
info "Защита: seat-service, READ COMMITTED + SELECT ... FOR UPDATE на строку места"

seq 1 "$N" | xargs -P "$N" -I{} sh -c \
  "curl -s -o $TMP/body_{} -w '%{http_code}' -X POST $TICKET/bookings -H 'Content-Type: application/json' \
   -H 'X-Correlation-Id: race-{}' -d '{\"userId\":'\$((1000 + {}))',\"showId\":$SHOW,\"seat\":\"$SEAT_LABEL\"}' > $TMP/code_{}"

OK=$(cat "$TMP"/code_* | grep -o '201' | wc -l | tr -d ' ')
CONFLICT=$(cat "$TMP"/code_* | grep -o '409' | wc -l | tr -d ' ')
OTHER=$((N - OK - CONFLICT))
info "Ответы: 201=$OK, 409=$CONFLICT, другие=$OTHER"
WINNER_FILE=$(grep -l '201' "$TMP"/code_* | head -1)
WINNER=$(cat "${WINNER_FILE/code_/body_}" 2>/dev/null | jget "['bookingId']")
info "Победитель: бронь $WINNER"
info "Пример отказа: $(cat "$(grep -l '409' "$TMP"/code_* | head -1 | sed 's/code_/body_/')")"

check "успешных бронирований (201)" "1" "$OK"
check "отказов 409 (место занято)" "$((N - 1))" "$CONFLICT"
check "строк места с владельцем в seat-db" "1" \
  "$(psql_seat "SELECT count(*) FROM show_seats WHERE show_id=$SHOW AND seat_label='$SEAT_LABEL' AND booking_id IS NOT NULL")"
check "место принадлежит победителю" "$WINNER" \
  "$(psql_seat "SELECT booking_id FROM show_seats WHERE show_id=$SHOW AND seat_label='$SEAT_LABEL'")"
check "броней на это место в ticket-db" "1" \
  "$(psql_ticket "SELECT count(*) FROM bookings WHERE show_id=$SHOW AND seat_label='$SEAT_LABEL'")"
check "сага победителя завершилась" "CONFIRMED" "$(wait_for "booking_status $WINNER" CONFIRMED 20)"
check "место продано" "SOLD" \
  "$(wait_for "psql_seat \"SELECT status FROM show_seats WHERE show_id=$SHOW AND seat_label='$SEAT_LABEL'\"" SOLD 10)"
rm -rf "$TMP"
summary
