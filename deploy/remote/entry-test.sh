#!/usr/bin/env bash
# Tests deploy/remote/entry.sh with `git`, `flock` and the deployment script replaced by stubs
# that record their calls: what it accepts, what it refuses, and that a refusal runs nothing.
#
#   deploy/remote/entry-test.sh
set -euo pipefail

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

workspace="$(mktemp -d)"
trap 'rm -rf "$workspace"' EXIT

repository="$workspace/repository"
calls="$workspace/calls"
state="$workspace/state"
mkdir -p "$repository/deploy" "$workspace/bin" "$state" "$workspace/cwd"

# The script under test is the real one with its two fixed paths pointed at the workspace.
entry="$workspace/entry.sh"
sed -e "s|^repository=.*|repository=$repository|" -e "s|^lock=.*|lock=$workspace/lock|" \
  "$here/entry.sh" >"$entry"

cat >"$workspace/bin/git" <<'STUB'
#!/bin/sh
printf 'git %s\n' "$*" >>"$CALLS"
case "$1" in
  fetch) [ ! -e "$STATE/fetch-fails" ] ;;
  merge-base) [ ! -e "$STATE/outside-main" ] ;;
  cat-file) [ ! -e "$STATE/no-deploy-script" ] ;;
esac
STUB
cat >"$workspace/bin/flock" <<'STUB'
#!/bin/sh
printf 'flock %s\n' "$*" >>"$CALLS"
STUB
cat >"$repository/deploy/deploy.sh" <<'STUB'
#!/bin/sh
printf 'deploy.sh %s\n' "$*" >>"$CALLS"
STUB
chmod +x "$workspace/bin/git" "$workspace/bin/flock" "$repository/deploy/deploy.sh"

export CALLS="$calls" STATE="$state"
export PATH="$workspace/bin:$PATH"

commit=0123456789abcdef0123456789abcdef01234567
nl='
'
total=0
failures=0
status=0
output=''

# run_entry [<requested command>]: without an argument, the key asked for nothing.
run_entry() {
  : >"$calls"
  status=0
  # A command that a refused request managed to run would leave its file in this folder.
  if [[ $# -eq 0 ]]; then
    output="$(cd "$workspace/cwd" && env -u SSH_ORIGINAL_COMMAND bash "$entry" 2>&1)" || status=$?
  else
    output="$(cd "$workspace/cwd" && SSH_ORIGINAL_COMMAND="$1" bash "$entry" 2>&1)" || status=$?
  fi
}

begin() {
  case_name="$1"
  case_failed=0
  total=$((total + 1))
}

fail() {
  printf 'FAIL  %s\n      %s\n' "$case_name" "$1"
  case_failed=1
}

end() {
  if [[ "$case_failed" -eq 1 ]]; then
    failures=$((failures + 1))
    printf '%s\n' "$output" | sed 's/^/      | /'
    sed 's/^/      > /' "$calls"
  fi
}

assert_called() {
  grep -Fxq -- "$1" "$calls" || fail "expected the call: $1"
}

refute_called() {
  ! grep -q -- "^$1" "$calls" || fail "unexpected call of: $1"
}

assert_output() {
  [[ "$output" == *"$1"* ]] || fail "the output does not hold: $1"
}

# accepts <name> <requested command> <arguments given to the deployment script>
accepts() {
  begin "accepts $1"
  run_entry "$2"
  [[ "$status" -eq 0 ]] || fail "exit code $status, expected 0"
  assert_called "flock 9"
  assert_called "git merge-base --is-ancestor $commit origin/main"
  assert_called "git checkout --quiet --detach $commit"
  assert_called "deploy.sh $3"
  end
}

# refuses <name> [<requested command>]: nothing ran, not even git.
refuses() {
  begin "refuses $1"
  shift
  run_entry "$@"
  [[ "$status" -ne 0 ]] || fail "exit code 0, expected a refusal"
  assert_output 'Refused:'
  [[ ! -s "$calls" ]] || fail "a refused request must run no command"
  [[ -z "$(ls -A "$workspace/cwd")" ]] || fail "a part of the request was executed"
  end
}

# refuses_after_fetch <name> <state file> <expected text>: the request is well formed, the
# commit is refused, and the checkout and the deployment script did not run.
refuses_after_fetch() {
  begin "refuses $1"
  touch "$state/$2"
  run_entry "deploy $commit"
  rm "$state/$2"
  [[ "$status" -ne 0 ]] || fail "exit code 0, expected a refusal"
  assert_output "$3"
  refute_called 'git checkout'
  refute_called 'deploy.sh'
  end
}

accepts 'a deployment' "deploy $commit" "deploy $commit"
accepts 'a rollback without schema change' "rollback $commit 0 after-api" "rollback $commit 0 after-api"
accepts 'a rollback of the schema before the API' "rollback $commit 12 before-api" "rollback $commit 12 before-api"

refuses 'a session without a command'
refuses 'an empty command' ''
refuses 'a shell' 'sh'
refuses 'a shell with a command' 'bash -c id'
refuses 'a file transfer' 'scp -t /tmp'
refuses 'a deployment without a commit' 'deploy'
refuses 'an extra argument' "deploy $commit --force"
refuses 'a short hash' 'deploy 0123456'
refuses 'a hash that is one character short' "deploy ${commit%?}"
refuses 'a hash that is one character long' "deploy ${commit}0"
refuses 'an uppercase hash' "deploy 0123456789ABCDEF0123456789ABCDEF01234567"
refuses 'a branch name' 'deploy main'
refuses 'a leading space' " deploy $commit"
refuses 'a trailing space' "deploy $commit "
refuses 'two spaces' "deploy  $commit"
# shellcheck disable=SC2016 # The expansions must reach the script unexpanded.
refuses 'a command substitution' 'deploy $(touch expanded)'
# shellcheck disable=SC2016
refuses 'backticks' 'deploy `touch expanded`'
refuses 'a second command' "deploy $commit; touch expanded"
refuses 'a second command after &&' "deploy $commit && touch expanded"
refuses 'a second line' "deploy $commit${nl}touch expanded"
refuses 'a final line break' "deploy $commit${nl}"
refuses 'a glob' 'deploy *'
refuses 'a rollback without a count' "rollback $commit"
refuses 'a rollback without an order' "rollback $commit 1"
refuses 'an unknown order' "rollback $commit 1 sideways"
refuses 'a negative count' "rollback $commit -1 after-api"
refuses 'a count of three digits' "rollback $commit 100 after-api"
refuses 'a count that is not a number' "rollback $commit one after-api"
refuses 'an extra argument of a rollback' "rollback $commit 1 after-api now"
refuses 'an unknown action' "restart $commit"

refuses_after_fetch 'a commit outside the production branch' outside-main 'not a commit of the production branch'
refuses_after_fetch 'a commit without the deployment script' no-deploy-script 'predates the deployment script'
refuses_after_fetch 'a repository that cannot be updated' fetch-fails 'could not be updated'

if [[ "$failures" -gt 0 ]]; then
  printf '\n%s of %s cases failed\n' "$failures" "$total"
  exit 1
fi
printf '%s cases passed\n' "$total"
