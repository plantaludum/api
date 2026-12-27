#!/usr/bin/env sh
# Tests scripts/check-changelog.sh against throwaway repositories, each with a bare repository
# that stands for origin. The release commits are written by scripts/release.sh.
#
#   scripts/check-changelog-test.sh
set -eu

script_dir=$(cd "$(dirname "$0")" && pwd)
script="$script_dir/check-changelog.sh"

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
base=''
created=''

# Commits the staged and the given changes with a date in the past.
commit() {
  GIT_AUTHOR_DATE=$1 GIT_COMMITTER_DATE=$1 git commit -q -m "$2"
}

# Adds a commit that changes one file other than the changelog and the version.
add() {
  printf '%s\n' "$2" >>history.txt
  git add history.txt
  commit "$1" "$2"
}

publish() {
  git push -q origin HEAD:refs/heads/staging
}

release() {
  sh "$script_dir/release.sh" >"$workspace/release.log" 2>&1 || {
    cat "$workspace/release.log"
    printf 'the fixture could not be released\n'
    exit 1
  }
}

# Starts a new origin and a clone of it, on staging:
#   base      the commit of the starting tag v0.21.0, without a changelog and without a version
#   created   the commit that creates CHANGELOG.md, VERSION and cliff.toml
# followed by a feature and a fix to release.
fixture() {
  fixtures=$((fixtures + 1))
  origin="$workspace/origin-$fixtures.git"
  git init -q --bare "$origin"
  git init -q -b staging "$workspace/clone-$fixtures"
  cd "$workspace/clone-$fixtures"
  git remote add origin "$origin"
  add 2026-01-05T10:00:00Z 'feat(010): add the feed of that time'
  base=$(git rev-parse HEAD)
  git tag v0.21.0
  cp "$script_dir/../cliff.toml" cliff.toml
  printf '0.21.0\n' >VERSION
  printf 'Not generated yet.\n' >CHANGELOG.md
  git add cliff.toml VERSION CHANGELOG.md
  commit 2026-01-06T10:00:00Z 'build: add the changelog and the version'
  created=$(git rev-parse HEAD)
  add 2026-02-10T10:00:00Z 'feat(quiz): rename a quiz'
  add 2026-02-11T10:00:00Z 'fix(feed): keep the order of the feed'
  git push -q origin "$base:refs/heads/main" HEAD:refs/heads/staging v0.21.0
  git fetch -q origin
}

total=0
failures=0
status=0
output=''

run_check() {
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
  [ "$(git worktree list 2>/dev/null | wc -l | tr -d ' ')" -le 1 ] || fail 'a working tree of the check was left behind'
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

begin 'accepts the commit that creates the changelog and the version'
fixture
run_check "$base..$created"
assert_status 0
assert_output '1 commit checked'
end

begin 'accepts commits that change neither file'
run_check "$created..HEAD"
assert_status 0
assert_output '2 commits checked'
end

begin 'accepts a release commit written by the release command'
before=$(git rev-parse HEAD)
release
run_check "$before..HEAD"
assert_status 0
assert_output '1 commit checked, the changelog and the version are the generated ones'
end

begin 'accepts a release commit in the middle of the range'
released=$(git rev-parse HEAD)
add 2026-02-12T10:00:00Z 'feat: list the photo sources'
run_check "$base..HEAD"
assert_status 0
assert_output '5 commits checked'
end

begin 'reads origin/staging..HEAD by default'
run_check
assert_status 0
assert_output '1 commit checked'
end

begin 'accepts the release commit again once its tag exists and later versions were released'
git tag v0.22.0 "$released"
git push -q origin v0.22.0
publish
release
git tag v0.23.0
run_check "$before..$released"
assert_status 0
assert_output '1 commit checked'
run_check "$base..HEAD"
assert_status 0
assert_output '6 commits checked'
end

begin 'rejects a hand edit of the changelog'
fixture
release
before=$(git rev-parse HEAD)
sed 's/rename a quiz/rename any quiz/' CHANGELOG.md >edited && mv edited CHANGELOG.md
git add CHANGELOG.md
commit 2026-02-12T10:00:00Z 'docs: reword the changelog'
run_check "$before..HEAD"
assert_status 1
assert_output 'docs: reword the changelog'
assert_output 'differs from the generated changelog'
assert_output '1 of 1 commit rejected'
assert_no_output 'VERSION is changed'
end

begin 'rejects a hand edit of the version'
before=$(git rev-parse HEAD)
printf '0.30.0\n' >VERSION
git add VERSION
commit 2026-02-13T10:00:00Z 'chore: raise the version'
run_check "$before..HEAD"
assert_status 1
assert_output 'VERSION is changed by hand'
assert_no_output 'CHANGELOG.md is changed'
end

begin 'rejects the removal of the two files and names both'
before=$(git rev-parse HEAD)
git rm -q CHANGELOG.md VERSION
commit 2026-02-14T10:00:00Z 'chore: remove the changelog'
run_check "$before..HEAD"
assert_status 1
assert_output 'CHANGELOG.md is changed by hand'
assert_output 'VERSION is changed by hand'
end

begin 'reports every rejected commit of the range'
run_check "$base..HEAD"
assert_status 1
assert_output '3 of 7 commits rejected'
end

begin 'rejects a release commit whose changelog was altered'
fixture
before=$(git rev-parse HEAD)
release
git reset -q --soft HEAD^
sed 's/rename a quiz/rename any quiz/' CHANGELOG.md >edited && mv edited CHANGELOG.md
git add CHANGELOG.md
commit 2026-02-12T10:00:00Z 'chore(release): v0.22.0'
run_check "$before..HEAD"
assert_status 1
assert_output 'chore(release): v0.22.0'
assert_output 'CHANGELOG.md differs from the changelog generated for the version 0.22.0'
assert_output 'committed < - **quiz:** rename any quiz'
assert_output 'generated > - **quiz:** rename a quiz'
end

begin 'rejects a release commit written by hand with another version'
git reset -q --hard "$before"
printf '0.30.0\n' >VERSION
git add VERSION
commit 2026-02-12T10:00:00Z 'chore(release): v0.30.0'
run_check "$before..HEAD"
assert_status 1
assert_output 'CHANGELOG.md differs from the changelog generated for the version 0.30.0'
end

begin 'exits 2 on a range that cannot be read'
run_check "missing..HEAD"
assert_status 2
assert_output "cannot resolve 'missing'"
run_check "$before..missing"
assert_status 2
assert_output "cannot resolve 'missing'"
end

begin 'exits 2 on a value that is not a range'
for value in HEAD "$before..." "..$before" "$before.." --force; do
  run_check "$value"
  assert_status 2
done
run_check "$before..HEAD" "$before..HEAD"
assert_status 2
assert_output 'at most one range'
end

begin 'exits 2 on a shallow clone'
git clone -q --depth 1 "file://$origin" "$workspace/shallow" -b staging
cd "$workspace/shallow"
run_check 'HEAD..HEAD'
assert_status 2
assert_output 'the clone is shallow'
end

begin 'exits 2 outside a repository'
mkdir "$workspace/plain"
cd "$workspace/plain"
GIT_CEILING_DIRECTORIES=$workspace
export GIT_CEILING_DIRECTORIES
run_check
assert_status 2
assert_output 'not in a git repository'
end

if [ "$failures" -gt 0 ]; then
  printf '\n%s of %s cases failed\n' "$failures" "$total"
  exit 1
fi
printf '%s cases passed\n' "$total"
