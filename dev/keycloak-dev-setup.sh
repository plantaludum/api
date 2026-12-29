#!/usr/bin/env bash
# Brings a dev Keycloak realm up to date with what the API and its clients expect, and creates the
# dev-only accounts. docs/keycloak-realm.md describes each setting.
#
# An empty Keycloak loads the realm from dev/keycloak/plantaludum-realm.json and needs this script
# only for DEV_ACCOUNTS=1. A realm created before that file needs it once, because the import
# never changes an existing realm. The script then sets:
#   - the realm role USER, granted to every user, and a flat `roles` claim in the access token.
#     Without them every @PreAuthorize(HasRole.USER) endpoint answers 403 to a valid token.
#   - the required action "Delete Account" and the client role `delete-account` for every user,
#     which the account deletion page of Keycloak requires.
#   - the page languages, English and French. Without them every page is in English.
#   - the client `plantaludum-web`, which the web app signs in with.
#
# Idempotent: run it again at any time. It talks to the `plantaludum-keycloak` container of
# dev/docker-compose.yaml with the admin account of that container.
#
# Usage:
#   dev/keycloak-dev-setup.sh
#   DEV_ACCOUNTS=1 PWD_A=... PWD_B=... dev/keycloak-dev-setup.sh
#
# DEV_ACCOUNTS=1 also creates the test users dev-user-a / dev-user-b (passwords from PWD_A / PWD_B,
# never committed) and the public client plantaludum-dev-cli, which allows the password grant so
# that curl can get a token. The mobile client keeps the browser flow only. Neither the accounts
# nor that client are part of the realm file.
#
# KEYCLOAK_CONTAINER, KEYCLOAK_REALM and KEYCLOAK_URL (default http://localhost:8095) select
# another instance.
set -euo pipefail

CONTAINER="${KEYCLOAK_CONTAINER:-plantaludum-keycloak}"
REALM="${KEYCLOAK_REALM:-plantaludum}"
KEYCLOAK_URL="${KEYCLOAK_URL:-http://localhost:8095}"

docker exec -i \
  -e REALM="$REALM" \
  -e DEV_ACCOUNTS="${DEV_ACCOUNTS:-0}" \
  -e PWD_A="${PWD_A:-}" \
  -e PWD_B="${PWD_B:-}" \
  "$CONTAINER" bash -s <<'IN_CONTAINER'
set -euo pipefail
K=/opt/keycloak/bin/kcadm.sh
$K config credentials --server http://localhost:8080 --realm master \
  --user "$KEYCLOAK_ADMIN" --password "$KEYCLOAK_ADMIN_PASSWORD" >/dev/null

if ! $K get roles/USER -r "$REALM" >/dev/null 2>&1; then
  $K create roles -r "$REALM" -s name=USER -s 'description=Plantaludum player (API role USER)'
  echo "realm role USER created"
fi

# A composite of the default role reaches existing users too, not only new registrations.
$K add-roles -r "$REALM" --rname "default-roles-$REALM" --rolename USER
echo "USER is part of default-roles-$REALM"

# The Keycloak image has no awk, so CSV lines are matched with bash builtins.
SCOPE_ID=""
while IFS=, read -r id name; do [[ "$name" == "roles" ]] && SCOPE_ID="$id"; done \
  < <($K get client-scopes -r "$REALM" --fields id,name --format csv --noquotes)
HAS_MAPPER=0
while read -r name; do [[ "$name" == "flat realm roles" ]] && HAS_MAPPER=1; done \
  < <($K get "client-scopes/$SCOPE_ID/protocol-mappers/models" -r "$REALM" --fields name --format csv --noquotes)
if [[ "$HAS_MAPPER" == "0" ]]; then
  $K create "client-scopes/$SCOPE_ID/protocol-mappers/models" -r "$REALM" \
    -s name="flat realm roles" -s protocol=openid-connect -s protocolMapper=oidc-usermodel-realm-role-mapper \
    -s 'config."claim.name"=roles' -s 'config.multivalued=true' -s 'config."jsonType.label"=String' \
    -s 'config."access.token.claim"=true' -s 'config."id.token.claim"=false' -s 'config."userinfo.token.claim"=false'
  echo "mapper 'flat realm roles' added to client scope 'roles'"
fi

