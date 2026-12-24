#!/usr/bin/env bash
# Runs a command and shows why it failed as an annotation, which needs no sign-in to read, unlike the logs.
# Usage: annotate.sh <command...>
set -uo pipefail

LOG="$(mktemp)"
"$@" 2>&1 | tee "$LOG"
STATUS="${PIPESTATUS[0]}"
if [ "$STATUS" -ne 0 ] && [ "${GITHUB_ACTIONS:-}" = true ]; then
  # A message goes on one line and annotations are cut off at 64 KB.
  { grep -aE -A6 'panicked at|FAILED|failed|signal:|^error|^e: |What went wrong' "$LOG" | tail -n 60; echo "---"; tail -n 25 "$LOG"; } |
    sed -e $'s/\x1b\\[[0-9;]*m//g' -e 's/%/%25/g' | tr -d '\r' | awk 'BEGIN { printf "::error::" } { printf "%s%%0A", $0 } END { print "" }'
fi
exit "$STATUS"
