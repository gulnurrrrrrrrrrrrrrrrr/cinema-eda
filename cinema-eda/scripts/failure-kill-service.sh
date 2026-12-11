#!/usr/bin/env bash
# Отказ: остановлен seat-service (цель синхронного вызова). Retry + circuit breaker + graceful degradation.
source "$(dirname "$0")/lib.sh"
SHOW=2604

title "Отказ сервиса: seat-service остановлен"
info "ОЖИДАНИЕ: POST /bookings -> 503 после 3 попыток (retry с backoff+jitter);"
info "          после 5 неудачных вызовов circuit breaker OPEN -> мгновенный 503 без обращения к seat-service;"
info "          остальное API ticket-service работает (каталог, брони, отчёты), /health = DEGRADED;"
info "          после восстановления: через 10 с HALF_OPEN -> успешные вызовы -> CLOSED."

docker compose stop seat-service > /dev/null 2>&1
step "seat-service остановлен. Бронируем 4 раза:"
for i in 1 2 3 4; do
  T0=$(date +%s%3N)
  R=$(book 32 $SHOW A1 kill-service-$i)
  T1=$(date +%s%3N)
  info "попытка $i: HTTP $(code_of "$R") за $((T1 - T0)) мс -> $(body_of "$R" | jget "['message']")"
  LAST=$(code_of "$R")
done
check "бронирование при недоступном seat-service" "503" "$LAST"
CB=$(curl -s "$TICKET/admin/circuit-breaker")
info "circuit breaker: $CB"
check "состояние circuit breaker" "OPEN" "$(echo "$CB" | jget "['state']")"
check "общий статус /health ticket-service" "DEGRADED" "$(curl -s "$TICKET/health" | jget "['status']")"
check "каталог продолжает работать (GET /movies)" "200" "$(curl -s -o /dev/null -w '%{http_code}' "$TICKET/movies")"
step "Логи ticket-service (retry и circuit breaker):"
docker compose logs --since 60s ticket-service 2>/dev/null | grep -E "Retry #|Circuit breaker" | tail -6 | cut -c1-190 | sed 's/^/    /'

step "Запускаем seat-service и ждём окончания OPEN-периода (10 с)"
docker compose start seat-service > /dev/null 2>&1
wait_healthy "$SEAT" 120
sleep 11
S=$(free_seat $SHOW)
R=$(book 32 $SHOW "$S" recovered-1)
check "первая бронь после восстановления (HALF_OPEN пропускает пробный вызов)" "201" "$(code_of "$R")"
S=$(free_seat $SHOW)
R=$(book 33 $SHOW "$S" recovered-2)
check "вторая бронь" "201" "$(code_of "$R")"
check "circuit breaker закрылся" "CLOSED" "$(curl -s "$TICKET/admin/circuit-breaker" | jget "['state']")"
summary
