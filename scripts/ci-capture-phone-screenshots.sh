#!/usr/bin/env bash
# Captures real 1080x2400 PNG screenshots from the built Swadaya App APK running on an API 34 phone emulator.
set -euo pipefail

APK="${1:-phone-app/app/build/outputs/apk/release/app-release.apk}"
OUT_DIR="${2:-shots/phone-emulator-ci}"
PKG="com.swadaya.app"

mkdir -p "$OUT_DIR"

echo "=== Phone emulator display & build info ==="
adb shell wm size || true
adb shell wm density || true
adb shell getprop ro.product.model || true
adb shell getprop ro.build.version.release || true

# Suppress background system ANR popups (e.g. Pixel Launcher on cold SwiftShader boot) before resizing.
adb shell settings put global hide_error_dialogs 1 || true
adb shell settings put secure anr_show_background 0 || true

# Force crisp modern phone viewport: 1080x2400 @ 420dpi (~411x914dp), Indonesian WIB timezone.
adb shell wm size 1080x2400 || true
adb shell wm density 420 || true
adb shell settings put global auto_time_zone 0 || true
adb shell cmd time_zone set_auto_time_zone_enabled false 2>/dev/null || true
adb shell setprop persist.sys.timezone Asia/Jakarta || true
adb shell service call alarm 3 s16 Asia/Jakarta 2>/dev/null || true

# Wake screen, dismiss keyguard, and keep awake during capture.
adb shell input keyevent KEYCODE_WAKEUP || true
adb shell wm dismiss-keyguard || true
adb shell settings put global stay_on_while_plugged_in 3 || true
adb shell settings put global window_animation_scale 0.0 || true
adb shell settings put global transition_animation_scale 0.0 || true
adb shell settings put global animator_duration_scale 0.0 || true
sleep 3

dismiss_system_anr() {
  adb shell uiautomator dump /sdcard/anr_check.xml >/dev/null 2>&1 || return 0
  adb pull /sdcard/anr_check.xml /tmp/anr_check.xml >/dev/null 2>&1 || return 0
  local coords
  coords="$(python3 - <<'PY' 2>/dev/null || true
import re, xml.etree.ElementTree as ET
tree = ET.parse("/tmp/anr_check.xml")
for n in tree.iter("node"):
    rid = (n.attrib.get("resource-id") or "").strip()
    if rid in ("android:id/aerr_close", "android:id/aerr_wait"):
        m = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", n.attrib.get("bounds", ""))
        if m:
            print((int(m.group(1)) + int(m.group(3))) // 2, (int(m.group(2)) + int(m.group(4))) // 2)
            break
PY
)"
  if [ -n "$coords" ]; then
    echo "Dismissing system ANR dialog at $coords"
    adb shell input tap $coords || true
    sleep 1.2
  fi
}

echo "=== Installing real Swadaya App release APK: $APK ==="
adb install -r -g "$APK"

# Seed a realistic SwadayaTV dock.txt on /sdcard so the live Dock editor in Aplikasi & Dock has real entries.
LAUNCHABLE="$(adb shell cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER 2>/dev/null | tr -d '\r' | grep '/' | cut -d/ -f1 | grep -v "^$PKG$" | awk '!seen[$0]++' | head -n 4 || true)"
adb shell mkdir -p /sdcard/Android/data/com.swadaya.tv/files || true
DOCK_TMP="$(mktemp)"
printf '# Seeded dock apps for phone remote dock editor check\n%s\n' "$LAUNCHABLE" > "$DOCK_TMP"
adb push "$DOCK_TMP" /sdcard/Android/data/com.swadaya.tv/files/dock.txt || true
rm -f "$DOCK_TMP"

snap() {
  local name="$1"
  local xml_name="${name%.png}.xml"
  dismiss_system_anr
  echo "Capturing $OUT_DIR/$name ..."
  adb exec-out screencap -p > "$OUT_DIR/$name"
  ls -lh "$OUT_DIR/$name"
  adb shell uiautomator dump /sdcard/phone_ui.xml >/dev/null 2>&1 && adb pull /sdcard/phone_ui.xml "$OUT_DIR/$xml_name" >/dev/null 2>&1 || true
}

