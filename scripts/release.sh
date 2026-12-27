#!/usr/bin/env sh
# Prepares a release on staging: computes the next version from the commits, generates
# CHANGELOG.md, and pushes one release commit that holds both (docs/deployment/releases.md).
#
#   scripts/release.sh [--dry-run]
#
# Run it on the latest commit of staging. With --dry-run, it prints the version and the section
# it would write, and writes nothing. It never pushes to main and never creates a tag: the
# promotion of the release commit publishes the version (scripts/promote.sh).
#
# Exit codes: 0 the release commit is on staging, or the preview was printed, 1 the release is
# refused and nothing changed, 2 the script could not run.
set -eu

# The result must not depend on the locale: in the C locale, grep matches bytes.
LC_ALL=C
export LC_ALL

documentation='docs/deployment/releases.md'
version_form='(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)'

cannot_run() {
  printf 'release: %s\n' "$1" >&2
  exit 2
}

refuse() {
  printf 'release: %s\n' "$1" >&2
  exit 1
}

dry_run=0
[ "$#" -le 1 ] || cannot_run 'expected at most one option'
case ${1-} in
  '') ;;
  --dry-run) dry_run=1 ;;
  *) cannot_run "unknown option '$1'" ;;
esac

scripts=$(cd "$(dirname "$0")" && pwd)
root=$(git rev-parse --show-toplevel 2>/dev/null) || cannot_run 'not in the working tree of a git repository'
cd "$root"

# A tag of origin that differs from the local one stops the fetch: a version never moves.
git fetch --quiet origin \
  '+refs/heads/staging:refs/remotes/origin/staging' \
  'refs/tags/v*:refs/tags/v*' ||
  cannot_run 'cannot fetch staging and the version tags from origin'

head=$(git rev-parse --verify --quiet 'HEAD^{commit}') || cannot_run 'cannot resolve HEAD'
staging=$(git rev-parse --verify --quiet 'origin/staging^{commit}') ||
  cannot_run 'cannot resolve origin/staging'

changes=$(git status --porcelain --untracked-files=no) || cannot_run 'cannot read the state of the working tree'
[ -z "$changes" ] || refuse 'the working tree holds uncommitted changes: commit or stash them first'
[ "$head" = "$staging" ] ||
  refuse "HEAD ($head) is not the latest commit of staging ($staging): a release is prepared on origin/staging"

# The newest version among the tags that HEAD holds.
tags=$(git tag --merged "$head" --sort=-version:refname --list 'v*') || cannot_run 'cannot list the tags'
last_tag=$(printf '%s\n' "$tags" | grep -Ex -e "v$version_form" | head -n 1)
[ -n "$last_tag" ] ||
  refuse "no version tag vX.Y.Z is in the history of staging: the starting tag is missing ($documentation)"

# A release commit that was not promoted has no tag. It is not something to release. A grep
# failure must not read as "no commit", so it stops the script.
subjects=$(git -c log.showSignature=false log --format=%s "$last_tag..$head") ||
  cannot_run "cannot list the commits since $last_tag"
grep_status=0
printf '%s\n' "$subjects" | grep -Evq -e '^(chore\(release\).*)?$' || grep_status=$?
[ "$grep_status" -le 1 ] || cannot_run "grep failed with the exit code $grep_status"
[ "$grep_status" -eq 0 ] || refuse "nothing to release: no commit was added since $last_tag"

# A release commit at the head of staging is a release that waits for its promotion.
release_status=0
"$scripts/version.sh" --is-release "$head" || release_status=$?
case $release_status in
  0) refuse "nothing to release: HEAD is already the release commit of $("$scripts/version.sh" "$head"). Promote it: scripts/promote.sh" ;;
  1) ;;
  *) exit 2 ;;
esac

work=$(mktemp -d) || cannot_run 'cannot create a temporary directory'
trap 'rm -rf "$work"' EXIT
trap 'exit 2' HUP INT TERM
generated="$work/CHANGELOG.md"

# git-cliff writes its progress on the standard error. It is shown only when git-cliff fails.
cliff() {
  "$scripts/git-cliff.sh" "$@" 2>"$work/messages" && return
  cat "$work/messages" >&2
  return 1
}

next_tag=$(cliff --bumped-version) || cannot_run 'git-cliff could not compute the next version'
grep_status=0
printf '%s\n' "$next_tag" | grep -Eqx -e "v$version_form" || grep_status=$?
[ "$grep_status" -eq 0 ] || cannot_run "git-cliff computed '$next_tag', which is not a version tag vX.Y.Z"
[ "$next_tag" != "$last_tag" ] || cannot_run "git-cliff computed $last_tag again, the version of the last tag"
version=${next_tag#v}

generate() {
  cliff --tag "$next_tag" >"$generated" ||
    cannot_run 'git-cliff could not generate the changelog'
  [ -s "$generated" ] || cannot_run 'git-cliff generated an empty changelog'
}

generate
printf 'Version %s, after %s:\n\n' "$version" "${last_tag#v}"
awk -v heading="## [$version]" '
  index($0, heading) == 1 { inside = 1; print; next }
  /^## / { inside = 0 }
  inside
' "$generated"

if [ "$dry_run" -eq 1 ]; then
  printf 'Dry run: nothing was written, committed or pushed.\n'
  exit 0
fi

# Leaves the repository as it was found: the working tree was clean and HEAD was $head.
undo() {
  git reset --quiet --hard "$head" ||
    printf 'release: cannot go back to %s: run git reset --hard %s\n' "$head" "$head" >&2
}
trap 'undo; exit 2' HUP INT TERM

cp "$generated" CHANGELOG.md || { undo; cannot_run 'cannot write CHANGELOG.md'; }
printf '%s\n' "$version" >VERSION || { undo; cannot_run 'cannot write VERSION'; }
git add CHANGELOG.md VERSION || { undo; cannot_run 'cannot stage CHANGELOG.md and VERSION'; }
git commit --quiet --message "chore(release): $next_tag" || { undo; cannot_run 'cannot create the release commit'; }

# The changelog check runs the same comparison on the pushed commit. A difference here would
# only be found after the push, by a failed check.
generate
if ! cmp -s "$generated" CHANGELOG.md; then
  undo
  cannot_run 'the changelog generated at the release commit differs from the committed one'
fi
"$scripts/version.sh" --is-release || { undo; cannot_run 'the new commit is not read as a release commit'; }

if ! git push origin 'HEAD:refs/heads/staging'; then
  undo
  refuse 'the push to staging was refused: read the reason above. Nothing was released'
fi

commit=$(git rev-parse HEAD)
printf 'staging is at %s, the release commit of %s.\n' "$commit" "$version"
printf 'Once its checks are green, promote it: scripts/promote.sh\n'
