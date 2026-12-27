#!/usr/bin/env sh
# Tests scripts/version.sh against a throwaway repository.
#
#   scripts/version-test.sh
set -eu

script_dir=$(cd "$(dirname "$0")" && pwd)
script="$script_dir/version.sh"

workspace=$(mktemp -d)
trap 'rm -rf "$workspace"' EXIT
trap 'exit 1' HUP INT TERM

# A git hook exports these variables. They would redirect the commands below to the real repository.
unset GIT_DIR GIT_WORK_TREE GIT_INDEX_FILE GIT_PREFIX
export GIT_CONFIG_NOSYSTEM=1 GIT_CONFIG_GLOBAL=/dev/null
export GIT_AUTHOR_NAME=test GIT_AUTHOR_EMAIL=test@example.org
export GIT_COMMITTER_NAME=test GIT_COMMITTER_EMAIL=test@example.org

git init -q "$workspace/clone"
cd "$workspace/clone"

# Prints a commit without a parent, whose VERSION file holds <content>. Without <content>, the
# commit has no VERSION file.
commit() {
  message=$1
  if [ "$#" -eq 2 ]; then
    blob=$(printf '%s' "$2" | git hash-object -w --stdin)
    tree=$(printf '100644 blob %s\tVERSION\n' "$blob" | git mktree)
  else
    tree=$(git mktree </dev/null)
  fi
  printf '%s' "$message" | git commit-tree "$tree"
}

short() {
  printf '%s' "$1" | cut -c 1-7
}

total=0
failures=0
status=0
output=''

run_version() {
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

assert_output_is() {
  [ "$output" = "$1" ] || fail "the output is not: $1"
}

assert_output() {
  case $output in
    *"$1"*) ;;
    *) fail "the output does not hold: $1" ;;
  esac
}

# Checks both modes on a commit that is not a release commit.
assert_not_a_release() {
  run_version "$1"
  assert_status 0
  assert_output_is "$2+$(short "$1")"
  run_version --is-release "$1"
  assert_status 1
  assert_output_is ''
}

assert_cannot_run() {
  run_version "$1"
  assert_status 2
  assert_output "$2"
  run_version --is-release "$1"
  assert_status 2
  assert_output "$2"
}

begin 'prints the version of a release commit'
release=$(commit 'chore(release): v1.2.3' '1.2.3
')
run_version "$release"
assert_status 0
assert_output_is '1.2.3'
run_version --is-release "$release"
assert_status 0
assert_output_is ''
end

begin 'reads a release commit with a body and a version of several digits'
release=$(commit 'chore(release): v10.20.30

Refs: none' '10.20.30
')
run_version "$release"
assert_status 0
assert_output_is '10.20.30'
end

begin 'adds the commit to the version of another commit'
other=$(commit 'feat(quiz): rename a quiz' '1.2.3
')
assert_not_a_release "$other" '1.2.3'
end

begin 'does not read a subject whose version differs from VERSION as a release'
other=$(commit 'chore(release): v1.2.4' '1.2.3
')
assert_not_a_release "$other" '1.2.3'
end

begin 'does not read a subject with more text as a release'
other=$(commit 'chore(release): v1.2.3 again' '1.2.3
')
assert_not_a_release "$other" '1.2.3'
other=$(commit 'chore(release): 1.2.3' '1.2.3
')
assert_not_a_release "$other" '1.2.3'
end

begin 'reads HEAD by default'
git update-ref HEAD "$other"
run_version
assert_status 0
assert_output_is "1.2.3+$(short "$other")"
run_version --is-release
assert_status 1
end

begin 'reads the commit, not the working tree'
printf '9.9.9\n' >VERSION
run_version
assert_output_is "1.2.3+$(short "$other")"
rm VERSION
end

begin 'exits 2 on a commit without a VERSION file'
assert_cannot_run "$(commit 'feat: no version')" 'has no VERSION file'
end

begin 'exits 2 on a malformed VERSION file'
assert_cannot_run "$(commit 'feat: empty' '')" 'does not hold a version X.Y.Z'
assert_cannot_run "$(commit 'feat: two numbers' '1.2
')" 'does not hold a version X.Y.Z'
assert_cannot_run "$(commit 'feat: prefix' 'v1.2.3
')" 'does not hold a version X.Y.Z'
assert_cannot_run "$(commit 'feat: pre-release' '1.2.3-rc1
')" 'does not hold a version X.Y.Z'
assert_cannot_run "$(commit 'feat: leading zero' '1.02.3
')" 'does not hold a version X.Y.Z'
assert_cannot_run "$(commit 'chore(release): v1.2.3' '1.2.3
1.2.4
')" 'holds more than one line'
end

begin 'exits 2 on an unknown commit'
assert_cannot_run missing "cannot resolve 'missing'"
end

begin 'exits 2 on an option'
run_version --force
assert_status 2
assert_output "unknown option '--force'"
end

begin 'exits 2 on two commits'
run_version "$release" "$other"
assert_status 2
assert_output 'at most one commit'
end

begin 'exits 2 outside a repository'
mkdir "$workspace/plain"
cd "$workspace/plain"
GIT_CEILING_DIRECTORIES=$workspace
export GIT_CEILING_DIRECTORIES
run_version
assert_status 2
assert_output 'not in a git repository'
end

if [ "$failures" -gt 0 ]; then
  printf '\n%s of %s cases failed\n' "$failures" "$total"
  exit 1
fi
printf '%s cases passed\n' "$total"
