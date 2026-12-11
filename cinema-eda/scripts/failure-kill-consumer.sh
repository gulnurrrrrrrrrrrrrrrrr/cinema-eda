#!/usr/bin/env bash
# Отказ: остановлен консьюмер (payment-service).
source "$(dirname "$0")/lib.sh"
SHOW=2603

title "Отказ консьюмера: payment-service остановлен"
info "ОЖИДАНИЕ: бронирование продолжает приниматься (201), бронь ждёт в PENDING_PAYMENT,"
info "          события копятся в Kafka (растёт lag группы payment-service);"
info "          после запуска payment-service дочитывает с сохранённого offset и сага завершается."

docker compose stop payment-service > /dev/null 2>&1
step "payment-service остановлен"
S=$(free_seat $SHOW)
R=$(book 31 $SHOW "$S" kill-consumer)
B=$(body_of "$R" | jget "['bookingId']")
check "POST /bookings при упавшем консьюмере" "201" "$(code_of "$R")"
sleep 5
check "бронь ждёт оплату" "PENDING_PAYMENT" "$(booking_status "$B")"
step "Lag группы payment-service (сообщения ждут в Kafka):"
kafka_bin kafka-consumer-groups.sh --describe --group payment-service 2>/dev/null | grep -E "GROUP|booking-events" | sed 's/^/    /'

step "Запускаем payment-service"
docker compose start payment-service > /dev/null 2>&1
wait_healthy "$PAYMENT" 120
check "после восстановления сага завершилась" "CONFIRMED" "$(wait_for "booking_status $B" CONFIRMED 60)"
check "платёж проведён ровно один раз" "1" "$(psql_payment "SELECT count(*) FROM payments WHERE booking_id='$B'")"
step "Lag после восстановления:"
kafka_bin kafka-consumer-groups.sh --describe --group payment-service 2>/dev/null | grep -E "GROUP|booking-events" | sed 's/^/    /'
summary
