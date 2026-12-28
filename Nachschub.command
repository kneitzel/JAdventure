#!/bin/bash
# Keep the two-shield demo separate from all existing player saves.
exec "$(dirname "$0")/Spielen.command" --two --example=nachschub
