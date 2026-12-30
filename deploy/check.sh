#!/usr/bin/env bash
# Validates the files of the production stack without starting it: the scripts, the entry
# scripts of the deployment keys, the Compose file, the configuration of the proxy and of the
# observability services. The continuous
# integration runs it on each push (docs/deployment/continuous-integration.md).
#
#   deploy/check.sh
#
# It needs Docker only: each tool runs from the image the stack uses, or from a pinned one.
# It exits with 0 when every check passed, 1 otherwise.
set -uo pipefail

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
root="$(cd "$here/.." && pwd)"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
failed=0

# step <description> <command...>
step() {
  local description="$1"
  shift
  if "$@" >"$work/output" 2>&1; then
    echo "ok      $description"
  else
    echo "FAILED  $description"
    sed 's/^/        /' "$work/output"
    failed=1
  fi
}

# The image a service of the Compose file runs, so that a tool has the version of the stack.
image_of() { sed -n "s|^    image: \($1[^ ]*\)$|\1|p" "$here/compose.yaml" | head -n1; }
caddy_image="$(image_of caddy:)"
prometheus_image="$(image_of prom/prometheus:)"
loki_image="$(image_of grafana/loki:)"
collector_image="$(image_of otel/opentelemetry-collector:)"

scripts=(
  deploy/stack.sh deploy/check.sh deploy/api/entrypoint.sh
  deploy/deploy.sh deploy/remote/entry.sh deploy/remote/entry-web.sh deploy/remote/entry-test.sh
  deploy/postgres/init/01-roles-and-databases.sh
  deploy/backup/backup.sh deploy/backup/restore.sh deploy/backup/restore-test.sh
  deploy/local/stack.sh deploy/local/init-env.sh deploy/local/smoke-test.sh
)
step "shellcheck on the scripts" \
  docker run --rm --volume "$root:/mnt:ro" koalaman/shellcheck:v0.11.0 "${scripts[@]}"

step "the deployment entry scripts accept and refuse what they must" "$here/remote/entry-test.sh"

# The example files with a value in each empty key: what an operator has after filling them.
mkdir "$work/env"
for example in "$here"/env/*.env.example; do
  sed -e 's/^\([A-Z_]*\)=$/\1=example/' -e 's/<commit>/0000000/' "$example" \
    >"$work/env/$(basename "${example%.example}")"
done
step "the Compose file is valid with the example files filled in" \
  env PLANTALUDUM_ENV_DIR="$work/env" "$here/stack.sh" config --quiet
step "the Compose file of the local variant is valid" \
  env PLANTALUDUM_ENV_DIR="$work/env" PLANTALUDUM_COMPOSE_FILES="$here/local/compose.override.yaml" \
  "$here/stack.sh" config --quiet

# The untouched examples must be refused: a forgotten secret stops the start.
refuses_empty_examples() {
  mkdir -p "$work/empty"
  for example in "$here"/env/*.env.example; do
    cp "$example" "$work/empty/$(basename "${example%.example}")"
  done
  ! env PLANTALUDUM_ENV_DIR="$work/empty" "$here/stack.sh" config --quiet
}
step "the Compose file refuses the example files left empty" refuses_empty_examples

# The secrets of the web app are the only missing values here, so the refusal is theirs.
refuses_empty_web_secrets() {
  mkdir -p "$work/no-web"
  cp "$work"/env/*.env "$work/no-web/"
  cp "$here/env/web.env.example" "$work/no-web/web.env"
  env PLANTALUDUM_ENV_DIR="$work/no-web" "$here/stack.sh" config --quiet 2>"$work/refusal"
  local status=$?
  cat "$work/refusal"
  [[ "$status" -ne 0 ]] && grep -q 'in web.env' "$work/refusal"
}
step "the Compose file refuses the secrets of the web app left empty" refuses_empty_web_secrets

caddy() {
  docker run --rm --volume "$here/proxy/Caddyfile:/etc/caddy/Caddyfile:ro" \
    --env API_HOSTNAME=api.example.org --env AUTH_HOSTNAME=auth.example.org \
    --env GRAFANA_HOSTNAME=grafana.example.org --env WEB_HOSTNAME=example.org \
    --env WEB_REDIRECT_HOSTNAME=www.example.org --env ACME_EMAIL=operator@example.org \
    --env CADDY_GLOBAL_OPTIONS="${1:-}" "$caddy_image" \
    caddy validate --config /etc/caddy/Caddyfile
}
step "the Caddyfile is valid" caddy
step "the Caddyfile is valid with the option of the local variant" caddy local_certs

step "the Prometheus configuration is valid" \
  docker run --rm --entrypoint promtool \
  --volume "$here/observability/prometheus.yaml:/etc/prometheus/prometheus.yaml:ro" \
  "$prometheus_image" check config /etc/prometheus/prometheus.yaml
step "the Loki configuration is valid" \
  docker run --rm --volume "$here/observability/loki.yaml:/etc/loki/loki.yaml:ro" \
  "$loki_image" -config.file=/etc/loki/loki.yaml -verify-config
step "the collector configuration is valid" \
  docker run --rm --volume "$here/observability/otel-collector.yaml:/etc/otelcol/config.yaml:ro" \
  "$collector_image" validate --config=/etc/otelcol/config.yaml

echo
if [[ "$failed" -ne 0 ]]; then
  echo "Checks FAILED"
  exit 1
fi
echo "Checks passed"
