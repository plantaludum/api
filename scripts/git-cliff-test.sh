#!/usr/bin/env sh
# Tests scripts/git-cliff.sh against a throwaway repository and a linked worktree of it.
#
#   scripts/git-cliff-test.sh
set -eu

script_dir=$(cd "$(dirname "$0")" && pwd)
script="$script_dir/git-cliff.sh"
pinned=$(sed -n 's/^version=//p' "$script")

workspace=$(mktemp -d)
trap 'rm -rf "$workspace"' EXIT
trap 'exit 1' HUP INT TERM

# A git hook exports these variables. They would redirect the commands below to the real repository.
unset GIT_DIR GIT_WORK_TREE GIT_INDEX_FILE GIT_PREFIX
export GIT_CONFIG_NOSYSTEM=1 GIT_CONFIG_GLOBAL=/dev/null
export GIT_AUTHOR_NAME=test GIT_AUTHOR_EMAIL=test@example.org
export GIT_COMMITTER_NAME=test GIT_COMMITTER_EMAIL=test@example.org

# Writes a git-cliff that announces <version> in a new directory, and prints the directory.
stub() {
  mkdir "$workspace/stub-$1"
  cat >"$workspace/stub-$1/git-cliff" <<STUB
#!/bin/sh
if [ "\$1" = --version ]; then echo "git-cliff $1"; else echo "stub $1: \$*"; fi
STUB
  chmod +x "$workspace/stub-$1/git-cliff"
  printf '%s' "$workspace/stub-$1"
}

# With another version first in the PATH, the wrapper runs the image, whatever the machine has.
real_path=$PATH
PATH="$(stub 0.0.1):$real_path"
export PATH

git init -q "$workspace/clone"
cd "$workspace/clone"
git commit -q --allow-empty -m 'feat: plain clone'
git worktree add -q -b linked "$workspace/linked"
git -C "$workspace/linked" commit -q --allow-empty -m 'feat: linked worktree'

total=0
failures=0
status=0
output=''

# The standard error is kept apart: on a machine that does not have the image yet, Docker
# writes the progress of its download there.
run_wrapper() {
  status=0
  output=$(sh "$script" "$@" 2>"$workspace/stderr") || status=$?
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
    sed 's/^/      ! /' "$workspace/stderr"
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

assert_error() {
  case $(cat "$workspace/stderr") in
    *"$1"*) ;;
    *) fail "the standard error does not hold: $1" ;;
  esac
}

begin 'prints the pinned version from a plain clone'
run_wrapper --version
assert_status 0
assert_output_is "git-cliff $pinned"
end

begin 'reads the history of a plain clone'
run_wrapper --unreleased
assert_status 0
assert_output 'Plain clone'
end

begin 'prints the pinned version from a linked worktree'
cd "$workspace/linked"
run_wrapper --version
assert_status 0
assert_output_is "git-cliff $pinned"
end

begin 'reads the history of a linked worktree'
run_wrapper --unreleased
assert_status 0
assert_output 'Plain clone'
assert_output 'Linked worktree'
end

begin 'runs at the root of the repository'
mkdir -p "$workspace/clone/sub/folder"
cd "$workspace/clone/sub/folder"
run_wrapper --unreleased
assert_status 0
assert_output 'Plain clone'
end

begin 'keeps an argument that holds a space whole'
cd "$workspace/clone"
run_wrapper --unreleased --body 'one argument'
assert_status 0
assert_output 'one argument'
end

begin 'does not write in the repository'
run_wrapper --unreleased --output written.md
[ "$status" -ne 0 ] || fail 'the command succeeded'
[ ! -e written.md ] || fail 'written.md was created'
end

begin 'runs the git-cliff of the PATH when it has the pinned version'
PATH="$(stub "$pinned"):$real_path"
run_wrapper --unreleased
assert_status 0
assert_output_is "stub $pinned: --unreleased"
end

begin 'exits 2 without the pinned version and without Docker'
mkdir "$workspace/bin"
ln -s "$(command -v git)" "$workspace/bin/git"
ln -s "$(command -v sh)" "$workspace/bin/sh"
PATH="$workspace/bin"
run_wrapper --version
PATH=$real_path
assert_status 2
assert_error 'Docker is not available'
end

begin 'exits 2 outside a repository'
mkdir "$workspace/plain"
cd "$workspace/plain"
GIT_CEILING_DIRECTORIES=$workspace
export GIT_CEILING_DIRECTORIES
run_wrapper --version
assert_status 2
assert_error 'not in the working tree of a git repository'
end

if [ "$failures" -gt 0 ]; then
  printf '\n%s of %s cases failed\n' "$failures" "$total"
  exit 1
fi
printf '%s cases passed\n' "$total"
