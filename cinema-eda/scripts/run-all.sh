#!/usr/bin/env bash
# Запуск всех проверок; вывод каждой сохраняется в docs/results/<имя>.txt
cd "$(dirname "$0")/.." || exit 1
mkdir -p docs/results
SCRIPTS="demo-flow concurrency-test schema-evolution-test failure-duplicate-message failure-kill-consumer
         failure-kill-service failure-slow-service failure-replica-down failure-redis-down dlq-demo
         rebalance-demo replication-lag-demo failure-kafka-down explain"
SUMMARY=""
for s in $SCRIPTS; do
  echo ">>> $s"
  bash "scripts/$s.sh" > "docs/results/$s.txt" 2>&1
  RESULT=$(grep -E "^ИТОГ" "docs/results/$s.txt" || echo "ИТОГ: (вывод сохранён)")
  echo "    $RESULT"
  SUMMARY="$SUMMARY\n$(printf '%-28s %s' "$s" "$RESULT")"
done
echo -e "\n===== Сводка =====$SUMMARY" | tee docs/results/SUMMARY.txt
