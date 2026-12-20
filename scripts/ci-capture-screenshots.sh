#!/usr/bin/env bash
# Captures real 1920x1080 PNG screenshots from the built SwadayaTV APK running on an Android TV emulator.
set -euo pipefail

APK="${1:-launcher/app/build/outputs/apk/release/app-release.apk}"
OUT_DIR="${2:-shots/emulator-ci}"
PKG="com.swadaya.tv"

mkdir -p "$OUT_DIR"

echo "=== Emulator display & build info ==="
adb shell wm size || true
adb shell wm density || true
adb shell getprop ro.product.model || true
adb shell getprop ro.build.version.release || true
adb shell getprop ro.build.characteristics || true

# Force 1920x1080 @ 320dpi (960x540dp) in case the AVD profile drifted, and Indonesian WIB timezone.
adb shell wm size 1920x1080 || true
adb shell wm density 320 || true
adb shell settings put global auto_time_zone 0 || true
adb shell cmd time_zone set_auto_time_zone_enabled false 2>/dev/null || true
adb shell setprop persist.sys.timezone Asia/Jakarta || true
adb shell service call alarm 3 s16 Asia/Jakarta 2>/dev/null || true
adb shell cmd time_zone set_time_zone_for_tests Asia/Jakarta 2>/dev/null || true

# Dismiss keyguard / system dialogs and keep screen awake during capture.
adb shell settings put global hide_error_dialogs 1 || true
adb shell input keyevent KEYCODE_WAKEUP || true
adb shell wm dismiss-keyguard || true
adb shell settings put global stay_on_while_plugged_in 3 || true
adb shell settings put global window_animation_scale 1.0 || true
adb shell settings put global transition_animation_scale 1.0 || true
adb shell settings put global animator_duration_scale 1.0 || true

echo "=== Installing real release APK: $APK ==="
adb install -r -g "$APK"

# Grant the same optional ADB permissions as scripts/build-and-install.sh.
for perm in \
  android.permission.READ_EXTERNAL_STORAGE \
  android.permission.WRITE_EXTERNAL_STORAGE \
  android.permission.ACCESS_FINE_LOCATION \
  android.permission.ACCESS_COARSE_LOCATION \
  android.permission.BLUETOOTH_CONNECT \
  android.permission.POST_NOTIFICATIONS \
  android.permission.DUMP \
  android.permission.PACKAGE_USAGE_STATS \
  android.permission.WRITE_SECURE_SETTINGS; do
  adb shell pm grant "$PKG" "$perm" 2>/dev/null || true
done
for op in MANAGE_EXTERNAL_STORAGE GET_USAGE_STATS SYSTEM_ALERT_WINDOW REQUEST_INSTALL_PACKAGES; do
  adb shell appops set "$PKG" "$op" allow 2>/dev/null || true
done

adb shell cmd package set-home-activity "$PKG/.MainActivity" || true

# Close any stock first-boot dialogs if present, then launch SwadayaTV MainActivity.
adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS 2>/dev/null || true
adb shell am start -W -n "$PKG/.MainActivity"

echo "=== Waiting 20s for live API fetches (Aladhan, BMKG, Copernicus, EPL, Wikimedia wallpaper) ==="
sleep 20

# Re-ensure MainActivity is focused in front (in case a late boot receiver popped something up).
FOCUS="$(adb shell dumpsys window | tr -d '\r' | grep -E 'mCurrentFocus|mFocusedApp' || true)"
echo "Window focus before default capture:"
echo "$FOCUS"
case "$FOCUS" in
  *"$PKG"*) ;;
  *)
    adb shell input keyevent KEYCODE_BACK || true
    sleep 1
    adb shell am start -W -n "$PKG/.MainActivity"
    sleep 4
    ;;
esac

snap() {
  local name="$1"
  echo "Capturing $OUT_DIR/$name ..."
  adb exec-out screencap -p > "$OUT_DIR/$name"
  ls -lh "$OUT_DIR/$name"
}

# 1. Pure unseeded default Home (fresh install: empty dock, Jakarta default zone, Premier League).
snap "app-home-default-emulator-ci-1920x1080.png"

# 2. Move focus onto a Home card to verify GlassHighlightView focus ring visibility.
# On fresh install (empty dock), focus starts at TOP pill 0 (pillBell). Down moves into cards.
adb shell input keyevent KEYCODE_DPAD_DOWN
sleep 1.5
snap "app-home-card-focus-emulator-ci-1920x1080.png"

# 3. Navigate down into All Apps Grid (from CARD_PRAYER: Down -> WEATHER -> SOCCER -> GRID).
adb shell input keyevent KEYCODE_DPAD_DOWN
sleep 0.6
adb shell input keyevent KEYCODE_DPAD_DOWN
sleep 0.6
adb shell input keyevent KEYCODE_DPAD_DOWN
sleep 2
snap "app-grid-default-emulator-ci-1920x1080.png"

