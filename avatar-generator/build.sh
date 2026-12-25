#!/usr/bin/env sh
# Builds the release binary and prints its path, for AVATAR_GENERATOR_PATH.
set -eu

cd "$(dirname "$0")"
cargo build --release --locked >&2
echo "$(pwd)/target/release/plantaludum-avatar"
