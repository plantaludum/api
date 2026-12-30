#!/usr/bin/env bash
# Creates deploy/local/env, the configuration of the local variant, from deploy/env/*.example:
# *.localhost names, images built on this machine, random passwords, and the SMTP catcher as
# relay. The folder is git-ignored. An existing folder is kept: remove it to start again.
set -euo pipefail

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
examples="$here/../env"
target="$here/env"

if [[ -d "$target" ]]; then
  echo "$target exists: nothing changed."
  exit 0
fi

secret() { head -c 24 /dev/urandom | od -An -tx1 | tr -d ' \n'; }

# Replaces the value of a key in a copied example file.
set_value() {
  local file="$1" key="$2" value="$3"
  local escaped="${value//\\/\\\\}"
  escaped="${escaped//&/\\&}"
  escaped="${escaped//|/\\|}"
  sed -i.bak "s|^$key=.*|$key=$escaped|" "$file"
  rm -f "$file.bak"
}

mkdir -p "$target/dkim" "$target/backup-ssh" "$target/backup-repository" "$here/data"
for example in "$examples"/*.env.example; do
  cp "$example" "$target/$(basename "${example%.example}")"
done

set_value "$target/stack.env" API_HOSTNAME api.localhost
set_value "$target/stack.env" AUTH_HOSTNAME auth.localhost
set_value "$target/stack.env" GRAFANA_HOSTNAME grafana.localhost
set_value "$target/stack.env" WEB_HOSTNAME web.localhost
set_value "$target/stack.env" WEB_REDIRECT_HOSTNAME www.web.localhost
set_value "$target/stack.env" ACME_EMAIL operator@plantaludum.org
set_value "$target/stack.env" API_IMAGE plantaludum-api:local
set_value "$target/stack.env" KEYCLOAK_IMAGE plantaludum-keycloak:local
set_value "$target/stack.env" WEB_IMAGE plantaludum-web:local
set_value "$target/stack.env" DATA_DIR "$here/data"
cat >>"$target/stack.env" <<'LOCAL'

# Local variant only: Caddy signs the certificates with its own authority.
CADDY_GLOBAL_OPTIONS=local_certs
LOCAL

for key in POSTGRES_PASSWORD API_DB_PASSWORD KEYCLOAK_DB_PASSWORD MONITORING_DB_PASSWORD; do
  set_value "$target/postgres.env" "$key" "$(secret)"
done
set_value "$target/keycloak.env" KEYCLOAK_ADMIN_USERNAME admin
set_value "$target/keycloak.env" KEYCLOAK_ADMIN_PASSWORD "$(secret)"
# Keycloak generates the secret of the client when it imports the realm. Until it is copied
# here, the web app serves guests and nobody can sign in (README.md, Sign in to the web app).
set_value "$target/web.env" KEYCLOAK_CLIENT_SECRET not-set
set_value "$target/web.env" SESSION_SECRET "$(head -c 32 /dev/urandom | base64 | tr -d '\n')"
set_value "$target/grafana.env" GRAFANA_ADMIN_PASSWORD "$(secret)"
set_value "$target/grafana.env" ALERT_EMAIL operator@plantaludum.org
set_value "$target/mail.env" RELAYHOST "mailpit:1025"
# A folder of this machine stands for the storage outside the machine.
set_value "$target/backup.env" RESTIC_REPOSITORY /repository
set_value "$target/backup.env" RESTIC_PASSWORD "$(secret)"

chmod 700 "$target"
chmod 600 "$target"/*.env
echo "Local configuration written to $target"
