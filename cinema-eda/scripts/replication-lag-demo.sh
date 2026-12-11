#!/usr/bin/env bash
# Лаг репликации и read-your-writes. Лаг создаём искусственно: ставим воспроизведение WAL на реплике на паузу.
source "$(dirname "$0")/lib.sh"
SHOW=2611
USER_ID=4242
on_replica() { docker exec ticket-db-replica psql -U postgres -d ticketdb -tAc "$1"; }
has_booking() { curl -s "$TICKET/users/$USER_ID/bookings?consistency=$1" | "$PY" -c "import sys,json; print('$2' in [b['id'] for b in json.load(sys.stdin)])"; }

title "Лаг репликации: реплика ticket-db отстаёт от primary"
info "ОЖИДАНИЕ: пока реплика отстаёт, чтение с реплики (eventual) НЕ видит новую бронь,"
info "          а read-your-writes (primary для автора записи) видит сразу; после догонки реплика видит тоже."
on_replica "SELECT pg_wal_replay_pause()" > /dev/null
info "Воспроизведение WAL на реплике приостановлено (pg_wal_replay_pause)"

S=$(free_seat $SHOW)
R=$(book $USER_ID $SHOW "$S" lag-demo)
B=$(body_of "$R" | jget "['bookingId']")
info "Создана бронь $B пользователя $USER_ID"
sleep 2
step "Состояние репликации (GET /admin/replication):"
curl -s "$TICKET/admin/replication" | "$PY" -c "
import sys,json; d=json.load(sys.stdin)
for r in d['primary.pg_stat_replication']: print('    primary: state=%s sent=%s replay=%s lag_bytes=%s' % (r['state'], r['sent_lsn'], r['replay_lsn'], r['replay_lag_bytes']))
print('    replica:', d['replica'])"
LAG=$(psql_ticket "SELECT pg_wal_lsn_diff(sent_lsn, replay_lsn) FROM pg_stat_replication LIMIT 1")
check_true "реплика отстаёт" "lag > 0 байт (фактически $LAG)" test "${LAG%.*}" -gt 0
check "чтение с реплики (consistency=eventual) видит новую бронь" "False" "$(has_booking eventual "$B")"
check "read-your-writes (consistency=auto -> primary) видит новую бронь" "True" "$(has_booking auto "$B")"
curl -s -o /dev/null -D - "$TICKET/users/$USER_ID/bookings" | grep -iE "x-read-from|x-consistency" | sed 's/^/    /'

step "Возобновляем репликацию (pg_wal_replay_resume)"
on_replica "SELECT pg_wal_replay_resume()" > /dev/null
check "реплика догнала primary" "True" "$(wait_for "has_booking eventual $B" True 20)"
check "lag после догонки, байт" "0" "$(wait_for "psql_ticket \"SELECT pg_wal_lsn_diff(sent_lsn, replay_lsn)::int FROM pg_stat_replication LIMIT 1\"" 0 20)"
summary
