#!/bin/bash
# Usage: scripts/disable.sh pkg [pkg...]
#        scripts/disable.sh --recommended
# Disables each package for user 0 (never uninstalls) and logs it to the TV's
# backup/<serial>/disabled-by-us.txt so restore.sh can re-enable it. One pm call per adb shell
# call: chained pm commands can stop early.
# --recommended: conservative categories (ads, tracking, bloat; excluding extra & keep:true) from
# phone-app/app/src/main/assets/bloat.json, minus anything that answers Home, is the active
# keyboard, or is a core Android / TV middleware package.
set -euo pipefail
source "$(dirname "$0")/env.sh"
if [ "$#" -eq 0 ]; then
  echo "Usage: scripts/disable.sh <pkg...> | --recommended" >&2
  exit 1
fi
tv_backup || exit 1
LOG="$B/disabled-by-us.txt"

if [ "${1:-}" = "--recommended" ]; then
  shift
  BLOAT_JSON="$ROOT/phone-app/app/src/main/assets/bloat.json"
  BRAND="$(printf '%s %s' "$(A shell getprop ro.product.brand | tr -d '\r\n')" \
    "$(A shell getprop ro.product.manufacturer | tr -d '\r\n')" | tr '[:upper:]' '[:lower:]')"
  mapfile -t REC_PKGS < <(python3 - "$BLOAT_JSON" "$BRAND" <<'PY'
import json, sys
path, brand = sys.argv[1], sys.argv[2].lower()
with open(path, encoding="utf-8") as f:
    data = json.load(f)
for a in data.get("apps", []):
    pkg = a.get("p", "")
    if not pkg or a.get("keep") or a.get("g") == "extra":
        continue
    bs = a.get("b")
    if bs and not any(b.lower() in brand for b in bs):
        continue
    print(pkg)
PY
  )
  set -- "${REC_PKGS[@]}"
fi

HOME_CLAIMS="$(A shell cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.HOME \
  | tr -d '\r' | grep / | grep -vE '/[^ ]*FallbackHome$' | cut -d/ -f1 \
  | grep -viE 'factorytest|factory_test|factorymode' \
  | grep -vxF -e com.google.android.tungsten.setupwraith -e com.android.tv.settings -e com.android.settings -e com.android.provision || true)"
KEYBOARD_PKG="$(A shell settings get secure default_input_method | tr -d '\r' | cut -d/ -f1 || true)"
CORE_RE='^(android|com\.swadaya\.tv|android\.ext\.(services|shared)|com\.android\.sdksandbox|com\.android\.location\.fused|com\.android\.systemui|com\.android\.shell|com\.android\.phone|com\.android\.settings|com\.android\.tv\.settings|com\.(google\.)?android\.(permissioncontroller|packageinstaller|ext\.services|ext\.shared|modulemetadata)|com\.google\.android\.overlay\.modules.*|com\.android\.providers\.(settings|media|downloads)|com\.google\.android\.(gms|gsf|webview|tts|tungsten\.setupwraith)|com\.android\.vending|com\.cltv\.mal|com\.mediatek\.(tis|tv\.service|tv\.agent|tvinput|wwtv\.tvcenter)|mitv\.service)$'

TARGETS=" $* "
for p in "$@"; do
  case "$p" in
    ''|*[!A-Za-z0-9_.]*)
      echo "skip (invalid package name): $p" >&2
      continue ;;
  esac
  if printf '%s\n' "$p" | grep -Eq "$CORE_RE"; then
    echo "skip (protected system package): $p"
    continue
  fi
  if [ -n "$KEYBOARD_PKG" ] && [ "$p" = "$KEYBOARD_PKG" ]; then
    echo "skip (active keyboard): $p"
    continue
  fi
  if printf '%s\n' "$HOME_CLAIMS" | grep -Fxq "$p"; then
    # Only allow disabling a Home launcher when at least one other real enabled Home launcher is NOT being disabled.
    OTHER_HOME=""
    for h in $HOME_CLAIMS; do
      case "$TARGETS" in *" $h "*) ;; *) OTHER_HOME="$h"; break ;; esac
    done
    if [ -z "$OTHER_HOME" ]; then
      echo "skip (only remaining Home launcher): $p"
      continue
    fi
  fi
  if ! A shell pm list packages "$p" | tr -d '\r' | grep -Fxq "package:$p"; then
    echo "skip (not installed): $p"
    continue
  fi
  # Already disabled before we touched it: leave it unlogged so restore.sh won't turn on what we didn't disable.
  if A shell pm list packages -d --user 0 "$p" | tr -d '\r' | grep -Fxq "package:$p"; then
    echo "skip (already disabled): $p"
    continue
  fi
  out="$(A shell pm disable-user --user 0 "$p" 2>&1 | tr -d '\r' || true)"
  echo "$p -> $out"
  case "$out" in
    *disabled-user*|*"new state: disabled"*)
      grep -Fxq "$p" "$LOG" 2>/dev/null || echo "$p" >> "$LOG" ;;
  esac
done
