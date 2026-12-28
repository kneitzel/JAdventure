#!/bin/bash
# Single game entry point. The local server starts only on a meadow request.
set -euo pipefail
cd "$(dirname "$0")"
if [[ $(uname -s) == Darwin ]]; then
    . .mvn/temurin.sh
fi
exec python3 -B scripts/start-game.py "$@"
