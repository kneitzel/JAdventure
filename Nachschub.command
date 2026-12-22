#!/bin/bash
# Keep the two-shield demo separate from all existing player saves.
set -euo pipefail
cd "$(dirname "$0")"
JADV_SAVE=$(mktemp -d "${TMPDIR:-/tmp}/jadventure-spawns.XXXXXX")
export JADV_SAVE
export JADV_SPAWNS="$PWD/docs/examples/spawns.json"
export JADV_PORT=${JADV_PORT:-8877}
exec ./Spielen.command --two
