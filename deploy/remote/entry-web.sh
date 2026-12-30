#!/usr/bin/env bash
# The only command the deployment key of the `web` repository can run on the machine. Installed
# by hand as /usr/local/sbin/plantaludum-deploy-web, owned by root, and started through sudo by
# the forced command of that key (authorized_keys.example, sudoers.example). Described in
# docs/deployment/configuration.md.
#
# It reads what the holder of the key asked for in SSH_ORIGINAL_COMMAND and accepts exactly:
#
#   deploy-web <commit>
#
# with <commit> a full hash that `main` of the `web` repository holds. It then runs
# `deploy/deploy.sh deploy-web <commit>` of the checkout that is in service. Anything else is
# refused, and nothing of it is executed. This script never deploys or rolls back the API, and
# entry.sh never deploys the web app: a key reaches one of the two scripts only.
#
# The caller is not trusted: SSH_ORIGINAL_COMMAND is the only value read from the environment,
# and it is only ever matched against the pattern below.
set -euo pipefail

repository=/opt/plantaludum/api
# Bare clone of the public `web` repository. It lets this machine check the commit itself,
# without trusting the workflow that asks.
mirror=/opt/plantaludum/web.git
# The lock of entry.sh: every deployment of the machine waits for the one that runs.
lock=/run/lock/plantaludum-deploy.lock

refuse() {
  echo "Refused: $1" >&2
  exit 2
}

requested="${SSH_ORIGINAL_COMMAND:-}"
pattern='^deploy-web ([0-9a-f]{40})$'

if [[ "$requested" =~ $pattern ]]; then
  commit="${BASH_REMATCH[1]}"
else
  refuse "this key only runs 'deploy-web <commit>', with a full commit hash."
fi

# The lock is held by the file descriptor, which the deployment script inherits, so it lasts
# until that script ends.
exec 9>"$lock"
flock 9

# A bare clone has no remote-tracking branch: the fetch writes its own `main`.
git -C "$mirror" fetch --quiet origin '+refs/heads/main:refs/heads/main' ||
  refuse "the mirror of the web repository could not be updated."
git -C "$mirror" merge-base --is-ancestor "$commit" refs/heads/main 2>/dev/null ||
  refuse "$commit is not a commit of the main branch of the web repository."

# No checkout: the Compose file and the scripts stay those of the version of the stack that
# runs. A version put back by a rollback can predate the web app.
grep -q 'deploy-web' "$repository/deploy/deploy.sh" 2>/dev/null ||
  refuse "the version of the stack in service cannot deploy the web app."

exec "$repository/deploy/deploy.sh" deploy-web "$commit"
