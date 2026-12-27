#!/usr/bin/env bash
# deploy/stack.sh for the local variant: the configuration of deploy/local/env and the override
# of this folder. Run deploy/local/init-env.sh once before the first start.
set -euo pipefail

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
export PLANTALUDUM_ENV_DIR="$here/env"
export PLANTALUDUM_COMPOSE_FILES="$here/compose.override.yaml"

if [[ ! -d "$PLANTALUDUM_ENV_DIR" ]]; then
  echo "No local configuration yet: run deploy/local/init-env.sh first." >&2
  exit 1
fi

exec "$here/../stack.sh" "$@"
