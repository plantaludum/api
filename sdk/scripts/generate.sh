#!/usr/bin/env bash
#
# Regenerates the Kotlin sources of the Plantaludum API SDK from the live OpenAPI
# spec. By default it fetches the spec from a running API, stores a committed
# snapshot under specs/, then generates from that snapshot.
#
# Requirements: curl, python3, and npx (Node.js). The OpenAPI Generator jar is
# fetched automatically by @openapitools/openapi-generator-cli.
#
# Usage:
#   ./scripts/generate.sh                 # fetch from $API_DOCS_URL, then generate
#   SKIP_FETCH=1 ./scripts/generate.sh    # regenerate from the committed snapshot
#
# Environment:
#   API_DOCS_URL                 spec URL (default http://localhost:8080/v3/api-docs)
#   SKIP_FETCH=1                 reuse specs/api-docs.json instead of downloading
#   OPENAPI_GENERATOR_VERSION    override the generator version (default 7.22.0)
#
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"

GENERATOR_VERSION="${OPENAPI_GENERATOR_VERSION:-7.22.0}"
export OPENAPI_GENERATOR_VERSION="$GENERATOR_VERSION"

API_DOCS_URL="${API_DOCS_URL:-http://localhost:8080/v3/api-docs}"

SRC_DIR="src/commonMain/kotlin"
GEN_TMP="build/openapi-gen"
SPEC="specs/api-docs.json"
FIXED="$GEN_TMP/api-docs.fixed.json"

# Root namespace for the SDK (Kotlin package).
PKG_BASE="org.plantaludum.api.sdk"
PKG_DIR="org/plantaludum/api/sdk"

mkdir -p "$GEN_TMP" specs "$SRC_DIR/$PKG_DIR"

# ── 1. Fetch the spec snapshot (unless reusing the committed one) ────────────
if [[ "${SKIP_FETCH:-0}" != "1" ]]; then
  echo ">> Fetching OpenAPI spec from $API_DOCS_URL"
  curl -fsS "$API_DOCS_URL" -o "$SPEC"
else
  echo ">> SKIP_FETCH=1 — using committed snapshot $SPEC"
fi

if [[ ! -f "$SPEC" ]]; then
  echo "Error: spec snapshot $SPEC not found. Run with the API up (or unset SKIP_FETCH)." >&2
  exit 1
fi

# Pretty-print the snapshot so the committed file diffs cleanly between runs.
python3 -c "import json,sys; d=json.load(open('$SPEC')); json.dump(d, open('$SPEC','w'), ensure_ascii=False, indent=2); open('$SPEC','a').write('\n')"

# ── 2. Normalise the spec ────────────────────────────────────────────────────
echo ">> Normalising spec $SPEC"
python3 scripts/fix_specs.py "$SPEC" "$FIXED" >/dev/null

# ── 3. Clean previously generated sources ────────────────────────────────────
echo ">> Cleaning previously generated sources"
rm -rf "$SRC_DIR/$PKG_DIR"/{api,model,infrastructure,auth}
# The generator never deletes files, so a schema removed from the spec would survive in its output.
rm -rf "$GEN_TMP/out"

# ── 4. Generate ──────────────────────────────────────────────────────────────
echo ">> Generating Kotlin sources from $FIXED"
npx --yes @openapitools/openapi-generator-cli generate \
  -i "$FIXED" \
  -g kotlin \
  -o "$GEN_TMP/out" \
  --library multiplatform \
  --skip-validate-spec \
  --global-property=apiTests=false,modelTests=false,apiDocs=false,modelDocs=false \
  --additional-properties="dateLibrary=string,enumPropertyNaming=UPPERCASE,enumUnknownDefaultCase=true,packageName=$PKG_BASE,apiPackage=$PKG_BASE.api,modelPackage=$PKG_BASE.model" \
  >/dev/null

# ── 5. Copy generated sources into the source tree ───────────────────────────
echo ">> Copying generated Kotlin sources"
for sub in api model infrastructure auth; do
  if [[ -d "$GEN_TMP/out/src/commonMain/kotlin/$PKG_DIR/$sub" ]]; then
    cp -R "$GEN_TMP/out/src/commonMain/kotlin/$PKG_DIR/$sub" "$SRC_DIR/$PKG_DIR/"
  fi
done

# ── 6. Post-process ──────────────────────────────────────────────────────────
echo ">> Post-processing generated sources"
python3 scripts/postprocess.py "$SRC_DIR/$PKG_DIR" >/dev/null

echo ">> Done."