# Account deletion from the account pages needs both settings. With the required action off,
# Keycloak answers kc_action=delete_account with kc_action_status=error. Without the role, it stops
# on an error page and never redirects to the client.
$K update authentication/required-actions/delete_account -r "$REALM" -s enabled=true
echo "required action delete_account enabled"
$K add-roles -r "$REALM" --rname "default-roles-$REALM" --cclientid account --rolename delete-account
echo "delete-account (client account) is part of default-roles-$REALM"

# With internationalization off, Keycloak ignores the Accept-Language header and the translations
# of the theme, and shows every page in the default language.
$K update "realms/$REALM" -s internationalizationEnabled=true -s 'supportedLocales=["en","fr"]' -s defaultLocale=en
echo "page languages en and fr enabled, default en"

# The id is fixed so that a realm that gets the client from this script exports the same file as
# the realm the file was written from. The addresses are those of the web app on a developer
# machine: the dev server, the built app and the server of its end-to-end tests.
if [[ -z "$($K get clients -r "$REALM" -q clientId=plantaludum-web --fields id --format csv --noquotes)" ]]; then
  $K create clients -r "$REALM" -s id=5d0c1c5e-6f0b-4a6e-9a55-3f1f5a1c7b42 -s clientId=plantaludum-web \
    -s 'name=Application web' -s enabled=true \
    -s publicClient=false -s clientAuthenticatorType=client-secret \
    -s standardFlowEnabled=true -s implicitFlowEnabled=false -s directAccessGrantsEnabled=false \
    -s serviceAccountsEnabled=false -s frontchannelLogout=false \
    -s 'redirectUris=["http://localhost:5173/auth/callback","http://localhost:3000/auth/callback","http://localhost:4173/auth/callback"]' \
    -s 'webOrigins=[]' \
    -s 'attributes."pkce.code.challenge.method"=S256' \
    -s 'attributes."post.logout.redirect.uris"=http://localhost:5173/auth/signed-out##http://localhost:3000/auth/signed-out##http://localhost:4173/auth/signed-out'
  echo "client plantaludum-web created"
fi

if [[ "$DEV_ACCOUNTS" == "1" ]]; then
  if [[ -z "$PWD_A" || -z "$PWD_B" ]]; then echo "DEV_ACCOUNTS=1 needs PWD_A and PWD_B" >&2; exit 1; fi
  for u in a b; do
    if [[ -z "$($K get users -r "$REALM" -q "username=dev-user-$u" -q exact=true --fields id --format csv --noquotes)" ]]; then
      $K create users -r "$REALM" -s "username=dev-user-$u" -s enabled=true -s emailVerified=true \
        -s "email=dev-user-$u@plantaludum.test" -s firstName=Dev -s "lastName=${u^^}"
    fi
  done
  $K set-password -r "$REALM" --username dev-user-a --new-password "$PWD_A"
  $K set-password -r "$REALM" --username dev-user-b --new-password "$PWD_B"
  if [[ -z "$($K get clients -r "$REALM" -q clientId=plantaludum-dev-cli --fields id --format csv --noquotes)" ]]; then
    $K create clients -r "$REALM" -s clientId=plantaludum-dev-cli -s publicClient=true \
      -s directAccessGrantsEnabled=true -s standardFlowEnabled=false -s enabled=true
  fi
  echo "dev accounts dev-user-a / dev-user-b and client plantaludum-dev-cli ready"
fi
IN_CONTAINER

# Proof: a fresh token of dev-user-a must carry USER in a flat `roles` claim.
if [[ "${DEV_ACCOUNTS:-0}" == "1" ]]; then
  token=$(curl -fsS -X POST "$KEYCLOAK_URL/realms/$REALM/protocol/openid-connect/token" \
    -d grant_type=password -d client_id=plantaludum-dev-cli -d username=dev-user-a -d "password=$PWD_A" \
    | python3 -c 'import json,sys; print(json.load(sys.stdin)["access_token"])')
  python3 - "$token" <<'CHECK'
import base64, json, sys
payload = sys.argv[1].split(".")[1]
claims = json.loads(base64.urlsafe_b64decode(payload + "=" * (-len(payload) % 4)))
roles = claims.get("roles")
if not isinstance(roles, list) or "USER" not in roles:
    sys.exit(f"token check FAILED: roles={roles!r}")
print(f"token check OK: roles={roles}")
CHECK
fi
