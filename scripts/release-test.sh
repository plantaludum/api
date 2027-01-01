#!/usr/bin/env sh
# Tests scripts/release.sh against throwaway repositories, each with a bare repository that
# stands for origin.
#
#   scripts/release-test.sh
set -eu

script_dir=$(cd "$(dirname "$0")" && pwd)
script="$script_dir/release.sh"

workspace=$(mktemp -d)
trap 'rm -rf "$workspace"' EXIT
trap 'exit 1' HUP INT TERM

# A git hook exports these variables. They would redirect the commands below to the real repository.
unset GIT_DIR GIT_WORK_TREE GIT_INDEX_FILE GIT_PREFIX
export GIT_CONFIG_NOSYSTEM=1 GIT_CONFIG_GLOBAL=/dev/null
export GIT_AUTHOR_NAME=test GIT_AUTHOR_EMAIL=test@example.org
export GIT_COMMITTER_NAME=test GIT_COMMITTER_EMAIL=test@example.org

fixtures=0
origin=''

# Adds a commit dated <date> that changes one file other than the changelog and the version.
add() {
  printf '%s\n' "$2" >>history.txt
  git add history.txt
  GIT_AUTHOR_DATE=$1 GIT_COMMITTER_DATE=$1 git commit -q -m "$2"
}

publish() {
  git push -q origin HEAD:refs/heads/staging
}

# Starts a new origin and a clone of it. main and staging are at the commit of the starting
# tag v0.21.0, and the clone is on staging.
fixture() {
  fixtures=$((fixtures + 1))
  origin="$workspace/origin-$fixtures.git"
  git init -q --bare "$origin"
  git init -q -b staging "$workspace/clone-$fixtures"
  cd "$workspace/clone-$fixtures"
  git remote add origin "$origin"
  cp "$script_dir/../cliff.toml" cliff.toml
  printf '0.21.0\n' >VERSION
  printf 'Not generated yet.\n' >CHANGELOG.md
  git add cliff.toml VERSION CHANGELOG.md
  GIT_AUTHOR_DATE=2026-01-05T10:00:00Z GIT_COMMITTER_DATE=2026-01-05T10:00:00Z \
    git commit -q -m 'feat(010): add the feed of that time'
  git tag v0.21.0
  git push -q origin HEAD:refs/heads/main HEAD:refs/heads/staging v0.21.0
  git fetch -q origin
}

# A fixture with two commits to release on staging.
fixture_to_release() {
  fixture
  add 2026-02-10T10:00:00Z 'feat(quiz): rename a quiz'
  add 2026-02-11T10:00:00Z 'fix(feed): keep the order of the feed'
  publish
}

origin_ref() {
  git --git-dir="$origin" rev-parse --verify --quiet "$1" || printf 'none'
}

origin_tags() {
  git --git-dir="$origin" tag --list | tr '\n' ' '
}

total=0
failures=0
status=0
output=''

run_release() {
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

assert_no_output() {
  case $output in
    *"$1"*) fail "the output holds: $1" ;;
  esac
}

assert_file() {
  [ "$(cat "$1")" = "$2" ] || fail "$1 does not hold: $2"
}

# Checks that nothing changed since <commit> was the head of the clone and of staging.
assert_untouched() {
  [ "$(git rev-parse HEAD)" = "$1" ] || fail "HEAD moved to $(git rev-parse HEAD)"
  [ "$(origin_ref refs/heads/staging)" = "$1" ] || fail "origin staging moved to $(origin_ref refs/heads/staging)"
  [ -z "$(git status --porcelain)" ] || fail "the working tree changed: $(git status --porcelain)"
  [ "$(origin_tags)" = 'v0.21.0 ' ] || fail "origin has the tags: $(origin_tags)"
}

section_0_22_0='## [0.22.0] - 2026-02-11

### Features

- **quiz:** rename a quiz

### Bug Fixes

- **feed:** keep the order of the feed'

begin 'writes one release commit on staging, with the changelog and the version'
fixture_to_release
before=$(git rev-parse HEAD)
main=$(origin_ref refs/heads/main)
run_release
assert_status 0
assert_output 'Version 0.22.0, after 0.21.0'
assert_output "$section_0_22_0"
release=$(git rev-parse HEAD)
[ "$(git rev-parse HEAD^)" = "$before" ] || fail 'the release commit is not one commit after the released one'
[ "$(origin_ref refs/heads/staging)" = "$release" ] || fail 'origin staging is not at the release commit'
[ "$(git log -1 --format=%s)" = 'chore(release): v0.22.0' ] || fail "the subject is: $(git log -1 --format=%s)"
[ "$(git diff --name-only HEAD^ HEAD | tr '\n' ' ')" = 'CHANGELOG.md VERSION ' ] ||
  fail "the commit changes: $(git diff --name-only HEAD^ HEAD | tr '\n' ' ')"
