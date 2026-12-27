#!/usr/bin/env sh
# Runs git-cliff, the changelog generator, with one pinned version on every machine
# (docs/deployment/releases.md).
#
#   scripts/git-cliff.sh [<git-cliff arguments>]
#
# It runs at the root of the repository, where cliff.toml is, and prints the result on its
# standard output. It uses the git-cliff of the PATH when it has the pinned version, otherwise
# the container image below, which needs Docker only. Two versions of git-cliff can generate two
# changelogs from the same history, so no other version ever runs.
#
# Exit codes: the one of git-cliff, or 2 when it could not be started.
set -eu

# Update the two together: the digest names the image of that version.
version=2.14.2
image=ghcr.io/orhun/git-cliff/git-cliff:2.14.2@sha256:1e696a381a1b0366bb6ccbb6bd4e50e73473fda88eab3a757b95e0d0d66c9531

cannot_run() {
  printf 'git-cliff: %s\n' "$1" >&2
  exit 2
}

root=$(git rev-parse --show-toplevel 2>/dev/null) || cannot_run 'not in the working tree of a git repository'
cd "$root"

if [ "$(git-cliff --version 2>/dev/null)" = "git-cliff $version" ]; then
  exec git-cliff "$@"
fi

command -v docker >/dev/null 2>&1 ||
  cannot_run "git-cliff $version is not installed and Docker is not available to run its image"

# The repository is mounted read-only: the caller reads the result from the standard output.
set -- --volume "$root:$root:ro" --workdir "$root" "$image" "$@"

# In a linked worktree, .git is a file that names a directory of the main repository. The
# container reads the history only if that directory exists at the same path.
common_dir=$(git rev-parse --path-format=absolute --git-common-dir) ||
  cannot_run 'cannot find the git directory of the repository'
case $common_dir in
  "$root"/*) ;;
  *) set -- --volume "$common_dir:$common_dir:ro" "$@" ;;
esac

# The image starts git-cliff through a shell script that splits the arguments on spaces, so
# git-cliff is the entry point here. It runs as the caller, because git refuses a repository
# that another user owns.
exec docker run --rm --network none --user "$(id -u):$(id -g)" --entrypoint git-cliff "$@"
