#!/usr/bin/env sh
# Tests scripts/release-notes.sh against a throwaway changelog.
#
#   scripts/release-notes-test.sh
set -eu

script_dir=$(cd "$(dirname "$0")" && pwd)
script="$script_dir/release-notes.sh"

workspace=$(mktemp -d)
trap 'rm -rf "$workspace"' EXIT
trap 'exit 1' HUP INT TERM

changelog="$workspace/CHANGELOG.md"
cat >"$changelog" <<'CHANGELOG'
# Changelog

Changes, the latest version first.

## [1.0.0] - 2026-03-04

### Breaking Changes

- **api:** remove the legacy feed route

  use GET /api/v1/feed

### Features

- **quiz:** rename a quiz

## [0.22.10] - 2026-03-01

### Bug Fixes

- **feed:** keep the order of the feed

## [0.22.1] - 2026-02-20

Maintenance release: no feature, fix or breaking change.

## [0.22.0] - 2026-02-10

### Features

- **migrate:** roll back the last schema change sets

## Earlier versions

The versions of the SDK up to 0.21.0 are in [sdk/CHANGELOG.md](sdk/CHANGELOG.md).
CHANGELOG

total=0
failures=0
status=0
output=''

run_notes() {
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

begin 'prints the first section, without its heading'
run_notes 1.0.0 "$changelog"
assert_status 0
assert_output_is '### Breaking Changes

- **api:** remove the legacy feed route

  use GET /api/v1/feed

### Features

- **quiz:** rename a quiz'
end

begin 'prints a section in the middle'
run_notes 0.22.1 "$changelog"
assert_status 0
assert_output_is 'Maintenance release: no feature, fix or breaking change.'
end

begin 'does not mistake a version for a longer one'
run_notes 0.22.10 "$changelog"
assert_status 0
assert_output_is '### Bug Fixes

- **feed:** keep the order of the feed'
end

begin 'prints the last section, without the part about the earlier versions'
run_notes 0.22.0 "$changelog"
assert_status 0
assert_output_is '### Features

- **migrate:** roll back the last schema change sets'
end

begin 'starts and ends the notes without an empty line'
sh "$script" 0.22.0 "$changelog" >"$workspace/notes"
[ "$(sed -n '1p' "$workspace/notes")" = '### Features' ] || fail 'the first line is not the first line of the section'
[ "$(wc -l <"$workspace/notes" | tr -d ' ')" -eq 3 ] || fail 'the notes do not hold 3 lines'
end

begin 'reads the changelog of the repository by default'
run_notes 0.0.0
assert_status 1
assert_output 'no section for the version 0.0.0'
end

begin 'exits 1 on a version without a section'
run_notes 0.23.0 "$changelog"
assert_status 1
assert_output 'no section for the version 0.23.0'
end

begin 'exits 2 on a value that is not a version'
for value in v1.0.0 1.0 '1.0.0; id' '' '.*'; do
  run_notes "$value" "$changelog"
  assert_status 2
  assert_output 'is not a version X.Y.Z'
done
end

begin 'exits 2 on a changelog that cannot be read'
run_notes 1.0.0 "$workspace/missing.md"
assert_status 2
assert_output 'cannot read the changelog'
end

begin 'exits 2 without a version'
run_notes
assert_status 2
assert_output 'expected a version'
end

if [ "$failures" -gt 0 ]; then
  printf '\n%s of %s cases failed\n' "$failures" "$total"
  exit 1
fi
printf '%s cases passed\n' "$total"
