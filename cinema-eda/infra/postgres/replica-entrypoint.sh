#!/bin/bash
# Запуск streaming read replica.
# При первом старте (пустой каталог данных) копирует primary через pg_basebackup
# (-R создаёт standby.signal и primary_conninfo => сервер стартует как hot standby,
#  -S использует слот репликации, созданный на primary).
set -e
PGDATA=/var/lib/postgresql/data

if [ ! -s "$PGDATA/PG_VERSION" ]; then
  echo "replica: ждём primary ${PRIMARY_HOST}..."
  until pg_isready -h "$PRIMARY_HOST" -p 5432 -q; do sleep 1; done
  rm -rf "${PGDATA:?}"/*
  until PGPASSWORD="$REPLICATION_PASSWORD" pg_basebackup -h "$PRIMARY_HOST" -U replicator \
        -D "$PGDATA" -R -X stream -S "$REPLICATION_SLOT"; do
    echo "replica: pg_basebackup не удался (primary ещё инициализируется?), повтор через 2 с"
    sleep 2
  done
  chmod 0700 "$PGDATA"
  echo "replica: базовая копия получена, запускаем hot standby"
fi

exec postgres -c hot_standby=on -c hot_standby_feedback=on
