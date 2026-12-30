#!/usr/bin/env bash
# Checks a running stack from the outside, through its public names. Run it on the machine of
# the stack.
#
#   deploy/local/smoke-test.sh
#       The local variant: starts it, then checks it under the *.localhost names.
#
#   deploy/local/smoke-test.sh api.plantaludum.org auth.plantaludum.org grafana.plantaludum.org \
#     plantaludum.org www.plantaludum.org
#       A real deployment: checks the stack of deploy/stack.sh under these names, without
#       starting anything.
#
# For the token check it creates one account and one client in Keycloak, named
# smoke-test-<number>, and removes both at the end. The API keeps the profile of that account
# until the next full reconciliation of the profile sync (docs/keycloak-profile-sync.md).
#
# Environment:
#   STACK                  wrapper to use instead of the default one
#   SMOKE_ADMIN_USER       administrator of Keycloak, when the first one was replaced
#   SMOKE_ADMIN_PASSWORD   (default: the first administrator, read in the container)
#
# It exits with 0 when every check passed, 1 otherwise.
set -uo pipefail

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

if [[ $# -eq 0 ]]; then
  stack="${STACK:-$here/stack.sh}"
  api_name=api.localhost
  auth_name=auth.localhost
  grafana_name=grafana.localhost
  web_name=web.localhost
  web_redirect_name=www.web.localhost
  local_variant=yes
elif [[ $# -eq 5 ]]; then
  stack="${STACK:-$here/../stack.sh}"
  api_name="$1"
  auth_name="$2"
  grafana_name="$3"
  web_name="$4"
  web_redirect_name="$5"
  local_variant=no
else
  echo "Usage: $0 [<api name> <authentication name> <Grafana name> <web app name> <redirected web app name>]" >&2
  exit 2
fi

work="$(mktemp -d)"
account="smoke-test-$$-$(date +%s)"
client="$account-client"
password="$(head -c 24 /dev/urandom | od -An -tx1 | tr -d ' \n')"
failed=0
created=no

pass() { echo "ok      $1"; }
fail() {
  echo "FAILED  $1"
  failed=1
}
# check <description> <expected> <actual>
check() {
  if [[ "$2" == "$3" ]]; then pass "$1"; else fail "$1 (expected $2, got $3)"; fi
}

# Runs kcadm.sh in the Keycloak container, signed in as an administrator.
keycloak_admin() {
  # The variables of the single-quoted script belong to the shell of the container.
  # shellcheck disable=SC2016
  "$stack" exec -T \
    --env SMOKE_ADMIN_USER="${SMOKE_ADMIN_USER:-}" --env SMOKE_ADMIN_PASSWORD="${SMOKE_ADMIN_PASSWORD:-}" \
    keycloak bash -c '
      K=/opt/keycloak/bin/kcadm.sh
      $K config credentials --server http://localhost:8080 --realm master \
        --user "${SMOKE_ADMIN_USER:-$KC_BOOTSTRAP_ADMIN_USERNAME}" \
        --password "${SMOKE_ADMIN_PASSWORD:-$KC_BOOTSTRAP_ADMIN_PASSWORD}" >/dev/null 2>&1 || exit 9
      '"$1"
}

cleanup() {
  if [[ "$created" == yes ]]; then
    keycloak_admin "
      id=\$(\$K get users -r plantaludum -q username=$account -q exact=true --fields id --format csv --noquotes)
      [ -n \"\$id\" ] && \$K delete users/\$id -r plantaludum
      id=\$(\$K get clients -r plantaludum -q clientId=$client --fields id --format csv --noquotes)
      [ -n \"\$id\" ] && \$K delete clients/\$id -r plantaludum
    " >/dev/null 2>&1 || echo "The account $account or its client could not be removed: remove them in the console." >&2
  fi
  rm -rf "$work"
}
trap cleanup EXIT

curl_options=(--silent --max-time 20)

if [[ "$local_variant" == yes ]]; then
  echo "Starting the local variant"
  if ! "$stack" up -d >"$work/up.log" 2>&1; then
    tail -n 20 "$work/up.log" >&2
    echo "The local variant did not start." >&2
    exit 1
  fi
fi

echo "Waiting for the API at https://$api_name"
if [[ "$local_variant" == yes ]]; then
  # The certificates of the local variant are signed by the authority of its proxy.
  for _ in $(seq 1 60); do
    "$stack" exec -T proxy cat /data/caddy/pki/authorities/local/root.crt >"$work/root.crt" 2>/dev/null
    [[ -s "$work/root.crt" ]] && break
    sleep 2
  done
  curl_options+=(--cacert "$work/root.crt")
fi

# status <address> [curl option...]: the HTTP status of a GET request, 000 without an answer.
status() {
  local address="$1"
  shift
  curl "${curl_options[@]}" --output /dev/null --write-out '%{http_code}' "$@" "$address" || true
}

# redirection <address> [curl option...]: where the answer redirects to, empty without a redirect.
redirection() {
  local address="$1"
  shift
  curl "${curl_options[@]}" --output /dev/null --write-out '%{redirect_url}' "$@" "$address" || true
}

for _ in $(seq 1 90); do
  [[ "$(status "https://$api_name/api/v1/status")" == 204 ]] && break
  sleep 4
done
for _ in $(seq 1 30); do
  [[ "$(status "https://$web_name/version")" == 200 ]] && break
  sleep 2
done

echo
echo "== Public routes"
check "the status route answers over HTTPS with a valid certificate" 204 "$(status "https://$api_name/api/v1/status")"
check "HTTP is redirected" 308 "$(status "http://$api_name/api/v1/status")"
check "the redirection goes to HTTPS" "https://$api_name/api/v1/status" "$(redirection "http://$api_name/api/v1/status")"
check "the information route answers" 200 "$(status "https://$api_name/actuator/info")"
check "the realm is published" 200 "$(status "https://$auth_name/realms/plantaludum/.well-known/openid-configuration")"
check "Grafana answers" 200 "$(status "https://$grafana_name/api/health")"

echo
echo "== Web app"
# language_of <address>: the language the page declares, empty when it declares none. The page
# is joined into one line first: the app writes each attribute of <html> on a line of its own.
language_of() {
  curl "${curl_options[@]}" "$1" | tr '\n' ' ' | sed -n 's/.*<html[^>]* lang="\([^"]*\)".*/\1/p'
}
check "the home page answers in English" 200 "$(status "https://$web_name/en")"
check "the home page in English declares its language" en "$(language_of "https://$web_name/en")"
check "the home page answers in French" 200 "$(status "https://$web_name/fr")"
check "the home page in French declares its language" fr "$(language_of "https://$web_name/fr")"
build="$(curl "${curl_options[@]}" "https://$web_name/version" | sed -n 's/.*"commit" *: *"\([^"]*\)".*/\1/p')"
if [[ -n "$build" ]]; then pass "the web app announces its build ($build)"; else fail "the web app announces its build"; fi
check "HTTP is redirected on the name of the web app" 308 "$(status "http://$web_name/fr")"
check "the redirection goes to HTTPS" "https://$web_name/fr" "$(redirection "http://$web_name/fr")"
check "the redirected name answers with a permanent redirect" 301 "$(status "https://$web_redirect_name/fr?x=1")"
check "the redirected name keeps the path and the query" "https://$web_name/fr?x=1" \
  "$(redirection "https://$web_redirect_name/fr?x=1")"
check "HTTP is redirected on the redirected name" 308 "$(status "http://$web_redirect_name/fr")"
sign_in="$(redirection "https://$web_name/auth/sign-in")"
check "the sign-in leads to the authentication server of the stack" \
  "https://$auth_name/realms/plantaludum/protocol/openid-connect/auth" "${sign_in%%\?*}"

echo
echo "== Routes that must stay private"
check "the health route of the API is refused" 404 "$(status "https://$api_name/actuator/health")"
check "the metrics route of the API is refused" 404 "$(status "https://$api_name/actuator/prometheus")"
check "the OpenAPI document is refused" 404 "$(status "https://$api_name/v3/api-docs")"
check "the Keycloak console is refused" 404 "$(status "https://$auth_name/admin/master/console/")"
check "the Keycloak administration interface is refused" 404 "$(status "https://$auth_name/admin/realms/plantaludum/users")"
check "the Keycloak health and metrics are refused" 404 "$(status "https://$auth_name/metrics")"
check "Grafana refuses an anonymous query" 401 "$(status "https://$grafana_name/api/ds/query" \
  --header 'Content-Type: application/json' \
  --data '{"queries":[{"refId":"A","datasource":{"uid":"prometheus"},"expr":"up","instant":true}],"from":"now-5m","to":"now"}')"
check "Grafana refuses an anonymous reader of its data sources" 401 "$(status "https://$grafana_name/api/datasources")"

echo
echo "== Tokens"
protected="https://$api_name/api/v1/user-profiles/me"
check "a request without a token is refused" 401 "$(status "$protected")"

# A token nobody of this stack issued: the right issuer in its claims, signed with a new key.
base64url() { openssl base64 -A | tr '+/' '-_' | tr -d '='; }
openssl genrsa -out "$work/foreign.key" 2048 >/dev/null 2>&1
header="$(printf '{"alg":"RS256","typ":"JWT","kid":"foreign"}' | base64url)"
claims="$(printf '{"iss":"https://%s/realms/plantaludum","sub":"00000000-0000-0000-0000-000000000000","aud":"account","exp":%s,"iat":%s,"preferred_username":"foreign"}' \
  "$auth_name" "$(($(date +%s) + 300))" "$(date +%s)" | base64url)"
signature="$(printf '%s.%s' "$header" "$claims" | openssl dgst -sha256 -sign "$work/foreign.key" | base64url)"
check "a token signed by another key is refused" 401 \
  "$(status "$protected" --header "Authorization: Bearer $header.$claims.$signature")"

keycloak_admin "
  \$K create clients -r plantaludum -s clientId=$client -s publicClient=true \
    -s directAccessGrantsEnabled=true -s standardFlowEnabled=false >/dev/null 2>&1 &&
  \$K create users -r plantaludum -s username=$account -s email=$account@example.org \
    -s firstName=Smoke -s lastName=Test -s enabled=true -s emailVerified=true >/dev/null 2>&1 &&
  \$K set-password -r plantaludum --username $account --new-password $password >/dev/null 2>&1
"
admin_status=$?
if [[ "$admin_status" -eq 9 ]]; then
  fail "sign in to Keycloak as an administrator (set SMOKE_ADMIN_USER and SMOKE_ADMIN_PASSWORD)"
elif [[ "$admin_status" -ne 0 ]]; then
  created=yes
  fail "create the test account in Keycloak"
else
  created=yes
  token="$(curl "${curl_options[@]}" \
    --data grant_type=password --data "client_id=$client" --data "username=$account" \
    --data "password=$password" --data scope=openid \
    "https://$auth_name/realms/plantaludum/protocol/openid-connect/token" |
    sed -n 's/.*"access_token":"\([^"]*\)".*/\1/p')"
  if [[ -z "$token" ]]; then
    fail "Keycloak issues a token to the test account"
  else
    pass "Keycloak issues a token to the test account"
    check "the API accepts the token of its Keycloak" 200 \
      "$(status "$protected" --header "Authorization: Bearer $token")"
  fi
fi

echo
echo "== Published ports"
# Only the proxy may publish a port on a public interface. A port on the loopback interface is
# reachable from the machine only: the Keycloak console, and the mail catcher of the local variant.
exposed=""
for container in $("$stack" ps --quiet); do
  service="$(docker inspect --format '{{index .Config.Labels "com.docker.compose.service"}}' "$container")"
  bindings="$(docker inspect --format '{{range $port, $list := .NetworkSettings.Ports}}{{range $list}}{{.HostIp}}:{{.HostPort}} {{end}}{{end}}' "$container")"
  for binding in $bindings; do
    case "$binding" in
      127.0.0.1:* | ::1:*) ;;
      *) [[ "$service" == proxy ]] || exposed="$exposed $service=$binding" ;;
    esac
  done
done
check "no service besides the proxy publishes a port on a public interface" "none" "${exposed:-none}"
proxy_ports="$(docker inspect --format '{{range $port, $list := .NetworkSettings.Ports}}{{if $list}}{{println $port}}{{end}}{{end}}' "$("$stack" ps --quiet proxy)" | sort | xargs)"
check "the proxy publishes the HTTP and HTTPS ports only" "443/tcp 80/tcp" "$proxy_ports"

echo
if [[ "$failed" -ne 0 ]]; then
  echo "Smoke test FAILED"
  exit 1
fi
echo "Smoke test passed"
