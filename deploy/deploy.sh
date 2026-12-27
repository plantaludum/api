#!/usr/bin/env bash
# Puts one commit into service on the stack of this machine, with the images already published
# for it. Described in docs/deployment/deploy-and-rollback.md.
#
#   deploy/deploy.sh deploy <commit>
#   deploy/deploy.sh rollback <commit> <count> <before-api|after-api>
#
# <commit> is a full commit hash. `rollback` also rolls back the last <count> schema change
# sets (0 for none), before or after the API of <commit> is put into service.
#
# It ends with 0 only when the API and Keycloak are healthy and the API announces <commit>.
# It builds nothing and never goes back by itself: a failure names its step and leaves the
# stack as that step left it.
#
# Environment:
#   PLANTALUDUM_ENV_DIR, PLANTALUDUM_COMPOSE_FILES   as deploy/stack.sh
#   PLANTALUDUM_DEPLOY_LOG       deployments log (default /var/log/plantaludum-deployments.log)
#   PLANTALUDUM_DEPLOY_TIMEOUT   seconds to wait for the services (default 300)
set -euo pipefail

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
stack="$here/stack.sh"
stack_env="${PLANTALUDUM_ENV_DIR:-/etc/plantaludum}/stack.env"
log="${PLANTALUDUM_DEPLOY_LOG:-/var/log/plantaludum-deployments.log}"
timeout="${PLANTALUDUM_DEPLOY_TIMEOUT:-300}"

usage() {
  echo "Usage: $0 deploy <commit>" >&2
  echo "       $0 rollback <commit> <count> <before-api|after-api>" >&2
  exit 2
}

action="${1:-}"
commit="${2:-}"
count=0
order=after-api
case "$action" in
  deploy)
    [[ $# -eq 2 ]] || usage
    ;;
  rollback)
    [[ $# -eq 4 ]] || usage
    count="$3"
    order="$4"
    [[ "$count" =~ ^[0-9]{1,2}$ ]] || usage
    [[ "$order" == before-api || "$order" == after-api ]] || usage
    # A count such as 08 would be read as an octal number.
    count=$((10#$count))
    ;;
  *) usage ;;
esac
[[ "$commit" =~ ^[0-9a-f]{40}$ ]] || usage

step="read the configuration"
result=failed

# One line per run, so that the version in service and the previous one are known without GitHub.
record() {
  local status=$?
  local detail=""
  [[ "$action" == rollback ]] && detail=" schema=$count,$order"
  if [[ "$result" != success ]]; then
    result="failed:${step// /-}"
    echo
    echo "FAILED at step: $step" >&2
  fi
  printf '%s %s %s %s%s\n' "$(date -u +%Y-%m-%dT%H:%M:%SZ)" "$action" "$commit" "$result" "$detail" \
    >>"$log" || echo "The deployments log $log could not be written." >&2
  exit "$status"
}
trap record EXIT

# begin <step> [<detail>]: the step is the name the deployments log gives to a failure, so it
# holds nothing that changes from one run to another.
begin() {
  step="$1"
  echo
  echo "== $step${2:+ $2}"
}

# image_of <key>: the value of an image key of stack.env.
image_of() { sed -n "s|^$1=||p" "$stack_env" | tail -n 1; }

previous_stack_env="$(cat "$stack_env")"
previous_api_image="$(image_of API_IMAGE)"
previous_keycloak_image="$(image_of KEYCLOAK_IMAGE)"
if [[ "$previous_api_image" != *:* || "$previous_keycloak_image" != *:* ]]; then
  echo "API_IMAGE and KEYCLOAK_IMAGE of $stack_env must each name an image and its tag." >&2
  exit 1
fi
# The tag is the commit: the same repository with another tag is the image of another commit.
api_image="${previous_api_image%:*}:$commit"
keycloak_image="${previous_keycloak_image%:*}:$commit"

restore_stack_env() {
  printf '%s\n' "$previous_stack_env" >"$stack_env"
  echo "$stack_env names the previous images again."
}

# Until the images are there and the schema is migrated, stack.env must keep naming what runs:
# a later `stack.sh up -d` would otherwise start a version that was never deployed.
set_and_pull_images() {
  begin "pull the images" "of $commit"
  local updated
  updated="$(sed -e "s|^API_IMAGE=.*|API_IMAGE=$api_image|" \
    -e "s|^KEYCLOAK_IMAGE=.*|KEYCLOAK_IMAGE=$keycloak_image|" "$stack_env")"
  printf '%s\n' "$updated" >"$stack_env"
  if ! "$stack" pull api keycloak; then
    restore_stack_env
    echo "The images of $commit could not be pulled. Nothing was restarted." >&2
    return 1
  fi
}

migrate_schema() {
  begin "apply the pending schema migrations"
  if ! "$stack" run --rm migrate; then
    restore_stack_env
    echo "The migration failed. The API was not restarted." >&2
    return 1
  fi
}

# health_of <service>: the health status of its container, empty when it has none.
health_of() {
  local container
  container="$("$stack" ps --quiet "$1" 2>/dev/null | head -n 1)"
  [[ -n "$container" ]] || return 0
  docker inspect --format '{{if .State.Health}}{{.State.Health.Status}}{{end}}' "$container" 2>/dev/null || true
}

# Read inside the container, so that the answer does not depend on DNS or on the proxy.
announced_commit() {
  "$stack" exec -T api curl --fail --silent --max-time 5 http://127.0.0.1:8080/actuator/info 2>/dev/null |
    sed -n 's/.*"commit" *: *"\([^"]*\)".*/\1/p'
}

start_and_wait() {
  begin "start the services"
  "$stack" up -d

  begin "wait for the API" "to be healthy and to announce $commit"
  local deadline=$((SECONDS + timeout)) api keycloak announced
  while true; do
    api="$(health_of api)"
    keycloak="$(health_of keycloak)"
    announced="$(announced_commit || true)"
    echo "api: ${api:-not running}, keycloak: ${keycloak:-not running}, announced commit: ${announced:-none}"
    if [[ "$api" == healthy && "$keycloak" == healthy && "$announced" == "$commit" ]]; then
      return 0
    fi
    ((SECONDS < deadline)) || break
    sleep 5
  done

  echo
  echo "The services did not reach that state within $timeout seconds." >&2
  echo "-- State of the services"
  "$stack" ps --all || true
  echo "-- Last log lines of the API"
  "$stack" logs --no-color --tail 100 api || true
  return 1
}

# Only the changelog of the image that was running holds the change sets to roll back, so the
# rollback runs with that image whatever stack.env names by now. A variable of the shell wins
# over the files Compose reads.
roll_schema_back() {
  [[ "$count" -gt 0 ]] || return 0
  begin "roll back the schema" "by $count change set(s), with $previous_api_image"
  API_IMAGE="$previous_api_image" "$stack" run --rm migrate migrate rollback --count "$count"
}

echo "$action $commit"
echo "In service before: $previous_api_image"

set_and_pull_images
if [[ "$action" == rollback && "$order" == before-api ]]; then
  if ! roll_schema_back; then
    restore_stack_env
    echo "The schema rollback failed. The API was not restarted." >&2
    exit 1
  fi
fi
migrate_schema
start_and_wait
if [[ "$action" == rollback && "$order" == after-api ]]; then
  roll_schema_back
fi

result=success
echo
echo "Done: $commit is in service."
