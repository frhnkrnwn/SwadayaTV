#!/bin/bash
# Usage: scripts/restrict.sh pkg [pkg...]
#        scripts/restrict.sh --recommended
# Stops each app running in the background (cmd appops ... RUN_ANY_IN_BACKGROUND ignore): it
# still opens and works, it just can't run services, jobs or alarms while it isn't on screen.
# Logs it to the TV's backup/<serial>/bg-restricted.txt so restore.sh lets it run again.
# --recommended: vendor input-picker shells kept enabled for HDMI popups (e.g. Xiaomi PatchWall).
set -euo pipefail
source "$(dirname "$0")/env.sh"
if [ "$#" -eq 0 ]; then
  echo "Usage: scripts/restrict.sh <pkg...> | --recommended" >&2
  exit 1
fi
tv_backup || exit 1
LOG="$B/bg-restricted.txt"
if [ "${1:-}" = "--recommended" ]; then
  shift
  set -- com.mitv.tvhome.atv com.mitv.videoplayer
fi
for p in "$@"; do
  case "$p" in
    ''|*[!A-Za-z0-9_.]*)
      echo "skip (invalid package name): $p" >&2
      continue ;;
  esac
  if ! A shell pm list packages -e --user 0 "$p" | tr -d '\r' | grep -Fxq "package:$p"; then
    echo "skip (not installed or off): $p"
    continue
  fi
  A shell cmd appops set "$p" RUN_ANY_IN_BACKGROUND ignore
  echo "$p -> $(A shell cmd appops get "$p" RUN_ANY_IN_BACKGROUND | tr -d '\r')"
  grep -Fxq "$p" "$LOG" 2>/dev/null || echo "$p" >> "$LOG"
done
