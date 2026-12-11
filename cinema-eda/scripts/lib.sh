#!/usr/bin/env bash
# Общие функции демо-скриптов. Подключается: source "$(dirname "$0")/lib.sh"
# Каждый скрипт печатает ОЖИДАЕМОЕ и ФАКТИЧЕСКОЕ поведение и итог PASS/FAIL.

set -u
cd "$(dirname "${BASH_SOURCE[0]}")/.." || exit 1     # папка cinema-eda
export MSYS_NO_PATHCONV=1                             # Git Bash на Windows: не переписывать /opt/... пути
export PYTHONIOENCODING=utf-8 PYTHONUTF8=1
PY=python3; "$PY" -c "" 2>/dev/null || PY=python   # на Windows python3 может быть заглушкой Store

TICKET=http://localhost:8081
SEAT=http://localhost:8082
PAYMENT=http://localhost:8083
NOTIF=http://localhost:8084
PASS=0
FAIL=0

title() { echo; echo "================ $* ================"; }
step()  { echo; echo "--- $*"; }
info()  { echo "    $*"; }

# check "что проверяем" "ожидаемое" "фактическое"
check() {
  if [ "$2" == "$3" ]; then
    echo "  [PASS] $1: ожидалось '$2', фактически '$3'"; PASS=$((PASS + 1))
  else
    echo "  [FAIL] $1: ожидалось '$2', фактически '$3'"; FAIL=$((FAIL + 1))
  fi
}

# check_true "что проверяем" "описание ожидания" команда...
check_true() {
  local name="$1" expected="$2"; shift 2
  if "$@"; then
    echo "  [PASS] $name: $expected"; PASS=$((PASS + 1))
  else
    echo "  [FAIL] $name: $expected"; FAIL=$((FAIL + 1))
  fi
}

summary() {
  echo; echo "ИТОГ: PASS=$PASS FAIL=$FAIL"
  [ "$FAIL" -eq 0 ]
}

# echo '{"a":{"b":1}}' | jget "['a']['b']"
jget() { "$PY" -c "import sys,json; d=json.load(sys.stdin); print(eval('d'+sys.argv[1]))" "$1"; }

psql_ticket()  { docker exec ticket-db psql -U postgres -d ticketdb -tAc "$1"; }
psql_seat()    { docker exec seat-db psql -U postgres -d seatdb -tAc "$1"; }
psql_payment() { docker exec payment-db psql -U postgres -d paymentdb -tAc "$1"; }
psql_notif()   { docker exec notification-db psql -U notification_user -d notificationdb -tAc "$1"; }
kafka_bin()    { local tool="$1"; shift; docker exec kafka-1 "/opt/kafka/bin/$tool" --bootstrap-server kafka-1:9092 "$@"; }

# book USER SHOW SEAT [CID] -> печатает "HTTP_CODE BODY"
book() {
  local cid="${4:-demo-$RANDOM}"
  curl -s -w ' %{http_code}' -X POST "$TICKET/bookings" \
    -H 'Content-Type: application/json' -H "X-Correlation-Id: $cid" \
    -d "{\"userId\":$1,\"showId\":$2,\"seat\":\"$3\"}"
}
code_of() { echo "${1##* }"; }
body_of() { echo "${1% *}"; }

booking_status() { curl -s "$TICKET/bookings/$1" | jget "['status']" 2>/dev/null; }

# Первое свободное место сеанса (по primary, чтобы не зависеть от кэша/реплики)
free_seat() {
  psql_seat "SELECT seat_label FROM show_seats WHERE show_id = $1 AND status = 'AVAILABLE' ORDER BY seat_id LIMIT 1"
}

# wait_for "команда" "ожидаемый вывод" [секунд]
wait_for() {
  local cmd="$1" expected="$2" timeout="${3:-30}" out=""
  for ((i = 0; i < timeout; i++)); do
    out=$(eval "$cmd" 2>/dev/null)
    [ "$out" == "$expected" ] && { echo "$out"; return 0; }
    sleep 1
  done
  echo "$out"; return 1
}

wait_healthy() {
  local url="$1" timeout="${2:-120}"
  for ((i = 0; i < timeout; i++)); do
    curl -sf "$url/health" > /dev/null && return 0
    sleep 1
  done
  return 1
}
