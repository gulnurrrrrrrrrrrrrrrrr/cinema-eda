#!/usr/bin/env bash
# Отказ: seat-service отвечает медленно (3 с при таймауте чтения 2 с).
source "$(dirname "$0")/lib.sh"
SHOW=2605

title "Медленный сервис: seat-service отвечает 3 с (read timeout ticket-service = 2 с)"
info "ОЖИДАНИЕ: каждая попытка обрывается по таймауту 2 с, 3 попытки с паузами ~200 мс и ~400 мс (+jitter),"
info "          итог 503 примерно за 6-7 с вместо бесконечного ожидания; затем circuit breaker OPEN -> 503 сразу."
info "          Удержание, которое seat-service всё же сделал после таймаута, снимется задачей истечения (самовосстановление)."

curl -s -X POST "$SEAT/admin/chaos?delayMs=3000" > /dev/null
for i in 1 2 3; do
  S=$(free_seat $SHOW)
  T0=$(date +%s%3N)
  R=$(book 34 $SHOW "$S" slow-$i)
  T1=$(date +%s%3N)
  info "попытка $i: HTTP $(code_of "$R") за $((T1 - T0)) мс -> $(body_of "$R" | jget "['message']")"
  LAST=$(code_of "$R"); LAST_MS=$((T1 - T0))
done
check "медленный seat-service -> 503" "503" "$LAST"
check_true "после размыкания цепи ответ быстрый" "последний 503 < 500 мс (фактически $LAST_MS мс)" test "$LAST_MS" -lt 500
check "circuit breaker" "OPEN" "$(curl -s "$TICKET/admin/circuit-breaker" | jget "['state']")"
step "Логи ticket-service: экспоненциальная задержка с jitter"
docker compose logs --since 60s ticket-service 2>/dev/null | grep -E "Retry #|Circuit breaker" | head -6 | cut -c1-200 | sed 's/^/    /'
step "Осиротевшие удержания (seat-service выполнил hold после таймаута клиента):"
psql_seat "SELECT seat_label, status, hold_expires_at FROM show_seats WHERE show_id=$SHOW AND status='HELD'" | sed 's/^/    /'
info "-> бронь для них не создана; задача истечения освободит их по hold_expires_at"

step "Убираем задержку, ждём HALF_OPEN"
curl -s -X POST "$SEAT/admin/chaos?delayMs=0" > /dev/null
sleep 11
S=$(free_seat $SHOW)
check "бронирование снова работает" "201" "$(code_of "$(book 34 $SHOW "$S" slow-recovered)")"
summary
