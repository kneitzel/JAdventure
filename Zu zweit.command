#!/bin/bash
# Both windows share one launcher, layout prompt and optional local server.
exec "$(dirname "$0")/Spielen.command" --two "$@"
