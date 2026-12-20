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
adb shell setprop persist.sys.timezone Asia/Jakarta || true
adb shell cmd time_zone set_time_zone_for_tests Asia/Jakarta 2>/dev/null || true

# Dismiss keyguard / system dialogs and keep screen awake during capture.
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

# 5. Seed via the app's own real storage mechanisms (dock.txt + settings SharedPreferences)
# to exercise long kecamatan label (Cengkareng 31.73.01.1001), favorite team (Chelsea), user greeting,
# and a populated 5-app dock against the bottom cards.
echo "=== Seeding real app settings (Cengkareng, Chelsea, populated dock.txt) for layout verification ==="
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

# Use adb root (available on userdebug android-tv image) to write SharedPreferences settings.xml cleanly.
if adb root >/dev/null 2>&1; then
  sleep 2
  adb wait-for-device
  if adb shell id 2>/dev/null | grep -q 'uid=0'; then
    adb shell am force-stop "$PKG" || true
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
    adb shell chmod 660 "/data/data/$PKG/shared_prefs/settings.xml" || true
  else
    adb shell am force-stop "$PKG" || true
  fi
else
  echo "Note: adb root unavailable; restarting with dock.txt only."
  adb shell am force-stop "$PKG" || true
fi

adb shell am start -W -n "$PKG/.MainActivity"
echo "=== Waiting 18s for Cengkareng prayer/weather, Chelsea standings, and dock tiles ==="
sleep 18
snap "app-home-seeded-emulator-ci-1920x1080.png"

# Down from populated dock into All Apps Grid (checks whether soccerCard or dock bleeds into grid).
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