assert_file VERSION '0.22.0'
case $(cat CHANGELOG.md) in
  *"$section_0_22_0"*) ;;
  *) fail 'CHANGELOG.md does not hold the section of 0.22.0' ;;
esac
[ -z "$(git status --porcelain)" ] || fail 'the working tree is not clean'
[ "$(origin_ref refs/heads/main)" = "$main" ] || fail 'origin main moved'
[ "$(origin_tags)" = 'v0.21.0 ' ] || fail "origin has the tags: $(origin_tags)"
[ "$(git tag --list | tr '\n' ' ')" = 'v0.21.0 ' ] || fail 'a local tag was created'
[ "$(sh "$script_dir/version.sh")" = '0.22.0' ] || fail 'the commit is not read as the release commit of 0.22.0'
sh "$script_dir/check-commits.sh" "$before..$release" >/dev/null || fail 'the subject does not pass the commit check'
end

begin 'refuses right after a release commit: nothing to release'
before=$(git rev-parse HEAD)
run_release
assert_status 1
assert_output 'nothing to release: HEAD is already the release commit of 0.22.0'
[ "$(git rev-parse HEAD)" = "$before" ] || fail 'a commit was created'
end

begin 'refuses right after a published release: nothing to release'
git tag v0.22.0
git push -q origin v0.22.0
run_release
assert_status 1
assert_output 'nothing to release: no commit was added since v0.22.0'
[ "$(git rev-parse HEAD)" = "$before" ] || fail 'a commit was created'
end

begin 'computes the next release from the tag of the last one'
add 2026-03-01T10:00:00Z 'fix: answer 404 on an unknown quiz'
publish
run_release
assert_status 0
assert_output 'Version 0.22.1, after 0.22.0'
assert_file VERSION '0.22.1'
case $(cat CHANGELOG.md) in
  *'## [0.22.1] - 2026-03-01'*"$section_0_22_0"*) ;;
  *) fail 'CHANGELOG.md does not hold the section of 0.22.1 before the one of 0.22.0' ;;
esac
end

begin 'replaces the section of a release that was not promoted'
fixture_to_release
run_release
assert_status 0
add 2026-02-12T10:00:00Z 'fix: answer 404 on an unknown quiz'
publish
run_release
assert_status 0
assert_output 'Version 0.22.0, after 0.21.0'
[ "$(grep -c '^## \[0\.22\.0\]' CHANGELOG.md)" -eq 1 ] || fail 'CHANGELOG.md does not hold one section of 0.22.0'
[ "$(grep -c '^## \[' CHANGELOG.md)" -eq 1 ] || fail 'CHANGELOG.md holds more than one version'
grep -Fqx '## [0.22.0] - 2026-02-12' CHANGELOG.md || fail 'the section does not have the date of the newest commit'
grep -Fqx -e '- answer 404 on an unknown quiz' CHANGELOG.md || fail 'the section does not hold the new commit'
grep -q 'chore' CHANGELOG.md && fail 'a release commit is in the changelog'
[ "$(git diff --name-only HEAD^ HEAD | tr '\n' ' ')" = 'CHANGELOG.md ' ] ||
  fail "the second release commit changes: $(git diff --name-only HEAD^ HEAD | tr '\n' ' ')"
[ "$(sh "$script_dir/version.sh")" = '0.22.0' ] || fail 'the commit is not read as the release commit of 0.22.0'
end

begin 'raises the version when the new commits ask for it'
fixture
add 2026-02-10T10:00:00Z 'fix(feed): keep the order of the feed'
publish
run_release
assert_status 0
assert_output 'Version 0.21.1, after 0.21.0'
add 2026-02-13T10:00:00Z 'feat(api)!: remove the legacy feed route'
publish
run_release
assert_status 0
assert_output 'Version 0.22.0, after 0.21.0'
assert_file VERSION '0.22.0'
[ "$(grep -c '^## \[' CHANGELOG.md)" -eq 1 ] || fail 'CHANGELOG.md holds more than one version'
end

begin 'previews with --dry-run and changes nothing'
fixture_to_release
before=$(git rev-parse HEAD)
run_release --dry-run
assert_status 0
assert_output 'Version 0.22.0, after 0.21.0'
assert_output "$section_0_22_0"
assert_output 'Dry run: nothing was written'
assert_no_output 'Earlier versions'
assert_untouched "$before"
assert_file VERSION '0.21.0'
end

begin 'reads a version tag that only origin has'
git tag v0.21.1 HEAD^
git push -q origin v0.21.1
git tag -d v0.21.1 >/dev/null
run_release --dry-run
assert_status 0
assert_output 'Version 0.21.2, after 0.21.1'
assert_no_output 'rename a quiz'
end

