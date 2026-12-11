#!/usr/bin/env bash
# Отказ: Redis недоступен.
source "$(dirname "$0")/lib.sh"
SHOW=2607

title "Отказ Redis"
info "ОЖИДАНИЕ: карта мест и список фильмов отдаются из БД (X-Cache: BYPASS), бронирование работает,"
info "          /health = DEGRADED (cache: DEGRADED); после запуска Redis кэш снова используется (MISS -> HIT)."

cache_header() { curl -s -o /dev/null -D - "$1" | grep -i "x-cache" | tr -d '\r' | awk '{print $2}'; }

docker compose stop redis > /dev/null 2>&1
step "Redis остановлен"
check "GET /shows/$SHOW/seats" "200" "$(curl -s -o /dev/null -w '%{http_code}' "$SEAT/shows/$SHOW/seats")"
check "кэш пропущен" "BYPASS" "$(cache_header "$SEAT/shows/$SHOW/seats")"
check "GET /movies" "200" "$(curl -s -o /dev/null -w '%{http_code}' "$TICKET/movies")"
S=$(free_seat $SHOW)
check "бронирование без Redis" "201" "$(code_of "$(book 36 $SHOW "$S" redis-down)")"
check "/health seat-service cache" "DEGRADED" "$(curl -s "$SEAT/health" | jget "['components']['cache']['status']")"

step "Запускаем Redis"
docker compose start redis > /dev/null 2>&1
sleep 12   # сервис 10 с не обращается к Redis после ошибки
check "первый запрос - промах" "MISS" "$(cache_header "$SEAT/shows/$SHOW/seats")"
check "второй запрос - из кэша" "HIT" "$(cache_header "$SEAT/shows/$SHOW/seats")"
check "/health seat-service cache" "UP" "$(curl -s "$SEAT/health" | jget "['components']['cache']['status']")"
summary