# 4. Open Settings directly via MainActivity's documented ACTION_SETTINGS intent -> Beranda, then Waktu salat.
adb shell am start -n "$PKG/.MainActivity" -a "com.swadaya.tv.action.SETTINGS"
sleep 2
snap "app-settings-beranda-emulator-ci-1920x1080.png"

# Down once -> Waktu salat, Right once -> enter Waktu salat rows, Down twice -> Subuh Muhammadiyah row.
adb shell input keyevent KEYCODE_DPAD_DOWN
sleep 0.8
adb shell input keyevent KEYCODE_DPAD_RIGHT
sleep 1.2
snap "app-settings-waktu-salat-emulator-ci-1920x1080.png"

# 5. Seed via the app's own real storage mechanisms:
#    (a) settings.xml ONLY (empty dock): Cengkareng (31.73.01.1001) + Chelsea + Farhan — mirrors docs/home.jpg
#    (b) settings.xml + dock.txt (5 real emulator apps): verifies populated dock vs cards layout & focus ring
echo "=== Seeding real app settings (Cengkareng, Chelsea, Farhan) with empty dock ==="
adb shell rm -f "/sdcard/Android/data/$PKG/files/dock.txt" || true

SEEDED_VIA_ROOT=0
ROOT_MSG="$(adb root 2>&1 || true)"
echo "adb root response: $ROOT_MSG" | tee "$OUT_DIR/seed-log.txt"
sleep 2
adb wait-for-device

if adb shell id 2>/dev/null | grep -q 'uid=0'; then
  echo "Seeding settings.xml via root + restorecon..." | tee -a "$OUT_DIR/seed-log.txt"
  adb shell am force-stop "$PKG" || true
  adb shell rm -f "/data/data/$PKG/files/dock.txt" || true
  UID_LINE="$(adb shell stat -c '%u:%g' "/data/data/$PKG" 2>/dev/null | tr -d '\r' || true)"
  SETTINGS_TMP="$(mktemp)"
  cat > "$SETTINGS_TMP" <<'EOF'
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <string name="prayer_zone">31.73.01.1001</string>
    <string name="soccer_team">Chelsea</string>
    <string name="user_name">Farhan</string>
</map>
EOF
  adb shell mkdir -p "/data/data/$PKG/shared_prefs" || true
  adb push "$SETTINGS_TMP" "/data/data/$PKG/shared_prefs/settings.xml" || true
  rm -f "$SETTINGS_TMP"
  if [ -n "$UID_LINE" ]; then
    adb shell chown "$UID_LINE" "/data/data/$PKG/shared_prefs" "/data/data/$PKG/shared_prefs/settings.xml" || true
  fi
  adb shell chmod 771 "/data/data/$PKG/shared_prefs" || true
  adb shell chmod 660 "/data/data/$PKG/shared_prefs/settings.xml" || true
  adb shell restorecon -RF "/data/data/$PKG/shared_prefs" || true
  SEEDED_VIA_ROOT=1
fi

# Always restart MainActivity fresh on Home before checking seed state so Settings isn't left open.
adb shell am force-stop "$PKG" || true
adb shell am start -W -n "$PKG/.MainActivity"
sleep 4

