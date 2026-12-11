#!/bin/bash
# Выполняется ОДИН раз при первой инициализации primary (docker-entrypoint-initdb.d).
# Создаёт пользователя для репликации и физический слот репликации,
# чтобы primary хранил WAL, пока реплика его не заберёт.
set -e

psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" <<-EOSQL
  CREATE ROLE replicator WITH REPLICATION LOGIN PASSWORD '${REPLICATION_PASSWORD}';
  SELECT pg_create_physical_replication_slot('${REPLICATION_SLOT}');
EOSQL

# Разрешаем реплике подключаться по протоколу репликации
echo "host replication replicator all scram-sha-256" >> "$PGDATA/pg_hba.conf"
echo "primary-init: пользователь replicator и слот ${REPLICATION_SLOT} созданы"
