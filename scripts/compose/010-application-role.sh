#!/bin/sh
# The official image sources non-executable init scripts during initial setup.
JADV_COMPOSE_ROLE_PASSWORD=$(cat /run/jadventure-private/jadventure_application)
export JADV_COMPOSE_ROLE_PASSWORD
psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" <<'SQL'
\getenv password JADV_COMPOSE_ROLE_PASSWORD
CREATE ROLE jadventure LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE PASSWORD :'password';
GRANT CONNECT ON DATABASE jadventure TO jadventure;
GRANT USAGE, CREATE ON SCHEMA public TO jadventure;
SQL
unset JADV_COMPOSE_ROLE_PASSWORD