# Verify whether greeting picked up "Farhan"; if root wasn't available (Play/user image), seed via real Settings UI!
adb shell uiautomator dump /sdcard/check_seed.xml >/dev/null 2>&1 && adb pull /sdcard/check_seed.xml "$OUT_DIR/check_seed.xml" || true
if ! grep -q "Farhan" "$OUT_DIR/check_seed.xml" 2>/dev/null; then
  echo "Root seed not active (SEEDED_VIA_ROOT=$SEEDED_VIA_ROOT); seeding via real Settings UI keyevents..." | tee -a "$OUT_DIR/seed-log.txt"

  tap_text() {
    local target="$1"
    adb shell uiautomator dump /sdcard/ui_tap.xml >/dev/null 2>&1 || return 1
    adb pull /sdcard/ui_tap.xml /tmp/ui_tap.xml >/dev/null 2>&1 || return 1
    local coords
    coords="$(python3 - "$target" <<'PY'
import sys, re, xml.etree.ElementTree as ET
want = sys.argv[1].lower()
tree = ET.parse("/tmp/ui_tap.xml")
for n in tree.iter("node"):
    txt = (n.attrib.get("text") or "").strip().lower()
    cls = n.attrib.get("class") or ""
    if (want == "__edit__" and "EditText" in cls) or (want != "__edit__" and txt == want):
        m = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", n.attrib.get("bounds", ""))
        if m:
            x = (int(m.group(1)) + int(m.group(3))) // 2
            y = (int(m.group(2)) + int(m.group(4))) // 2
            print(f"{x} {y}")
            sys.exit(0)
sys.exit(1)
PY
)" || return 1
    echo "Tapping '$target' at $coords" | tee -a "$OUT_DIR/seed-log.txt"
    adb shell input tap $coords
  }

  dismiss_ime_if_shown() {
    if adb shell dumpsys input_method 2>/dev/null | tr -d '\r' | grep -q 'mInputShown=true'; then
      echo "Dismissing soft keyboard..." | tee -a "$OUT_DIR/seed-log.txt"
      adb shell input keyevent KEYCODE_BACK || true
      sleep 0.6
    fi
  }

  # 1. Force-stop once so SettingsScreen starts cleanly at cat=0 (Beranda), row 1 (Nama pengguna) -> type Farhan -> Simpan
  adb shell am force-stop "$PKG" || true
  sleep 1
  adb shell am start -W -n "$PKG/.MainActivity" -a "com.swadaya.tv.action.SETTINGS"
  sleep 2
  adb shell input keyevent KEYCODE_DPAD_UP
  sleep 0.35
  adb shell input keyevent KEYCODE_DPAD_RIGHT
  sleep 0.5
  adb shell input keyevent KEYCODE_DPAD_DOWN
  sleep 0.5
  adb shell input keyevent KEYCODE_DPAD_CENTER
  sleep 1
  tap_text "__edit__" || true
  sleep 0.4
  # Select-all + delete any existing text before entering "Farhan"
  adb shell input keyevent --longpress KEYCODE_DEL KEYCODE_DEL KEYCODE_DEL KEYCODE_DEL KEYCODE_DEL 2>/dev/null || true
  adb shell input text "Farhan"
  sleep 0.5
  dismiss_ime_if_shown
  tap_text "Simpan" || { adb shell input keyevent KEYCODE_TAB; adb shell input keyevent KEYCODE_ENTER; }
  sleep 1

  # 2. Stay in the open SettingsScreen: exit Touch Mode via DPAD_UP, return Left to sidebar (cat=0 Beranda),
  #    move Down to Waktu salat (cat=1) -> Right -> Down -> Zona -> Cari kecamatan / kode pos -> 11720 -> Cengkareng
  adb shell input keyevent KEYCODE_DPAD_UP
  sleep 0.4
  adb shell input keyevent KEYCODE_DPAD_LEFT
  sleep 0.4
  adb shell input keyevent KEYCODE_DPAD_UP
  sleep 0.35
  adb shell input keyevent KEYCODE_DPAD_DOWN
  sleep 0.5
  adb shell input keyevent KEYCODE_DPAD_RIGHT
  sleep 0.5
  adb shell input keyevent KEYCODE_DPAD_DOWN
  sleep 0.5
  adb shell input keyevent KEYCODE_DPAD_CENTER
  sleep 1.2
  adb shell input keyevent KEYCODE_DPAD_DOWN
  sleep 0.5
  adb shell input keyevent KEYCODE_DPAD_CENTER
  sleep 1
  tap_text "__edit__" || true
  sleep 0.4
  adb shell input text "11720"
  sleep 0.5
  dismiss_ime_if_shown
  tap_text "Cari" || { adb shell input keyevent KEYCODE_TAB; adb shell input keyevent KEYCODE_ENTER; }
  sleep 1.4
  # Exit Touch Mode at row=0 (Cengkareng) via DPAD_UP (no-op at index 0), then select with DPAD_CENTER
  adb shell input keyevent KEYCODE_DPAD_UP
  sleep 0.4
  adb shell input keyevent KEYCODE_DPAD_CENTER
  sleep 1.2
  # Close Settings cleanly back to Home (Zona picker -> col=1 -> col=0 -> Home)
  adb shell input keyevent KEYCODE_BACK
  sleep 0.5
  adb shell input keyevent KEYCODE_BACK
  sleep 0.5
  adb shell input keyevent KEYCODE_BACK
  sleep 1.2

  # 3. Ensure focus is on Home TOP col 0 (pillBell) out of Touch Mode, go Down x3 to SEPAK BOLA card -> OK -> CardDetailScreen -> Down to TIM FAVORIT -> cycle Right until Chelsea!
  adb shell input keyevent KEYCODE_DPAD_UP
  sleep 0.25
  adb shell input keyevent KEYCODE_DPAD_UP
  sleep 0.25
  adb shell input keyevent KEYCODE_DPAD_UP
  sleep 0.25
  for _ in 1 2 3 4; do
    adb shell input keyevent KEYCODE_DPAD_LEFT
    sleep 0.2
  done
  adb shell input keyevent KEYCODE_DPAD_DOWN
  sleep 0.35
  adb shell input keyevent KEYCODE_DPAD_DOWN
  sleep 0.35
  adb shell input keyevent KEYCODE_DPAD_DOWN
  sleep 0.5
  adb shell input keyevent KEYCODE_DPAD_CENTER
  sleep 1.2
  adb shell input keyevent KEYCODE_DPAD_DOWN
  sleep 0.5
  for _ in $(seq 1 22); do
    adb shell input keyevent KEYCODE_DPAD_RIGHT
    sleep 0.35
    adb shell uiautomator dump /sdcard/ui_soccer.xml >/dev/null 2>&1 || true
    adb pull /sdcard/ui_soccer.xml /tmp/ui_soccer.xml >/dev/null 2>&1 || true
    if python3 -c '