tap_node() {
  local kind="$1"
  local target="$2"
  dismiss_system_anr
  adb shell uiautomator dump /sdcard/phone_tap.xml >/dev/null 2>&1 || return 1
  adb pull /sdcard/phone_tap.xml /tmp/phone_tap.xml >/dev/null 2>&1 || return 1
  local coords
  coords="$(python3 - "$kind" "$target" <<'PY'
import sys, re, xml.etree.ElementTree as ET
kind, want = sys.argv[1], sys.argv[2].lower()
tree = ET.parse("/tmp/phone_tap.xml")
for n in tree.iter("node"):
    rid = (n.attrib.get("resource-id") or "").strip().lower()
    txt = (n.attrib.get("text") or "").strip().lower()
    desc = (n.attrib.get("content-desc") or "").strip().lower()
    cls = (n.attrib.get("class") or "")
    ok = False
    if kind == "id" and (rid == want or rid.endswith(":id/" + want)):
        ok = True
    elif kind == "text" and txt == want:
        ok = True
    elif kind == "contains" and want in txt:
        ok = True
    elif kind == "desc" and desc == want:
        ok = True
    elif kind == "first_edit" and "EditText" in cls:
        ok = True
    if ok:
        m = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", n.attrib.get("bounds", ""))
        if m:
            x = (int(m.group(1)) + int(m.group(3))) // 2
            y = (int(m.group(2)) + int(m.group(4))) // 2
            print(f"{x} {y}")
            sys.exit(0)
sys.exit(1)
PY
)" || return 1
  echo "Tapping [$kind=$target] at $coords"
  adb shell input tap $coords
}

dismiss_ime_if_shown() {
  if adb shell dumpsys input_method 2>/dev/null | tr -d '\r' | grep -q 'mInputShown=true'; then
    adb shell input keyevent KEYCODE_BACK || true
    sleep 0.6
  fi
}

# Launch MainActivity cleanly
adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS 2>/dev/null || true
dismiss_system_anr
adb shell am start -W -n "$PKG/.MainActivity"
sleep 2.5
dismiss_system_anr
dismiss_ime_if_shown

# 1. Step 1: Sambung (clean default state)
snap "swadaya-app-step1-sambung-emulator-ci-1080x2400.png"

# 2. Open RemoteActivity from Step 1 -> capture Remote D-pad & Perangkat tabs
tap_node id "btnRemote" || tap_node contains "buka remote tv"
sleep 1.5
dismiss_ime_if_shown
snap "swadaya-app-remote-dpad-emulator-ci-1080x2400.png"

tap_node text "Perangkat" || tap_node contains "perangkat"
sleep 1.0
dismiss_ime_if_shown
snap "swadaya-app-remote-perangkat-emulator-ci-1080x2400.png"

# Return to MainActivity Step 1
tap_node desc "Kembali" || adb shell input keyevent KEYCODE_BACK
sleep 1.2

# 3. Enable loopback TCP 5555 inside the emulator so dadb connects to a real live adbd daemon!
echo "=== Checking guest TCP :5555 for live loopback ADB session ==="
if ! adb shell "ss -tln 2>/dev/null || netstat -tln 2>/dev/null" | grep -q ':5555'; then
  echo "Enabling adbd TCP 5555..."
  adb tcpip 5555 || true
  sleep 2
  adb wait-for-device
fi

# Re-bring MainActivity to front in case adbd restart dismissed focus
adb shell am start -n "$PKG/.MainActivity" >/dev/null 2>&1 || true
sleep 1.2
dismiss_system_anr
dismiss_ime_if_shown

