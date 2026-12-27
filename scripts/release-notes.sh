#!/usr/bin/env sh
# Prints the notes of a version: its section of the changelog, without the heading
# (docs/deployment/releases.md).
#
#   scripts/release-notes.sh <version> [<changelog>]    default: the CHANGELOG.md of the repository
#
# Exit codes: 0 the notes were printed, 1 the changelog has no section for the version,
# 2 the script could not run.
set -eu

# The result must not depend on the locale: in the C locale, grep matches bytes.
LC_ALL=C
export LC_ALL

cannot_run() {
  printf 'release-notes: %s\n' "$1" >&2
  exit 2
}

[ "$#" -ge 1 ] && [ "$#" -le 2 ] || cannot_run 'expected a version and at most one changelog'
version=$1
changelog=${2-$(dirname "$0")/../CHANGELOG.md}

# A grep failure must not read as "no match", so it stops the script.
grep_status=0
printf '%s\n' "$version" | grep -Eqx -e '(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)' ||
  grep_status=$?
[ "$grep_status" -le 1 ] || cannot_run "grep failed with the exit code $grep_status"
[ "$grep_status" -eq 0 ] || cannot_run "'$version' is not a version X.Y.Z"
[ -f "$changelog" ] && [ -r "$changelog" ] || cannot_run "cannot read the changelog '$changelog'"

# A section starts at its heading and ends before the next heading of the same level. The empty
# lines at both ends are left out. The exit code 3 is not one of awk: it means "no section".
awk_status=0
awk -v heading="## [$version]" '
  index($0, heading) == 1 { found = 1; inside = 1; next }
  /^## / { inside = 0 }
  !inside { next }
  /^[ \t]*$/ { if (started) pending = pending "\n"; next }
  { printf "%s%s\n", pending, $0; pending = ""; started = 1 }
  END { if (!found) exit 3 }
' "$changelog" || awk_status=$?

case $awk_status in
  0) ;;
  3)
    printf 'release-notes: the changelog has no section for the version %s\n' "$version" >&2
    exit 1
    ;;
  *) cannot_run "awk failed with the exit code $awk_status" ;;
esac