import sys, xml.etree.ElementTree as ET
t = ET.parse("/tmp/ui_soccer.xml")
texts = [n.attrib.get("text","") for n in t.iter("node")]
# On CardDetailScreen, the switch value sits right between "◀" and "▶"
for i, s in enumerate(texts):
    if s == "◀" and i + 1 < len(texts) and "chelsea" in texts[i+1].lower():
        sys.exit(0)
sys.exit(1)
' 2>/dev/null; then
      echo "Selected favorite team Chelsea via CardDetailScreen!" | tee -a "$OUT_DIR/seed-log.txt"
      break
    fi
  done
  adb shell input keyevent KEYCODE_BACK
  sleep 1
  adb shell input keyevent KEYCODE_BACK
  sleep 1
fi

echo "=== Waiting 16s for Cengkareng prayer/weather and Chelsea standings (empty dock) ==="
sleep 16
snap "app-home-cengkareng-chelsea-emulator-ci-1920x1080.png"
adb shell uiautomator dump /sdcard/window_dump_cengkareng.xml >/dev/null 2>&1 && adb pull /sdcard/window_dump_cengkareng.xml "$OUT_DIR/window_dump_cengkareng.xml" || true

echo "=== Seeding dock.txt with 5 real installed emulator apps ==="
PACKAGES="$(adb shell cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.LEANBACK_LAUNCHER 2>/dev/null | tr -d '\r' | grep '/' | cut -d/ -f1 | grep -v "^$PKG$" | awk '!seen[$0]++' || true)"
EXTRA_PKGS="$(adb shell cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER 2>/dev/null | tr -d '\r' | grep '/' | cut -d/ -f1 | grep -v "^$PKG$" | awk '!seen[$0]++' || true)"
DOCK_LIST="$(printf '%s\n%s\n' "$PACKAGES" "$EXTRA_PKGS" | grep -v '^$' | awk '!seen[$0]++' | head -n 5)"
echo "Discovered emulator apps for dock.txt:"
echo "$DOCK_LIST"

adb shell mkdir -p "/sdcard/Android/data/$PKG/files"
DOCK_TMP="$(mktemp)"
printf '# Dock apps seeded from installed emulator packages\n%s\n' "$DOCK_LIST" > "$DOCK_TMP"
adb push "$DOCK_TMP" "/sdcard/Android/data/$PKG/files/dock.txt"
rm -f "$DOCK_TMP"

adb shell am force-stop "$PKG" || true
adb shell am start -W -n "$PKG/.MainActivity"
echo "=== Waiting 12s for populated dock tiles + compact cards ==="
sleep 12
snap "app-home-populated-dock-emulator-ci-1920x1080.png"

# Down from populated dock into All Apps Grid (checks zero soccerCard bleed + visible focus ring).
adb shell input keyevent KEYCODE_DPAD_DOWN
sleep 2
snap "app-grid-seeded-emulator-ci-1920x1080.png"

# Dump view bounds of MainActivity for exact pixel verification alongside screenshots.
adb shell uiautomator dump /sdcard/window_dump.xml >/dev/null 2>&1 && adb pull /sdcard/window_dump.xml "$OUT_DIR/window_dump_grid.xml" || true
adb shell input keyevent KEYCODE_BACK
sleep 2
adb shell uiautomator dump /sdcard/window_dump_home.xml >/dev/null 2>&1 && adb pull /sdcard/window_dump_home.xml "$OUT_DIR/window_dump_home.xml" || true

# Save short logcat excerpt for diagnostics (filtered to TvHome/SoccerData/AndroidRuntime).
adb logcat -d -s TvHome:V SoccerData:V AndroidRuntime:E > "$OUT_DIR/logcat-tvhome.txt" || true

echo "=== Captured files ==="
ls -la "$OUT_DIR"
