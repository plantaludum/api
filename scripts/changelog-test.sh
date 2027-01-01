#!/usr/bin/env sh
# Tests cliff.toml: the changelog and the next version that git-cliff computes from throwaway
# histories.
#
#   scripts/changelog-test.sh
set -eu

script_dir=$(cd "$(dirname "$0")" && pwd)
git_cliff="$script_dir/git-cliff.sh"
configuration="$script_dir/../cliff.toml"

workspace=$(mktemp -d)
trap 'rm -rf "$workspace"' EXIT
trap 'exit 1' HUP INT TERM

# A git hook exports these variables. They would redirect the commands below to the real repository.
unset GIT_DIR GIT_WORK_TREE GIT_INDEX_FILE GIT_PREFIX
export GIT_CONFIG_NOSYSTEM=1 GIT_CONFIG_GLOBAL=/dev/null
export GIT_AUTHOR_NAME=test GIT_AUTHOR_EMAIL=test@example.org
export GIT_COMMITTER_NAME=test GIT_COMMITTER_EMAIL=test@example.org

histories=0

# Adds a commit dated <date> to the current history. The dates are in the past, so that a date
# taken from the clock would show.
add() {
  GIT_AUTHOR_DATE=$1 GIT_COMMITTER_DATE=$1 git commit -q --allow-empty -m "$2" ${3+-m "$3"}
}

# Starts a new repository that holds the history before the first shared version: commits with
# the scopes of that time, the last SDK tags and the starting tag.
old_history() {
  histories=$((histories + 1))
  git init -q "$workspace/history-$histories"
  cd "$workspace/history-$histories"
  cp "$configuration" cliff.toml
  add 2026-01-05T10:00:00Z 'feat(010): add the feed of that time'
  git tag sdk-v0.3.0
  add 2026-01-06T10:00:00Z 'fix(exp-05): repair an experiment'
  add 2026-01-07T10:00:00Z 'refactor(REF-01)!: move the modules'
  add 2026-01-08T10:00:00Z 'docs(spec-kit): describe the specs'
  git tag sdk-v0.21.0
  git tag v0.21.0
}

# Starts a new repository whose last version is 0.22.0.
released_history() {
  old_history
  add 2026-02-10T10:00:00Z 'feat(migrate): roll back the last schema change sets'
  add 2026-02-11T10:00:00Z 'chore(release): v0.22.0'
  git tag v0.22.0
}

total=0
failures=0
status=0
output=''

