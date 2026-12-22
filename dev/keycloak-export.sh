#!/usr/bin/env bash
# Writes the configuration of the dev Keycloak realm to dev/keycloak/plantaludum-realm.json, the
# file that an empty Keycloak loads at startup (docs/keycloak-realm.md).
#
# It calls the partial export of the administration API, which leaves the accounts out and masks
# the secrets, then removes what must not be committed or imported. It talks to the
# `plantaludum-keycloak` container of dev/docker-compose.yaml with the admin account of that
# container, and needs python3 on the host because the Keycloak image has no JSON tool.
#
# Usage:
#   dev/keycloak-export.sh                 # writes dev/keycloak/plantaludum-realm.json
#   dev/keycloak-export.sh path/to/file    # writes somewhere else
#   dev/keycloak-export.sh -               # writes to the standard output
set -euo pipefail

CONTAINER="${KEYCLOAK_CONTAINER:-plantaludum-keycloak}"
REALM="${KEYCLOAK_REALM:-plantaludum}"
OUTPUT="${1:-$(dirname "$0")/keycloak/$REALM-realm.json}"

raw=$(docker exec -i -e REALM="$REALM" "$CONTAINER" bash -s <<'IN_CONTAINER'
set -euo pipefail
K=/opt/keycloak/bin/kcadm.sh
$K config credentials --server http://localhost:8080 --realm master \
  --user "$KEYCLOAK_ADMIN" --password "$KEYCLOAK_ADMIN_PASSWORD" >/dev/null 2>&1
$K create partial-export -r "$REALM" -q exportClients=true -q exportGroupsAndRoles=true -o
IN_CONTAINER
)

cleaned=$(python3 -c '
import json, re, sys

DEV_ONLY_CLIENTS = {"plantaludum-dev-cli"}
KEY_PROVIDERS = "org.keycloak.keys.KeyProvider"
SERVICE_ACCOUNT_FIELDS = ("username", "enabled", "serviceAccountClientId", "realmRoles", "clientRoles")

realm = json.loads(sys.stdin.read())

realm["clients"] = [c for c in realm.get("clients", []) if c["clientId"] not in DEV_ONLY_CLIENTS]
for client in realm["clients"]:
    # The export masks a secret as "**********". An import would make that text the secret, so
    # the field is removed and Keycloak generates a new secret for the client.
    client.pop("secret", None)
    client.get("attributes", {}).pop("client.secret.creation.time", None)

# A client role, a scope mapping or a default role that names a client absent from the file makes
# the import fail.
for client_id in DEV_ONLY_CLIENTS:
    realm.get("roles", {}).get("client", {}).pop(client_id, None)
    realm.get("clientScopeMappings", {}).pop(client_id, None)
realm["scopeMappings"] = [m for m in realm.get("scopeMappings", []) if m.get("client") not in DEV_ONLY_CLIENTS]
for role in realm.get("roles", {}).get("realm", []):
    for client_id in DEV_ONLY_CLIENTS:
        role.get("composites", {}).get("client", {}).pop(client_id, None)

# Without key providers, Keycloak generates the keys of the realm at import.
realm.get("components", {}).pop(KEY_PROVIDERS, None)

# The roles granted to the service account of a client exist only on its user entry. This entry
# has no credential and describes no person, so it is kept, reduced to what carries the roles.
service_accounts = []
for user in realm.get("users", []):
    if "serviceAccountClientId" not in user:
        sys.exit("export refused: user %r is not a service account" % user.get("username"))
    if user["serviceAccountClientId"] in DEV_ONLY_CLIENTS:
        continue
    service_accounts.append({k: user[k] for k in SERVICE_ACCOUNT_FIELDS if k in user})
realm["users"] = service_accounts

for provider in realm.get("identityProviders", []):
    provider.get("config", {}).pop("clientSecret", None)
realm.get("smtpServer", {}).pop("password", None)

# Keycloak returns this list in a different order at each export.
realm["enabledEventTypes"] = sorted(realm.get("enabledEventTypes", []))

FORBIDDEN_KEY = re.compile(r"^(secret|clientSecret|privateKey|certificate|credentials|password|secretData|credentialData)$")

def check(node, path="$"):
    if isinstance(node, dict):
        for key, value in node.items():
            if FORBIDDEN_KEY.match(key) and value not in (None, "", [], {}):
                sys.exit("export refused: %s.%s holds a value" % (path, key))
            check(value, path + "." + key)
    elif isinstance(node, list):
        for index, value in enumerate(node):
            check(value, "%s[%d]" % (path, index))
    elif isinstance(node, str) and "**********" in node:
        sys.exit("export refused: %s holds a masked secret" % path)

check(realm)
json.dump(realm, sys.stdout, indent=2, ensure_ascii=False)
sys.stdout.write("\n")
' <<<"$raw")

if [[ "$OUTPUT" == "-" ]]; then
  printf '%s\n' "$cleaned"
else
  mkdir -p "$(dirname "$OUTPUT")"
  printf '%s\n' "$cleaned" > "$OUTPUT"
  echo "realm $REALM exported to $OUTPUT" >&2
fi