begin 'refuses uncommitted changes and leaves them'
fixture_to_release
before=$(git rev-parse HEAD)
printf 'local change\n' >>history.txt
run_release
assert_status 1
assert_output 'uncommitted changes'
[ "$(git status --porcelain)" = ' M history.txt' ] || fail "the working tree is: $(git status --porcelain)"
[ "$(tail -n 1 history.txt)" = 'local change' ] || fail 'the local change was lost'
git checkout -q -- history.txt
assert_untouched "$before"
end

begin 'refuses staged changes and leaves them'
printf 'staged change\n' >>history.txt
git add history.txt
run_release --dry-run
assert_status 1
assert_output 'uncommitted changes'
[ "$(git status --porcelain)" = 'M  history.txt' ] || fail "the working tree is: $(git status --porcelain)"
git reset -q --hard
end

begin 'refuses a local branch that is behind staging'
fixture_to_release
before=$(git rev-parse HEAD)
git reset -q --hard HEAD^
run_release
assert_status 1
assert_output 'is not the latest commit of staging'
[ "$(git rev-parse HEAD)" = "$(git rev-parse "$before^")" ] || fail 'HEAD moved'
[ "$(origin_ref refs/heads/staging)" = "$before" ] || fail 'origin staging moved'
end

begin 'refuses a local commit that staging does not hold'
git reset -q --hard "$before"
add 2026-02-12T10:00:00Z 'feat: not pushed'
local_head=$(git rev-parse HEAD)
run_release
assert_status 1
assert_output 'is not the latest commit of staging'
[ "$(git rev-parse HEAD)" = "$local_head" ] || fail 'HEAD moved'
[ "$(origin_ref refs/heads/staging)" = "$before" ] || fail 'origin staging moved'
end

begin 'reads the state of origin, not the one of an earlier fetch'
fixture_to_release
git clone -q "$origin" "$workspace/other" -b staging
(
  cd "$workspace/other"
  add 2026-02-12T10:00:00Z 'feat: pushed by someone else'
  publish
)
before=$(git rev-parse HEAD)
run_release
assert_status 1
assert_output 'is not the latest commit of staging'
[ "$(git rev-parse HEAD)" = "$before" ] || fail 'HEAD moved'
end

begin 'refuses a history without a version tag'
fixture_to_release
before=$(git rev-parse HEAD)
git tag -d v0.21.0 >/dev/null
git --git-dir="$origin" tag -d v0.21.0 >/dev/null
run_release
assert_status 1
assert_output 'the starting tag is missing'
[ "$(git rev-parse HEAD)" = "$before" ] || fail 'HEAD moved'
[ "$(origin_ref refs/heads/staging)" = "$before" ] || fail 'origin staging moved'
end

begin 'goes back to the starting state when origin refuses the push'
fixture_to_release
before=$(git rev-parse HEAD)
printf '#!/bin/sh\necho "refused by the test" >&2\nexit 1\n' >"$origin/hooks/pre-receive"
chmod +x "$origin/hooks/pre-receive"
run_release
assert_status 1
assert_output 'refused by the test'
assert_output 'Nothing was released'
assert_untouched "$before"
assert_file VERSION '0.21.0'
end

begin 'exits 2 on a local version tag that differs from the one of origin'
fixture_to_release
before=$(git rev-parse HEAD)
git tag -f v0.21.0 HEAD >/dev/null
run_release
assert_status 2
assert_output 'cannot fetch staging and the version tags'
[ "$(git rev-parse HEAD)" = "$before" ] || fail 'HEAD moved'
[ "$(origin_ref refs/heads/staging)" = "$before" ] || fail 'origin staging moved'
end

begin 'exits 2 on an unknown option'
run_release --force
assert_status 2
assert_output "unknown option '--force'"
end

begin 'exits 2 on two options'
run_release --dry-run --dry-run
assert_status 2
assert_output 'at most one option'
end

begin 'exits 2 when origin has no staging branch'
fixture_to_release
git --git-dir="$origin" update-ref -d refs/heads/staging
run_release
assert_status 2
assert_output 'cannot fetch staging'
end

begin 'exits 2 outside a repository'
mkdir "$workspace/plain"
cd "$workspace/plain"
GIT_CEILING_DIRECTORIES=$workspace
export GIT_CEILING_DIRECTORIES
run_release
assert_status 2
assert_output 'not in the working tree of a git repository'
end

if [ "$failures" -gt 0 ]; then
  printf '\n%s of %s cases failed\n' "$failures" "$total"
  exit 1
fi
printf '%s cases passed\n' "$total"
