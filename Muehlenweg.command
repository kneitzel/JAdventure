#!/bin/bash
# Compare two levels on the same terrain in a fresh instance each time.
set -euo pipefail
cd "$(dirname "$0")"
JADV_SAVE=$(mktemp -d "${TMPDIR:-/tmp}/jadventure-mill.XXXXXX")
export JADV_SAVE
export JADV_WORLD="$PWD/docs/examples/muehlenweg.json"
export JADV_LEVEL=${1:-gesperrt}
export JADV_PORT=${JADV_PORT:-8878}
exec ./Spielen.command --two
