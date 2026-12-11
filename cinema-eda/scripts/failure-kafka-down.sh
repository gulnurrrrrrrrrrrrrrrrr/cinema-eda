#!/usr/bin/env bash
# Отказ Kafka: 1) один брокер из трёх; 2) весь кластер.
source "$(dirname "$0")/lib.sh"
SHOW=2608
kafka2() { local tool="$1"; shift; docker exec kafka-2 "/opt/kafka/bin/$tool" --bootstrap-server kafka-2:9092 "$@"; }

title "Kafka: падение одного брокера (RF=3, min.insync.replicas=2)"
info "ОЖИДАНИЕ: кластер продолжает работать, лидеры партиций переезжают, ISR = 2 реплики, сага проходит."
docker compose stop kafka-3 > /dev/null 2>&1
sleep 5
step "Топик booking-events без kafka-3:"
kafka2 kafka-topics.sh --describe --topic booking-events 2>/dev/null | grep -v "^Topic:" | sed 's/^/    /'
S=$(free_seat $SHOW)
R=$(book 37 $SHOW "$S" one-broker-down)
B=$(body_of "$R" | jget "['bookingId']")
check "сага при 2 из 3 брокеров" "CONFIRMED" "$(wait_for "booking_status $B" CONFIRMED 40)"
docker compose start kafka-3 > /dev/null 2>&1

title "Kafka: недоступен весь кластер"
info "ОЖИДАНИЕ: POST /bookings всё равно 201 (бронь и событие сохраняются в одной транзакции в outbox),"
info "          бронь в PENDING_PAYMENT, outbox копит неотправленные события, /health kafka = DEGRADED;"
info "          после запуска Kafka relay отправляет накопленное и сага завершается."
docker compose stop kafka-1 kafka-2 kafka-3 > /dev/null 2>&1
sleep 3
S=$(free_seat $SHOW)
R=$(book 38 $SHOW "$S" kafka-down)
B=$(body_of "$R" | jget "['bookingId']")
check "бронирование без Kafka" "201" "$(code_of "$R")"
sleep 8
check "бронь ждёт" "PENDING_PAYMENT" "$(booking_status "$B")"
PENDING=$(curl -s "$TICKET/admin/outbox" | jget "['pending']")
check_true "события копятся в outbox" "pending > 0 (фактически $PENDING)" test "$PENDING" -gt 0
check "/health kafka" "DEGRADED" "$(curl -s "$TICKET/health" | jget "['components']['kafka']['status']")"

step "Запускаем Kafka"
docker compose start kafka-1 kafka-2 kafka-3 > /dev/null 2>&1
check "outbox опустел" "0" "$(wait_for "curl -s $TICKET/admin/outbox | jget \"['pending']\"" 0 120)"
check "сага завершилась после восстановления Kafka" "CONFIRMED" "$(wait_for "booking_status $B" CONFIRMED 120)"
summary
