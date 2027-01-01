#!/bin/sh
set -eu

: "${REBUILD_RECORD:?set it to the file that tells the caller which rebuild was served}"
: "${STATE_DIR:?set it to the directory of the saved position}"

served="$STATE_DIR/rebuild"
requested="${REBUILD:-}"

if [ -n "$requested" ] && [ "$(cat "$served" 2>/dev/null || true)" != "$requested" ]; then
    rm -f "$STATE_DIR"/*
    sh "$(dirname "$0")/create-indices.sh" --replace
    printf '%s' "$requested" > "$served"
    echo "started over for the rebuild of $requested"
fi

printf '%s' "$requested" > "$REBUILD_RECORD"
