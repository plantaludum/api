#!/bin/sh
# Backs up both databases, whole, to the restic repository of backup.env, then removes the
# snapshots the retention no longer keeps. Runs inside the backup image:
#
#   deploy/stack.sh run --rm backup
#
# Any failure ends the script with a status other than zero and leaves the success time
# unchanged, which is what the stale backup alert reads.
set -eu

: "${RESTIC_REPOSITORY:?RESTIC_REPOSITORY is not set (backup.env)}"
: "${RESTIC_PASSWORD:?RESTIC_PASSWORD is not set (backup.env)}"

DATABASES="${BACKUP_DATABASES:-plantaludum keycloak}"
SNAPSHOT_HOST="${BACKUP_HOST:-plantaludum}"
DUMPS=/work/dumps
METRICS=/textfile/plantaludum_backup.prom

started=$(date +%s)
rm -rf "$DUMPS"
mkdir -p "$DUMPS"
trap 'rm -rf "$DUMPS"' EXIT

# Checked before the dumps, so that an unreachable repository fails at once. `init` fails too
# when the repository cannot be reached or when the password is not the one of the repository.
if ! restic cat config >/dev/null 2>&1; then
  echo "No readable repository at $RESTIC_REPOSITORY: creating it"
  restic init
fi

for database in $DATABASES; do
  echo "Dumping $database"
  pg_dump --format=custom --file="$DUMPS/$database.dump" "$database"
done
size=$(du -sk "$DUMPS" | cut -f1)

# One snapshot holds the dumps of one run, so a restore always reads databases of the same time.
restic backup --host "$SNAPSHOT_HOST" --tag databases "$DUMPS"

restic forget --host "$SNAPSHOT_HOST" --tag databases \
  --keep-daily 7 --keep-weekly 4 --keep-monthly 6 --prune

finished=$(date +%s)
# Written under another name first: the exporter must never read a half-written file.
cat >"$METRICS.tmp" <<METRICS_FILE
# HELP plantaludum_backup_last_success_timestamp_seconds End of the last successful backup.
# TYPE plantaludum_backup_last_success_timestamp_seconds gauge
plantaludum_backup_last_success_timestamp_seconds $finished
# HELP plantaludum_backup_last_duration_seconds Duration of the last successful backup.
# TYPE plantaludum_backup_last_duration_seconds gauge
plantaludum_backup_last_duration_seconds $((finished - started))
# HELP plantaludum_backup_last_dump_bytes Size of the dumps of the last successful backup.
# TYPE plantaludum_backup_last_dump_bytes gauge
plantaludum_backup_last_dump_bytes $((size * 1024))
METRICS_FILE
chmod 644 "$METRICS.tmp"
mv "$METRICS.tmp" "$METRICS"

echo "Backup done in $((finished - started)) s, dumps of $size KiB"
