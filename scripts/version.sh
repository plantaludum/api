#!/usr/bin/env sh
# Prints the build version of a commit (docs/deployment/releases.md).
#
#   scripts/version.sh [<commit>]                 default: HEAD
#   scripts/version.sh --is-release [<commit>]    prints nothing
#
# A release commit has the subject `chore(release): vX.Y.Z` and a VERSION file that holds X.Y.Z.
# Its build version is X.Y.Z. Any other commit gets X.Y.Z+<7 first characters of the commit>,
# where X.Y.Z is the last released version, so that it is never read as a release.
#
# Exit codes: 0 the version was printed, 2 the script could not run.
# With --is-release: 0 a release commit, 1 another commit, 2 the script could not run.
set -eu

# The result must not depend on the locale: in the C locale, grep matches bytes.
LC_ALL=C
export LC_ALL

nl='
'

cannot_run() {
  printf 'version: %s\n' "$1" >&2
  exit 2
}

only_tell=0
if [ "${1-}" = --is-release ]; then
  only_tell=1
  shift
fi
[ "$#" -le 1 ] || cannot_run 'expected at most one commit'
target=${1-HEAD}
case $target in
  -*) cannot_run "unknown option '$target'" ;;
esac

git rev-parse --git-dir >/dev/null 2>&1 || cannot_run 'not in a git repository'
commit=$(git rev-parse --verify --quiet --end-of-options "$target^{commit}") ||
  cannot_run "cannot resolve '$target' to a commit"

# Read from the commit, not from the working tree: the version of a commit never depends on
# local changes.
version=$(git cat-file blob "$commit:VERSION" 2>/dev/null) ||
  cannot_run "the commit $commit has no VERSION file"
case $version in
  *"$nl"*) cannot_run "the VERSION file of $commit holds more than one line" ;;
esac
# A grep failure must not read as "no match", so it stops the script.
grep_status=0
printf '%s\n' "$version" | grep -Eqx -e '(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)' ||
  grep_status=$?
[ "$grep_status" -le 1 ] || cannot_run "grep failed with the exit code $grep_status"
[ "$grep_status" -eq 0 ] || cannot_run "the VERSION file of $commit does not hold a version X.Y.Z"

subject=$(git -c log.showSignature=false log -1 --format=%s "$commit") ||
  cannot_run "cannot read the commit $commit"

if [ "$subject" = "chore(release): v$version" ]; then
  [ "$only_tell" -eq 1 ] || printf '%s\n' "$version"
  exit 0
fi

[ "$only_tell" -eq 0 ] || exit 1
printf '%s+%s\n' "$version" "$(printf '%s' "$commit" | cut -c 1-7)"
