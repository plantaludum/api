#!/bin/sh
# Runs once, when PostgreSQL starts on an empty data volume. It creates one role and one database
# for the API, one of each for Keycloak, and a monitoring role that reads statistics only.
# The passwords come from the environment of the container (postgres.env).
set -eu

: "${API_DB_PASSWORD:?API_DB_PASSWORD is not set}"
: "${KEYCLOAK_DB_PASSWORD:?KEYCLOAK_DB_PASSWORD is not set}"
: "${MONITORING_DB_PASSWORD:?MONITORING_DB_PASSWORD is not set}"

psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname postgres \
  -v api_password="$API_DB_PASSWORD" \
  -v keycloak_password="$KEYCLOAK_DB_PASSWORD" \
  -v monitoring_password="$MONITORING_DB_PASSWORD" <<'SQL'
CREATE ROLE plantaludum LOGIN PASSWORD :'api_password';
CREATE ROLE keycloak LOGIN PASSWORD :'keycloak_password';
CREATE ROLE monitoring LOGIN PASSWORD :'monitoring_password';
GRANT pg_monitor TO monitoring;

-- Each role owns its database, so the API role can create the unaccent extension its
-- migrations need.
CREATE DATABASE plantaludum OWNER plantaludum;
CREATE DATABASE keycloak OWNER keycloak;

-- PostgreSQL lets every role connect to every database by default. Without that default, a role
-- reaches its own database only: an owner keeps the right to connect to what it owns.
REVOKE CONNECT ON DATABASE plantaludum FROM PUBLIC;
REVOKE CONNECT ON DATABASE keycloak FROM PUBLIC;
REVOKE CONNECT ON DATABASE postgres FROM PUBLIC;
REVOKE CONNECT ON DATABASE template1 FROM PUBLIC;

-- The exporter connects to the maintenance database and reads the statistics of the server.
GRANT CONNECT ON DATABASE postgres TO monitoring;
SQL
