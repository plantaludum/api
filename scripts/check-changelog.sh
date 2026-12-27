#!/usr/bin/env sh
# Checks that CHANGELOG.md and VERSION are only ever written by scripts/release.sh
# (docs/deployment/continuous-integration.md).
#
#   scripts/check-changelog.sh [<from>..<to>]    default: origin/staging..HEAD
#
# In the commits of the range:
#   - a commit that changes CHANGELOG.md or VERSION is a release commit, or the commit that
#     creates the file;
#   - at a release commit, CHANGELOG.md is byte for byte the changelog that git-cliff generates
#     for that commit.
#
# Exit codes: 0 every commit conforms, 1 at least one commit is rejected, 2 the check could not run.
set -eu

# The result must not depend on the locale: in the C locale, grep matches bytes.
LC_ALL=C
export LC_ALL

documentation='docs/deployment/releases.md'
scripts=$(cd "$(dirname "$0")" && pwd)

nl='
'
tab=$(printf '\t')

cannot_run() {
  printf 'check-changelog: %s\n' "$1" >&2
  exit 2
}

resolve() {
  git rev-parse --verify --quiet --end-of-options "$1^{commit}" ||
    cannot_run "cannot resolve '$1' to a commit"
}

add_reason() {
  reasons="$reasons    - $1$nl"
}

[ "$#" -le 1 ] || cannot_run 'expected at most one range'
range=${1-origin/staging..HEAD}
case $range in
  -*) cannot_run "unknown option '$range'" ;;
  # git reads a missing side as HEAD, which would turn an unset variable into an empty range.
  *...* | ..* | *..) cannot_run "'$range' is not a range: expected <from>..<to>" ;;
  *..*) ;;
  *) cannot_run "'$range' is not a range: expected <from>..<to>" ;;
esac

shallow=$(git rev-parse --is-shallow-repository 2>/dev/null) || cannot_run 'not in a git repository'
# git-cliff reads the whole history: a shallow clone would generate another changelog.
[ "$shallow" = false ] || cannot_run 'the clone is shallow: run git fetch --unshallow'

from=$(resolve "${range%%..*}")
to=$(resolve "${range#*..}")
commits=$(git rev-list --reverse "$from..$to") || cannot_run "cannot list the commits of $range"

work=$(mktemp -d) || cannot_run 'cannot create a temporary directory'
tree="$work/tree"
remove_tree() {
  [ ! -e "$tree" ] || git worktree remove --force "$tree" >/dev/null 2>&1 || true
}
trap 'remove_tree; rm -rf "$work"' EXIT
trap 'exit 2' HUP INT TERM

# Prints the changelog that git-cliff generates for the release commit $1 of the version $2.
# git-cliff runs in a working tree of that commit, so with the cliff.toml of that commit.
generate() {
  remove_tree
  git worktree add --quiet --detach "$tree" "$1" >/dev/null 2>"$work/messages" || {
    cat "$work/messages" >&2
    cannot_run "cannot check out the commit $1"
  }
  (cd "$tree" && "$scripts/git-cliff.sh" --tag "v$2" 2>"$work/messages") || {
    cat "$work/messages" >&2
    cannot_run "git-cliff could not generate the changelog of the commit $1"
  }
}

# Sets `reasons` for the commit $1.
examine() {
  reasons=''

  release_status=0
  "$scripts/version.sh" --is-release "$1" 2>/dev/null || release_status=$?

  # The first parent is the history of the branch. A commit without a parent adds every file.
  if parent=$(git rev-parse --verify --quiet "$1^1^{commit}"); then
    changed=$(git diff --name-status --no-renames "$parent" "$1" -- CHANGELOG.md VERSION)
  else
    changed=$(git diff-tree --root --no-commit-id --name-status --no-renames -r "$1" -- CHANGELOG.md VERSION)
  fi || cannot_run "cannot read the changes of the commit $1"

  if [ "$release_status" -ne 0 ]; then
    for file in CHANGELOG.md VERSION; do
      case "$nl$changed$nl" in
        *"${nl}A$tab$file$nl"*) ;;
        *"$tab$file$nl"*)
          if [ "$file" = CHANGELOG.md ]; then
            add_reason 'CHANGELOG.md is changed by hand, so it differs from the generated changelog: only scripts/release.sh writes it'
          else
            add_reason 'VERSION is changed by hand: only scripts/release.sh writes it'
          fi
          ;;
      esac
    done
    return 0
  fi

  version=$("$scripts/version.sh" "$1") || cannot_run "cannot read the version of the commit $1"
  generate "$1" "$version" >"$work/generated"
  git cat-file blob "$1:CHANGELOG.md" >"$work/committed" 2>/dev/null || : >"$work/committed"
  if ! cmp -s "$work/generated" "$work/committed"; then
    add_reason "CHANGELOG.md differs from the changelog generated for the version $version:"
    difference=$(diff "$work/committed" "$work/generated" | sed -e 's/^</committed </' -e 's/^>/generated >/' -e 's/^/        /' | head -n 20) || true
    reasons="$reasons$difference$nl"
  fi
}

checked=0
rejected=0
for commit in $commits; do
  examine "$commit"
  checked=$((checked + 1))
  if [ -n "$reasons" ]; then
    rejected=$((rejected + 1))
    printf '%s\n%s\n' "$(git -c log.showSignature=false log -1 --format='%h  %s' "$commit")" "$reasons"
  fi
done

if [ "$checked" -eq 1 ]; then noun=commit; else noun=commits; fi

if [ "$rejected" -gt 0 ]; then
  printf '%s of %s %s rejected.\n\n' "$rejected" "$checked" "$noun"
  printf 'CHANGELOG.md and VERSION are generated: scripts/release.sh writes them in a release commit.\n'
  printf 'How to fix: restore the two files, then prepare the release again (%s)\n' "$documentation"
  exit 1
fi

if [ "$checked" -eq 0 ]; then
  printf 'No commit to check in %s\n' "$range"
else
  printf '%s %s checked, the changelog and the version are the generated ones\n' "$checked" "$noun"
fi
