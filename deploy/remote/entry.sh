#!/usr/bin/env bash
# The only command the deployment key can run on the machine. Installed by hand as
# /usr/local/sbin/plantaludum-deploy, owned by root, and started through sudo by the forced
# command of the key (authorized_keys.example, sudoers.example). Described in
# docs/deployment/configuration.md.
#
# It reads what the holder of the key asked for in SSH_ORIGINAL_COMMAND and accepts exactly:
#
#   deploy <commit>
#   rollback <commit> <count> <before-api|after-api>
#
# with <commit> a full hash that origin/main holds and <count> from 0 to 99. It then checks
# that commit out and runs its deploy/deploy.sh. Anything else is refused, and nothing of it is
# executed.
#
# The caller is not trusted: SSH_ORIGINAL_COMMAND is the only value read from the environment,
# and it is only ever matched against the two patterns below.
set -euo pipefail

repository=/opt/plantaludum/api
lock=/run/lock/plantaludum-deploy.lock

refuse() {
  echo "Refused: $1" >&2
  exit 2
}

requested="${SSH_ORIGINAL_COMMAND:-}"
deploy_pattern='^deploy ([0-9a-f]{40})$'
rollback_pattern='^rollback ([0-9a-f]{40}) ([0-9]{1,2}) (before-api|after-api)$'

if [[ "$requested" =~ $deploy_pattern ]]; then
  arguments=(deploy "${BASH_REMATCH[1]}")
elif [[ "$requested" =~ $rollback_pattern ]]; then
  arguments=(rollback "${BASH_REMATCH[1]}" "${BASH_REMATCH[2]}" "${BASH_REMATCH[3]}")
else
  refuse "this key only runs 'deploy <commit>' or 'rollback <commit> <count> <before-api|after-api>', with a full commit hash."
fi
commit="${arguments[1]}"

# Deployments run one at a time, in the order they arrived. The lock is held by the file
# descriptor, which the deployment script inherits, so it lasts until that script ends.
exec 9>"$lock"
flock 9

cd "$repository"
git fetch --quiet origin '+refs/heads/main:refs/remotes/origin/main' ||
  refuse "the repository of the machine could not be updated."
git merge-base --is-ancestor "$commit" origin/main 2>/dev/null ||
  refuse "$commit is not a commit of the production branch."
# Checked before the checkout, so that a refusal leaves the files of the running version.
git cat-file -e "$commit:deploy/deploy.sh" 2>/dev/null ||
  refuse "$commit predates the deployment script. Put it back by hand (docs/deployment/configuration.md, Apply a change)."

# The Compose file and the scripts must be those of the images that run.
git checkout --quiet --detach "$commit"
exec "$repository/deploy/deploy.sh" "${arguments[@]}"
