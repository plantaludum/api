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

# Prints a commit whose VERSION file holds <version>. Without a version, the commit has no
# VERSION file.
commit() {
  if [ -n "$1" ]; then
    blob=$(printf '%s\n' "$1" | git hash-object -w --stdin)
    tree=$(printf '100644 blob %s\tVERSION\n' "$blob" | git mktree)
  else
    tree=$(git mktree </dev/null)
  fi
  message=$2
  shift 2
  printf '%s' "$message" | git commit-tree "$tree" "$@"
}

# Every commit is a release commit, except where a case says otherwise.
#
# main ── first ── second          staging
#   └──── side                     a branch that never reached staging
base=$(commit 1.0.0 'chore(release): v1.0.0')
first=$(commit 1.1.0 'chore(release): v1.1.0' -p "$base")
second=$(commit 1.2.0 'chore(release): v1.2.0' -p "$first")
side=$(commit 1.1.1 'chore(release): v1.1.1' -p "$base")
old_base=$(commit 0.9.0 'chore(release): v0.9.0')

total=0
failures=0
status=0
output=''

# Puts origin in a known state: main at <main>, staging at <staging>, and no tag, here or there.
origin_at() {
  for tag in $(git tag --list); do git tag -d "$tag" >/dev/null; done
  for tag in $(git --git-dir="$origin" tag --list); do git --git-dir="$origin" tag -d "$tag" >/dev/null; done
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
assert_output 'Promoting the version 1.2.0'
assert_output 'chore(release): v1.1.0'
assert_output 'chore(release): v1.2.0'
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

begin 'refuses a commit that is not a release commit and names the release command'
feature=$(commit 1.2.0 'feat(quiz): rename a quiz' -p "$second")
origin_at "$base" "$feature"
run_promote
assert_status 1
assert_output 'is not a release commit'
assert_output 'scripts/release.sh'
assert_main "$base"
end

begin 'refuses a release subject whose version is not the one of the VERSION file'
mismatch=$(commit 1.2.0 'chore(release): v1.3.0' -p "$second")
origin_at "$base" "$mismatch"
run_promote
assert_status 1
assert_output 'is not a release commit'
assert_main "$base"
end

begin 'refuses a commit without a VERSION file'
plain=$(commit '' 'feat: before the first release' -p "$base")
origin_at "$base" "$plain"
run_promote
assert_status 1
assert_output 'is not a release commit'
assert_main "$base"
end

begin 'promotes a release commit that is not the latest commit of staging'
origin_at "$base" "$feature"
run_promote "$second"
assert_status 0
assert_main "$second"
end

begin 'promotes an urgent fix once its release is prepared'
fix=$(commit 1.0.0 'fix(feed): keep the order of the feed' -p "$base")
fix_release=$(commit 1.0.1 'chore(release): v1.0.1' -p "$fix")
origin_at "$base" "$fix"
run_promote
assert_status 1
assert_output 'is not a release commit'
assert_main "$base"
origin_at "$base" "$fix_release"
run_promote
assert_status 0
assert_output 'Promoting the version 1.0.1'
assert_output 'fix(feed): keep the order of the feed'
assert_main "$fix_release"
end

begin 'refuses a release whose version is tagged on another commit'
origin_at "$base" "$second"
git tag v1.2.0 "$first"
run_promote
assert_status 1
assert_output 'the version 1.2.0 is already released'
assert_output 'scripts/release.sh'
assert_main "$base"
end

begin 'reads the version tags of origin'
origin_at "$base" "$second"
git --git-dir="$origin" tag v1.2.0 "$first"
run_promote
assert_status 1
assert_output 'the version 1.2.0 is already released'
assert_main "$base"
end

begin 'promotes a release whose tag is already on its commit, and ignores the other tags'
origin_at "$base" "$second"
git --git-dir="$origin" tag v1.2.0 "$second"
git --git-dir="$origin" tag v1.1.0 "$first"
git --git-dir="$origin" tag sdk-v1.2.0 "$first"
run_promote
assert_status 0
assert_main "$second"
end

begin 'exits 2 on a local version tag that differs from the one of origin'
origin_at "$base" "$second"
git --git-dir="$origin" tag v1.1.0 "$first"
git tag v1.1.0 "$base"
run_promote
assert_status 2
assert_output 'cannot fetch staging, main and the version tags'
assert_main "$base"
end

begin 'exits 2 on a malformed VERSION file'
malformed=$(commit 1.2 'chore(release): v1.2' -p "$second")
origin_at "$base" "$malformed"
run_promote
assert_status 2
assert_output 'does not hold a version X.Y.Z'
assert_main "$base"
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
assert_output 'cannot fetch staging, main and the version tags'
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
