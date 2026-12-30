#!/usr/bin/env bash
# Runs `docker compose` on the production stack with the configuration files of the machine:
#
#   deploy/stack.sh up -d
#   deploy/stack.sh ps
#   deploy/stack.sh run --rm tools seed status
#
# Compose reads the files of PLANTALUDUM_ENV_DIR (default /etc/plantaludum) to fill the
# variables of compose.yaml, and stops with the name of a required value that is missing.
# PLANTALUDUM_COMPOSE_FILES adds Compose files to compose.yaml, separated by colons.
set -euo pipefail

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
export PLANTALUDUM_ENV_DIR="${PLANTALUDUM_ENV_DIR:-/etc/plantaludum}"

arguments=(--project-directory "$here" --file "$here/compose.yaml")
if [[ -n "${PLANTALUDUM_COMPOSE_FILES:-}" ]]; then
  IFS=: read -r -a extra_files <<<"$PLANTALUDUM_COMPOSE_FILES"
  for file in "${extra_files[@]}"; do
    arguments+=(--file "$file")
  done
fi

for name in stack postgres api keycloak web grafana mail backup; do
  file="$PLANTALUDUM_ENV_DIR/$name.env"
  if [[ ! -r "$file" ]]; then
    echo "Missing or unreadable configuration file: $file (see deploy/env/$name.env.example)" >&2
    exit 1
  fi
  arguments+=(--env-file "$file")
done

exec docker compose "${arguments[@]}" "$@"
