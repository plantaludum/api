#!/usr/bin/env bash
# Usage: ./scripts/release.sh [major|minor|patch]
# Bumps the SDK version, commits, tags `sdk-vX.Y.Z`, and creates a GitHub Release
# which triggers the sdk-publish.yml workflow to push to GitHub Packages.
#
# The `sdk-v` tag prefix keeps SDK releases distinct from any future tags of the
# Plantaludum application itself (both live in the same `api` repository).
set -euo pipefail

BUMP="${1:-patch}"
BUILD_GRADLE="$(dirname "$0")/../build.gradle.kts"
BUILD_GRADLE="$(realpath "$BUILD_GRADLE")"

# ── Validate argument ────────────────────────────────────────────────────────

if [[ "$BUMP" != major && "$BUMP" != minor && "$BUMP" != patch ]]; then
  echo "Usage: $0 [major|minor|patch]" >&2
  exit 1
fi

# ── Ensure clean working tree ────────────────────────────────────────────────

if ! git diff --quiet || ! git diff --cached --quiet; then
  echo "Error: working tree has uncommitted changes. Commit or stash them first." >&2
  exit 1
fi

# ── Read current version from build.gradle.kts ──────────────────────────────

CURRENT=$(sed -n 's/.*orNull ?: "\([0-9][0-9]*\.[0-9][0-9]*\.[0-9][0-9]*\)").*/\1/p' "$BUILD_GRADLE")
if [[ -z "$CURRENT" ]]; then
  echo "Error: could not parse version from $BUILD_GRADLE" >&2
  exit 1
fi

IFS='.' read -r MAJOR MINOR PATCH <<< "$CURRENT"

# ── Increment ────────────────────────────────────────────────────────────────

case "$BUMP" in
  major) MAJOR=$((MAJOR + 1)); MINOR=0; PATCH=0 ;;
  minor) MINOR=$((MINOR + 1)); PATCH=0 ;;
  patch) PATCH=$((PATCH + 1)) ;;
esac

NEW_VERSION="${MAJOR}.${MINOR}.${PATCH}"
TAG="sdk-v${NEW_VERSION}"

echo "Bumping $BUMP: $CURRENT → $NEW_VERSION"

# ── Update build.gradle.kts ──────────────────────────────────────────────────

sed -i '' "s/orNull ?: \"${CURRENT}\")/orNull ?: \"${NEW_VERSION}\")/" "$BUILD_GRADLE"

# Verify the substitution worked
if ! grep -q "orNull ?: \"${NEW_VERSION}\")" "$BUILD_GRADLE"; then
  echo "Error: version substitution failed in $BUILD_GRADLE" >&2
  git checkout -- "$BUILD_GRADLE"
  exit 1
fi

# ── Commit, tag and push ─────────────────────────────────────────────────────

git add "$BUILD_GRADLE"
git commit -m "chore(sdk): bump version to $NEW_VERSION"
git tag "$TAG"
git push origin HEAD
git push origin "$TAG"

# ── Create GitHub Release (triggers sdk-publish.yml) ─────────────────────────

gh release create "$TAG" \
  --title "$TAG" \
  --notes "" \
  --generate-notes

echo ""
echo "Release $TAG created — the publish workflow is now running."
echo "Track it at: $(gh run list --workflow=sdk-publish.yml --limit=1 --json url --jq '.[0].url' 2>/dev/null || echo 'https://github.com/plantaludum/api/actions')"