auto_accept_adb_dialog() {
  for _ in 1 2 3 4; do
    sleep 1.2
    adb shell uiautomator dump /sdcard/adb_auth.xml >/dev/null 2>&1 || continue
    adb pull /sdcard/adb_auth.xml /tmp/adb_auth.xml >/dev/null 2>&1 || continue
    python3 - <<'PY' >/tmp/adb_tap_cmds.txt 2>/dev/null || true
import re, xml.etree.ElementTree as ET
tree = ET.parse("/tmp/adb_auth.xml")
taps = []
for n in tree.iter("node"):
    txt = (n.attrib.get("text") or "").strip().lower()
    rid = (n.attrib.get("resource-id") or "").strip().lower()
    if "always allow" in txt or "selalu izinkan" in txt or rid.endswith("always_allow"):
        m = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", n.attrib.get("bounds", ""))
        if m:
            taps.insert(0, ((int(m.group(1))+int(m.group(3)))//2, (int(m.group(2))+int(m.group(4)))//2))
    elif txt in ("allow", "izinkan", "ok") and ("systemui" in rid or "android:id/button1" in rid):
        m = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", n.attrib.get("bounds", ""))
        if m:
            taps.append(((int(m.group(1))+int(m.group(3)))//2, (int(m.group(2))+int(m.group(4)))//2))
for x, y in taps:
    print(f"{x} {y}")
PY
    if [ -s /tmp/adb_tap_cmds.txt ]; then
      while read -r cx cy; do
        echo "Auto-accepting USB debugging prompt at $cx $cy"
        adb shell input tap "$cx" "$cy" || true
        sleep 0.4
      done < /tmp/adb_tap_cmds.txt
      break
    fi
  done
}

if tap_node id "host" || tap_node contains "192.168.1.50" || tap_node first_edit ""; then
  sleep 0.5
  adb shell input keyevent KEYCODE_MOVE_END || true
  for _ in $(seq 1 16); do adb shell input keyevent KEYCODE_DEL || true; done
  adb shell input text "127.0.0.1"
  sleep 0.5
  dismiss_ime_if_shown

  # Attempt 1: tap Sambungkan FIRST, then poll sequentially for any USB debugging authorization dialog
  # (never run two uiautomator dump commands concurrently).
  tap_node id "btnConnect" || tap_node text "Sambungkan" || true
  auto_accept_adb_dialog
  sleep 3.5
fi

# If userdebug root is available and still on Step 1, authorize dadb's adbkey.pub in /data/misc/adb/adb_keys and reconnect
adb shell uiautomator dump /sdcard/check_conn.xml >/dev/null 2>&1 && adb pull /sdcard/check_conn.xml /tmp/check_conn.xml >/dev/null 2>&1 || true
if ! grep -q "PERANGKAT TV TERSAMBUNG" /tmp/check_conn.xml 2>/dev/null; then
  echo "Authorizing dadb adbkey.pub via root if available and retrying connect..."
  if adb root >/dev/null 2>&1; then
    sleep 1.5
    adb wait-for-device
    adb shell "for kp in /data/data/$PKG/no_backup/adbkey.pub /data/data/$PKG/files/adbkey.pub; do if [ -f \"\$kp\" ]; then mkdir -p /data/misc/adb && cat \"\$kp\" >> /data/misc/adb/adb_keys && chmod 640 /data/misc/adb/adb_keys; break; fi; done" || true
    adb shell am start -n "$PKG/.MainActivity" >/dev/null 2>&1 || true
    sleep 1
    dismiss_system_anr
    tap_node id "btnConnect" || tap_node text "Sambungkan" || true
    auto_accept_adb_dialog
    sleep 4
  fi
fi

dismiss_ime_if_shown

# Ensure we are on Step 2: Analisa
adb shell uiautomator dump /sdcard/check_step2.xml >/dev/null 2>&1 && adb pull /sdcard/check_step2.xml /tmp/check_step2.xml >/dev/null 2>&1 || true
if ! grep -q "PERANGKAT TV TERSAMBUNG" /tmp/check_step2.xml 2>/dev/null; then
  tap_node id "step1" || tap_node contains "analisa" || true
  sleep 1.5
fi
snap "swadaya-app-step2-analisa-emulator-ci-1080x2400.png"

# Scroll down on Step 2 Analisa to capture category cards & "Tetap Dijaga & Tidak Disentuh"
adb shell input swipe 540 1900 540 650 350 || true
sleep 1.0
snap "swadaya-app-step2-analisa-kategori-emulator-ci-1080x2400.png"

# 4. Step 3: Bersihkan
tap_node id "step2" || tap_node contains "bersihkan" || true
sleep 1.2
snap "swadaya-app-step3-bersihkan-emulator-ci-1080x2400.png"

# 5. Step 4: Pulihkan
tap_node id "step3" || tap_node contains "pulihkan" || true
sleep 1.2
snap "swadaya-app-step4-pulihkan-emulator-ci-1080x2400.png"

# 6. Return to Step 1 -> launch RemoteActivity with LIVE sharedTv session -> capture Aplikasi & Dock!
tap_node id "step0" || tap_node contains "sambung" || true
sleep 1.0
adb shell input swipe 540 700 540 1800 300 || true
sleep 0.6
tap_node id "btnRemote" || tap_node contains "buka remote tv" || true
sleep 1.5
tap_node text "Aplikasi & Dock" || tap_node contains "aplikasi & dock" || true
sleep 3.0
snap "swadaya-app-remote-aplikasi-dock-emulator-ci-1080x2400.png"

# Save logcat excerpt for diagnostics
adb logcat -d -s AndroidRuntime:E SwadayaApp:V > "$OUT_DIR/logcat-phone.txt" || true

echo "=== Captured phone files ==="
ls -la "$OUT_DIR"
