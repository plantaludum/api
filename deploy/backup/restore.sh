#!/bin/sh
# Restores both databases from a snapshot of the restic repository. Runs inside the backup image:
#
#   deploy/stack.sh run --rm backup restore.sh --yes [snapshot]
#
# Without a snapshot it restores the latest one. Each database is dropped and created again, so
# the services that use them must be stopped first (docs/deployment/backups.md). The roles must
# exist: the init script of deploy/postgres creates them on an empty server.
set -eu

: "${RESTIC_REPOSITORY:?RESTIC_REPOSITORY is not set (backup.env)}"
: "${RESTIC_PASSWORD:?RESTIC_PASSWORD is not set (backup.env)}"

if [ "${1:-}" != "--yes" ]; then
  echo "This replaces the databases of the server '${PGHOST:-}' with a backup." >&2
  echo "Usage: restore.sh --yes [snapshot]" >&2
  exit 2
fi
SNAPSHOT="${2:-latest}"

DATABASES="${BACKUP_DATABASES:-plantaludum keycloak}"
SNAPSHOT_HOST="${BACKUP_HOST:-plantaludum}"
TARGET=/work/restore

rm -rf "$TARGET"
mkdir -p "$TARGET"
trap 'rm -rf "$TARGET"' EXIT

restic restore "$SNAPSHOT" --host "$SNAPSHOT_HOST" --tag databases --target "$TARGET"

for database in $DATABASES; do
  dump="$TARGET/work/dumps/$database.dump"
  if [ ! -s "$dump" ]; then
    echo "The snapshot $SNAPSHOT holds no dump of $database" >&2
    exit 1
  fi
  echo "Restoring $database"
  # Each database is owned by the role of the same name. The dump does not carry the rights
  # on the database itself, so the right to connect is taken from PUBLIC again.
  psql --dbname=postgres --quiet -v ON_ERROR_STOP=1 \
    -c "DROP DATABASE IF EXISTS \"$database\" WITH (FORCE)" \
    -c "CREATE DATABASE \"$database\" OWNER \"$database\"" \
    -c "REVOKE CONNECT ON DATABASE \"$database\" FROM PUBLIC"
  pg_restore --dbname="$database" --exit-on-error "$dump"
done

echo "Restore of snapshot $SNAPSHOT done"
