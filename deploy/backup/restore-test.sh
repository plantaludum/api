#!/usr/bin/env bash
# Proves that the latest backup can be restored, without touching the databases in use: it
# restores the backup into a temporary PostgreSQL container, checks it, then removes the
# container and its data. Runs on the machine of the stack:
#
#   deploy/backup/restore-test.sh
#
# The temporary server needs as much free disk as the databases. STACK selects another wrapper
# than deploy/stack.sh, for example deploy/local/stack.sh.
set -euo pipefail

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
stack="${STACK:-$here/../stack.sh}"

# Tables that hold rows in every deployment that was started once.
PLANTALUDUM_TABLES="${RESTORE_TEST_PLANTALUDUM_TABLES:-databasechangelog taxon}"
KEYCLOAK_TABLES="${RESTORE_TEST_KEYCLOAK_TABLES:-realm client user_entity}"

postgres_container="$("$stack" ps --quiet postgres)"
if [[ -z "$postgres_container" ]]; then
  echo "The postgres service of the stack does not run: its network and its image are needed." >&2
  exit 1
fi
network="$(docker inspect --format '{{range $name, $_ := .NetworkSettings.Networks}}{{$name}}{{end}}' "$postgres_container")"
image="$(docker inspect --format '{{.Config.Image}}' "$postgres_container")"

server="plantaludum-restore-test-$$"
password="$(head -c 24 /dev/urandom | od -An -tx1 | tr -d ' \n')"

cleanup() {
  docker rm --force --volumes "$server" >/dev/null 2>&1 || true
}
trap cleanup EXIT

echo "Starting the temporary server $server"
# The init script of the stack creates the roles the dumps refer to.
docker run --detach --name "$server" --network "$network" \
  --env POSTGRES_PASSWORD="$password" \
  --env API_DB_PASSWORD="$password" \
  --env KEYCLOAK_DB_PASSWORD="$password" \
  --env MONITORING_DB_PASSWORD="$password" \
  --volume "$here/../postgres/init:/docker-entrypoint-initdb.d:ro" \
  "$image" >/dev/null

for _ in $(seq 1 60); do
  if docker exec "$server" pg_isready --host=127.0.0.1 --username=postgres >/dev/null 2>&1; then
    ready=yes
    break
  fi
  sleep 1
done
if [[ "${ready:-}" != yes ]]; then
  echo "The temporary server did not start" >&2
  exit 1
fi

"$stack" run --rm --no-deps --env PGHOST="$server" --env PGPASSWORD="$password" backup restore.sh --yes latest

failed=0
check() {
  local database="$1" table="$2" rows
  if ! rows="$(docker exec "$server" psql --username=postgres --dbname="$database" --tuples-only --no-align \
    --command "select count(*) from \"$table\"" 2>/dev/null)"; then
    echo "FAILED  $database.$table is missing"
    failed=1
  elif [[ "$rows" -eq 0 ]]; then
    echo "FAILED  $database.$table is empty"
    failed=1
  else
    echo "ok      $database.$table: $rows rows"
  fi
}
for table in $PLANTALUDUM_TABLES; do check plantaludum "$table"; done
for table in $KEYCLOAK_TABLES; do check keycloak "$table"; done

if [[ "$failed" -ne 0 ]]; then
  echo "Restore test FAILED" >&2
  exit 1
fi
echo "Restore test passed. The temporary server is removed."
