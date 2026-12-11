#!/usr/bin/env bash
# Отказ: остановлена read-реплика ticket-db.
source "$(dirname "$0")/lib.sh"
TODAY=$(date -u +%Y-%m-%d)

title "Отказ реплики БД: ticket-db-replica остановлена"
info "ОЖИДАНИЕ: read-only запросы автоматически уходят на primary (X-Read-From: primary), ошибок нет;"
info "          /health ticket-service = DEGRADED (replica: DEGRADED); после запуска чтения возвращаются на реплику."

from_header() { curl -s -o /dev/null -D - "$TICKET/shows?date=$TODAY" | grep -i "x-read-from" | tr -d '\r' | awk '{print $2}'; }
check "до отказа: сеансы читаются с" "replica" "$(from_header)"

docker compose stop ticket-db-replica > /dev/null 2>&1
step "Реплика остановлена, ждём проверку доступности (каждые 3 с)"
sleep 6
check "GET /shows работает" "200" "$(curl -s -o /dev/null -w '%{http_code}' "$TICKET/shows?date=$TODAY")"
check "чтение переключено на" "primary" "$(from_header)"
check "отчёт работает (тоже read-only)" "200" "$(curl -s -o /dev/null -w '%{http_code}' "$TICKET/reports/top-movies")"
check "/health replica" "DEGRADED" "$(curl -s "$TICKET/health" | jget "['components']['replica']['status']")"
docker compose logs --since 20s ticket-service 2>/dev/null | grep -i "Реплика" | cut -c1-160 | sed 's/^/    /'

step "Запускаем реплику (догоняет primary по слоту репликации)"
docker compose start ticket-db-replica > /dev/null 2>&1
sleep 8
check "после восстановления чтение с" "replica" "$(wait_for from_header replica 30)"
check "/health replica" "UP" "$(curl -s "$TICKET/health" | jget "['components']['replica']['status']")"
summary