# The messages of git-cliff go to the standard error. They are kept only for a failure.
run_cliff() {
  status=0
  output=$(sh "$git_cliff" "$@" 2>"$workspace/stderr") || status=$?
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

assert_output_is() {
  [ "$status" -eq 0 ] || fail "exit code $status, expected 0"
  [ "$output" = "$1" ] || fail "the output is not: $1"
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

assert_next_version() {
  run_cliff --bumped-version
  assert_output_is "v$1"
}

# The backquotes are the ones of the generated file, not a command.
# shellcheck disable=SC2016
header='# Changelog

Changes of the Plantaludum API and of its Kotlin SDK, which share one version, the latest
version first. This file is generated from the commit messages by `scripts/release.sh`: never
edit it by hand (docs/deployment/releases.md).'
footer='## Earlier versions

The versions of the SDK up to 0.21.0 are in [sdk/CHANGELOG.md](sdk/CHANGELOG.md).'
first_section='## [0.22.0] - 2026-02-10

### Features

- **migrate:** roll back the last schema change sets'

# Version computed from the commits

begin 'first release: a feat after the starting tag gives 0.22.0'
old_history
add 2026-02-10T10:00:00Z 'feat(migrate): roll back the last schema change sets'
add 2026-02-10T11:00:00Z 'docs(deploy): document the branches'
assert_next_version 0.22.0
end

begin 'a feat raises the minor number'
released_history
add 2026-03-01T10:00:00Z 'fix(feed): keep the order of the feed'
add 2026-03-02T10:00:00Z 'feat(quiz): rename a quiz'
assert_next_version 0.23.0
end

begin 'fix commits only raise the patch number'
released_history
add 2026-03-01T10:00:00Z 'fix(feed): keep the order of the feed'
add 2026-03-02T10:00:00Z 'fix: answer 404 on an unknown quiz'
assert_next_version 0.22.1
end

begin 'a breaking change marked with ! raises the minor number of a 0.x version'
released_history
add 2026-03-01T10:00:00Z 'feat(quiz): rename a quiz'
add 2026-03-02T10:00:00Z 'feat(api)!: remove the legacy feed route'
assert_next_version 0.23.0
end

begin 'a breaking change in a footer raises the minor number of a 0.x version'
released_history
add 2026-03-01T10:00:00Z 'fix(feed): keep the order of the feed' 'The order was lost on the second page.

BREAKING CHANGE: the feed is ordered by date'
assert_next_version 0.23.0
end

begin 'a breaking change raises the major number from 1.0.0 on'
released_history
add 2026-03-01T10:00:00Z 'chore(release): v1.0.0'
git tag v1.0.0
add 2026-03-02T10:00:00Z 'fix(api)!: remove the legacy feed route'
assert_next_version 2.0.0
end

begin 'docs, build and ci commits only raise the patch number'
released_history
add 2026-03-01T10:00:00Z 'docs: describe the releases'
add 2026-03-02T10:00:00Z 'build(deploy): pin an image'
add 2026-03-03T10:00:00Z 'ci: lint the scripts'
assert_next_version 0.22.1
end

begin 'a release commit that was not promoted does not count as a version'
released_history
add 2026-03-01T10:00:00Z 'fix(feed): keep the order of the feed'
add 2026-03-02T10:00:00Z 'chore(release): v0.22.1'
add 2026-03-03T10:00:00Z 'feat(quiz): rename a quiz'
assert_next_version 0.23.0
end

# Changelog generated from the commits

begin 'lists features, fixes, performance improvements and reverts, with the scope'
released_history
add 2026-03-01T10:00:00Z 'feat(quiz): rename a quiz'
add 2026-03-02T10:00:00Z 'fix(feed): keep the order of the feed'
add 2026-03-03T10:00:00Z 'perf(taxon): search the names with an index'
add 2026-03-04T10:00:00Z 'revert: feat(quiz): rename a quiz'
add 2026-03-05T10:00:00Z 'feat: list the photo sources'
add 2026-03-06T10:00:00Z 'fix: answer 404 on an unknown quiz' 'A body does not appear.'
run_cliff --tag v0.23.0
assert_output_is "$header

## [0.23.0] - 2026-03-06

### Features

- **quiz:** rename a quiz
- list the photo sources

### Bug Fixes

- **feed:** keep the order of the feed
- answer 404 on an unknown quiz

### Performance Improvements

- **taxon:** search the names with an index

### Reverts

- feat(quiz): rename a quiz

$first_section

$footer"
end

begin 'leaves out the other types and the release commits'
released_history
add 2026-03-01T10:00:00Z 'docs: describe the releases'
add 2026-03-02T10:00:00Z 'test(quiz): cover the rename'
add 2026-03-03T10:00:00Z 'chore: update the dependencies'
add 2026-03-04T10:00:00Z 'refactor(feed): split the query'
add 2026-03-05T10:00:00Z 'build(deploy): pin an image'
add 2026-03-06T10:00:00Z 'ci: lint the scripts'
add 2026-03-07T10:00:00Z 'style: format the code'
add 2026-03-08T10:00:00Z 'fix(feed): keep the order of the feed'
add 2026-03-09T10:00:00Z 'chore(release): v0.22.1'
run_cliff --tag v0.22.1
assert_output_is "$header

## [0.22.1] - 2026-03-08

### Bug Fixes

- **feed:** keep the order of the feed

$first_section

$footer"
end

begin 'writes a section for a release without a listed commit'
released_history
add 2026-03-01T10:00:00Z 'docs: describe the releases'
run_cliff --tag v0.22.1
assert_output_is "$header

## [0.22.1] - 2026-03-01

Maintenance release: no feature, fix or breaking change.

$first_section

$footer"
end

# Breaking changes set apart

begin 'sets the breaking changes apart, whatever the type, with the text of the footer'
released_history
add 2026-03-01T10:00:00Z 'feat(quiz): rename a quiz'
add 2026-03-02T10:00:00Z 'feat(api)!: remove the legacy feed route' 'The route was replaced in 0.20.0.

BREAKING CHANGE: use GET /api/v1/feed'
add 2026-03-03T10:00:00Z 'refactor(quiz)!: drop the legacy quiz type'
add 2026-03-04T10:00:00Z 'fix: order the feed' 'BREAKING CHANGE: the feed is ordered by date,
the latest first'
run_cliff --tag v1.0.0
assert_output_is "$header

## [1.0.0] - 2026-03-04

### Breaking Changes

- **api:** remove the legacy feed route

  use GET /api/v1/feed

- **quiz:** drop the legacy quiz type
- order the feed

  the feed is ordered by date,
  the latest first

### Features

- **quiz:** rename a quiz

$first_section

$footer"
end

# Changelog that starts after the last SDK release

begin 'lists no commit and no scope of the history before the starting tag'
old_history
add 2026-02-10T10:00:00Z 'feat(migrate): roll back the last schema change sets'
run_cliff --tag v0.22.0
assert_output_is "$header

$first_section

$footer"
for scope in 010 exp-05 REF-01 spec-kit 0.21.0\]; do
  assert_no_output "$scope"
done
end

begin 'prints the header and the link to the SDK changelog before the first release'
old_history
run_cliff
assert_output_is "$header

$footer"
end

# Reproducible changelog

begin 'gives identical bytes when generated twice'
released_history
add 2026-03-01T10:00:00Z 'feat(quiz): rename a quiz'
sh "$git_cliff" --tag v0.23.0 >"$workspace/once" 2>/dev/null
sh "$git_cliff" --tag v0.23.0 >"$workspace/twice" 2>/dev/null
[ -s "$workspace/once" ] || fail 'the changelog is empty'
cmp -s "$workspace/once" "$workspace/twice" || fail 'the two generations differ'
end

# The commits are weeks old and the tags are created now: a date read from the clock or from a
# tag would change the section.
begin 'gives the same section before the tag of the release exists and after'
released_history
add 2026-03-01T10:00:00Z 'feat(quiz): rename a quiz'
add 2026-03-02T22:30:00-03:00 'fix(feed): keep the order of the feed'
add 2026-03-04T10:00:00Z 'chore(release): v0.23.0'
sh "$git_cliff" --tag v0.23.0 >"$workspace/before" 2>/dev/null
grep -Fqx '## [0.23.0] - 2026-03-03' "$workspace/before" ||
  fail 'the date is not the committer date of the newest commit, in UTC'
git tag v0.23.0
sh "$git_cliff" >"$workspace/after" 2>/dev/null
cmp -s "$workspace/before" "$workspace/after" || fail 'a lightweight tag changed the changelog'
git tag -d v0.23.0 >/dev/null
GIT_COMMITTER_DATE=2026-06-01T10:00:00Z git tag -a -m 'v0.23.0' v0.23.0
sh "$git_cliff" >"$workspace/after" 2>/dev/null
cmp -s "$workspace/before" "$workspace/after" || fail 'an annotated tag changed the changelog'
add 2026-07-01T10:00:00Z 'fix: answer 404 on an unknown quiz'
sh "$git_cliff" --tag v0.23.1 >"$workspace/later" 2>/dev/null
sed -n '/^## \[0\.23\.0\]/,$p' "$workspace/before" >"$workspace/before-tail"
sed -n '/^## \[0\.23\.0\]/,$p' "$workspace/later" >"$workspace/later-tail"
cmp -s "$workspace/before-tail" "$workspace/later-tail" ||
  fail 'a later release changed the sections of the versions already released'
output=$(cat "$workspace/later")
end

if [ "$failures" -gt 0 ]; then
  printf '\n%s of %s cases failed\n' "$failures" "$total"
  exit 1
fi
printf '%s cases passed\n' "$total"
