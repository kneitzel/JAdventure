#!/bin/bash
# Compare two levels on the same terrain in a fresh instance each time.
set -euo pipefail
case "${1:-gesperrt}" in
    frei|gesperrt) level=${1:-gesperrt} ;;
    *) echo "Muehlenweg.command [gesperrt|frei]" >&2; exit 2 ;;
esac
exec "$(dirname "$0")/Spielen.command" --two "--example=$level"
