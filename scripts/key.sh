#!/bin/bash
# Usage: scripts/key.sh DPAD_DOWN DPAD_DOWN ENTER ...   (one `input` call; each call costs ~4 s on this TV)
set -euo pipefail
[ "$#" -gt 0 ] || { echo "Usage: scripts/key.sh <KEY...>" >&2; exit 1; }
source "$(dirname "$0")/env.sh"
KEYS=()
for k in "$@"; do
  case "$k" in
    ''|*[!A-Z0-9_]*) echo "Invalid key name: $k" >&2; exit 1 ;;
    KEYCODE_*) KEYS+=("$k") ;;
    *) KEYS+=("KEYCODE_$k") ;;
  esac
done
A shell input keyevent "${KEYS[@]}"
