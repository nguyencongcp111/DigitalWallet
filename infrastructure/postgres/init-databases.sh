#!/bin/sh
# One PostgreSQL instance, one database + owner per service (each service owns its data).
set -eu

create_db() {
  db="$1"; user="$2"; pw="$3"
  psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname postgres <<-EOSQL
    CREATE USER ${user} WITH PASSWORD '${pw}';
    CREATE DATABASE ${db} OWNER ${user};
    REVOKE ALL ON DATABASE ${db} FROM PUBLIC;
EOSQL
}

create_db auth_db     auth_user     "${AUTH_DB_PASSWORD}"
create_db payment_db  payment_user  "${PAYMENT_DB_PASSWORD}"
create_db wallet_db   wallet_user   "${WALLET_DB_PASSWORD}"
