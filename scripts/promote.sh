#!/usr/bin/env sh
# Promotes a commit of staging to main, which deploys it (docs/deployment/branching.md).
#
#   scripts/promote.sh [<commit>]    default: origin/staging
#
# main moves by fast-forward only: the promoted commit keeps its identifier, so it is the commit
# that was verified on staging and its images are the ones already published. GitHub refuses the
# push when a required check of the commit is missing or failed.
#
# Exit codes: 0 promoted or nothing to promote, 1 the commit is refused or the push failed,
# 2 the script could not run.
set -eu

cannot_run() {
  printf 'promote: %s\n' "$1" >&2
  exit 2
}

refuse() {
  printf 'promote: %s\n' "$1" >&2
  exit 1
}

[ "$#" -le 1 ] || cannot_run 'expected at most one commit'
target=${1-origin/staging}
case $target in
  -*) cannot_run "unknown option '$target'" ;;
esac

git rev-parse --git-dir >/dev/null 2>&1 || cannot_run 'not in a git repository'
git fetch --quiet origin \
  '+refs/heads/staging:refs/remotes/origin/staging' \
  '+refs/heads/main:refs/remotes/origin/main' ||
  cannot_run 'cannot fetch staging and main from origin'

commit=$(git rev-parse --verify --quiet --end-of-options "$target^{commit}") ||
  cannot_run "cannot resolve '$target' to a commit"
main=$(git rev-parse --verify --quiet 'origin/main^{commit}') || cannot_run 'cannot resolve origin/main'

git merge-base --is-ancestor "$commit" origin/staging ||
  refuse "$commit is not on origin/staging: only a commit of staging is promoted"
git merge-base --is-ancestor "$main" "$commit" ||
  refuse "$commit does not descend from origin/main: main only moves forward"

if [ "$commit" = "$main" ]; then
  printf 'Nothing to promote: main is already at %s\n' "$commit"
  exit 0
fi

printf 'Promoting to main:\n'
git -c log.showSignature=false log --oneline "$main..$commit" | sed 's/^/  /'

git push origin "$commit:refs/heads/main" ||
  refuse 'the push to main was refused: read the reason above (docs/deployment/branching.md)'

printf 'main is at %s. Its deployment started: follow the Deploy workflow on GitHub.\n' "$commit"
