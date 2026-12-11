#!/usr/bin/env bash
# Rebalancing consumer group: добавляем второй экземпляр notification-service и убираем его.
source "$(dirname "$0")/lib.sh"
SHOW=2610
members() { kafka_bin kafka-consumer-groups.sh --describe --group notification-service --members 2>/dev/null | grep -c "notification-service"; }
assignment() { kafka_bin kafka-consumer-groups.sh --describe --group notification-service --members --verbose 2>/dev/null | sed 's/^/    /'; }

title "Rebalancing: группа notification-service, 3 топика x 3 партиции = 9 партиций"
info "ОЖИДАНИЕ: 1 экземпляр держит все 9 партиций; при добавлении второго Kafka перераспределяет партиции"
info "          (каждый получает часть); при остановке второго - всё снова у первого. Сообщения не теряются."
check "участников группы до масштабирования" "1" "$(members)"
assignment

step "docker compose --profile scale up -d notification-service-2"
docker compose --profile scale up -d notification-service-2 2>&1 | tail -1 | sed "s/^/    /"
check "участников группы после масштабирования" "2" "$(wait_for members 2 120)"
assignment
step "Логи rebalancing (partitions assigned/revoked):"
docker compose --profile scale logs --since 120s notification-service notification-service-2 2>/dev/null \
  | grep -iE "partitions (assigned|revoked)" | tail -4 | cut -c1-200 | sed 's/^/    /'

step "Нагрузка: 6 броней - события обрабатывают оба экземпляра"
for u in 61 62 63 64 65 66; do S=$(free_seat $SHOW); book $u $SHOW "$S" "rebalance-$u" > /dev/null; done
sleep 8
C1=$(docker compose logs --since 20s notification-service 2>/dev/null | grep -c "Получено событие")
C2=$(docker compose --profile scale logs --since 20s notification-service-2 2>/dev/null | grep -c "Получено событие")
info "событий обработал экземпляр 1: $C1, экземпляр 2: $C2"
check_true "работу делят оба экземпляра" "оба > 0" test "$C1" -gt 0 -a "$C2" -gt 0

step "Останавливаем второй экземпляр"
docker compose --profile scale stop notification-service-2 > /dev/null 2>&1
check "участников группы после остановки" "1" "$(wait_for members 1 60)"
assignment
summary
