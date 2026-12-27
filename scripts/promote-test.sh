#!/usr/bin/env sh
# Tests scripts/promote.sh against a throwaway bare repository that stands for origin.
#
#   scripts/promote-test.sh
set -eu

script_dir=$(cd "$(dirname "$0")" && pwd)
script="$script_dir/promote.sh"

workspace=$(mktemp -d)
trap 'rm -rf "$workspace"' EXIT
trap 'exit 1' HUP INT TERM

# A git hook exports these variables. They would redirect the commands below to the real repository.
unset GIT_DIR GIT_WORK_TREE GIT_INDEX_FILE GIT_PREFIX
export GIT_CONFIG_NOSYSTEM=1 GIT_CONFIG_GLOBAL=/dev/null
export GIT_AUTHOR_NAME=test GIT_AUTHOR_EMAIL=test@example.org
export GIT_COMMITTER_NAME=test GIT_COMMITTER_EMAIL=test@example.org

origin="$workspace/origin.git"
git init -q --bare "$origin"
git init -q "$workspace/clone"
cd "$workspace/clone"
git remote add origin "$origin"
tree=$(git write-tree)

commit() {
  message=$1
  shift
  printf '%s' "$message" | git commit-tree "$tree" "$@"
}

# main ── first ── second          staging
#   └──── side                     a branch that never reached staging
base=$(commit 'chore: base')
first=$(commit 'feat: first' -p "$base")
second=$(commit 'feat: second' -p "$first")
side=$(commit 'feat: side' -p "$base")
old_base=$(commit 'chore: another history')

total=0
failures=0
status=0
output=''

# Puts origin in a known state: main at <main>, staging at <staging>.
origin_at() {
  git push -q --force origin "$1:refs/heads/main" "$2:refs/heads/staging"
}

origin_main() {
  git --git-dir="$origin" rev-parse refs/heads/main
}

run_promote() {
  status=0
  output=$(sh "$script" "$@" 2>&1) || status=$?
}

begin() {
  case_name=$1
  case_failed=0
  total=$((total + 1))
}

fail() {
  printf 'FAIL  %s\n      %s\n' "$case_name" "$1"
  case_failed=1
}

end() {
  if [ "$case_failed" -eq 1 ]; then
    failures=$((failures + 1))
    printf '%s\n' "$output" | sed 's/^/      | /'
  fi
}

assert_status() {
  [ "$status" -eq "$1" ] || fail "exit code $status, expected $1"
}

assert_output() {
  case $output in
    *"$1"*) ;;
    *) fail "the output does not hold: $1" ;;
  esac
}

assert_main() {
  [ "$(origin_main)" = "$1" ] || fail "origin main is at $(origin_main), expected $1"
}

begin 'promotes origin/staging by default, without a new commit'
origin_at "$base" "$second"
run_promote
assert_status 0
assert_main "$second"
assert_output 'feat: first'
assert_output 'feat: second'
end

begin 'promotes a named commit of staging'
origin_at "$base" "$second"
run_promote "$first"
assert_status 0
assert_main "$first"
end

begin 'reads the state of origin, not the one of an earlier fetch'
origin_at "$base" "$first"
git fetch -q origin
origin_at "$base" "$second"
run_promote
assert_status 0
assert_main "$second"
end

begin 'does nothing when main is already at the commit'
origin_at "$second" "$second"
run_promote
assert_status 0
assert_output 'Nothing to promote'
assert_main "$second"
end

begin 'refuses a commit that is not on origin/staging'
origin_at "$base" "$second"
run_promote "$side"
assert_status 1
assert_output 'is not on origin/staging'
assert_main "$base"
end

begin 'refuses a commit that does not descend from origin/main'
origin_at "$second" "$second"
run_promote "$first"
assert_status 1
assert_output 'does not descend from origin/main'
assert_main "$second"
end

begin 'refuses a staging whose history diverged from main'
origin_at "$old_base" "$second"
run_promote
assert_status 1
assert_output 'does not descend from origin/main'
assert_main "$old_base"
end

begin 'exits 2 on an unknown commit'
origin_at "$base" "$second"
run_promote missing
assert_status 2
assert_output "cannot resolve 'missing'"
assert_main "$base"
end

begin 'exits 2 on an option'
run_promote --force
assert_status 2
assert_output "unknown option '--force'"
assert_main "$base"
end

begin 'exits 2 on two arguments'
run_promote "$first" "$second"
assert_status 2
assert_output 'at most one commit'
end

begin 'exits 2 when origin has no staging branch'
git --git-dir="$origin" update-ref -d refs/heads/staging
run_promote
assert_status 2
assert_output 'cannot fetch staging and main'
assert_main "$base"
end

begin 'exits 2 outside a repository'
mkdir "$workspace/plain"
cd "$workspace/plain"
GIT_CEILING_DIRECTORIES=$workspace
export GIT_CEILING_DIRECTORIES
run_promote
assert_status 2
assert_output 'not in a git repository'
end

if [ "$failures" -gt 0 ]; then
  printf '\n%s of %s cases failed\n' "$failures" "$total"
  exit 1
fi
printf '%s cases passed\n' "$total"
