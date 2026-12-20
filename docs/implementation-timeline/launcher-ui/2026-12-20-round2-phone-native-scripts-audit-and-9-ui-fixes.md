# Round 2 Security/Reliability Audit (`phone-app`, Native `zdtun`, `scripts`/`tools`) and 9 Emulator Screenshot Fixes

> Date: 2026-12-20
> Domain: `launcher-ui` (`launcher/`, `phone-app/`, `scripts/`, `tools/`)
> Status: Verified locally (`aapt2` + `javac` + `JUnitCore` 18/18 `phone-app` & 294/294 `launcher`, `clang` `libnetengine.so` + `test_native`, `bash -n`, `py_compile`)

## Accepted Intent & Scope

Perform Round 2 line-by-line audit and remediation across `phone-app/**`, native C (`launcher/app/src/main/cpp/**`), `scripts/**`, `tools/**`, and unit test suites, plus resolve 9 confirmed visual/functional defects from CI Android TV and Android Phone emulator screenshots while preserving `Aktivasi.java`/QRIS semantics, backward compatibility of all user data formats, and TV APK `< 1 MB`.

## Key Changes

1. **Swadaya App (`phone-app`) Security, Debloat Safety, & Reliability**:
   - Single-quoted and sanitized `Tv.formatInputTextCommand()` to prevent `/system/bin/sh` command injection over ADB when typing punctuation/metacharacters from Remote.
   - Filtered `Tv.usableHomeLaunchers()` (excluding `FallbackHome`, `setupwraith`, `tv.settings`, `provision`, and factory-test stubs) and hardened `Planner.build()` + `Planner.PROTECTED` (aligned with `tools/disable.sh`) so Google TV / Android TV stock launchers are never disabled without a real surviving Home launcher.
   - Migrated ADB RSA keys to `Context.getNoBackupFilesDir()` with `0600` permissions and added `backup_rules.xml` / `data_extraction_rules.xml` exclusions.
   - Added reference counting (`Tv.acquire()` / `Tv.release()`) for safe session handoff between `MainActivity` and `RemoteActivity`, synchronized `RestoreStore` with dual `model`/`rawModel` matching and shell-safe `.sh` export, added `TvFinder` cancellation handle, hardened `LauncherApk` (`https://`, 64-hex SHA-256, 200 MB cap, partial file cleanup), and added `cmd media_session` + `dumpsys audio` fallbacks to `Tv.volume()`.
2. **Native C (`traffic.c`, `zdtun.c`) & Tooling (`scripts/`, `tools/`)**:
   - Rejected truncated IPv4 (`ihl < 5`) and TCP (`th_off < 5`) headers in `zdtun_parse_pkt()`, clamped TCP Window Scale `<= 14`, prevented `window - in_flight` unsigned wrap-around, guarded `INVALID_SOCKET` in `get_available_sndbuf()`, and freed `tun` on early `NULL` return in `zdtun_init()`.
   - Guarded `FD_SETSIZE`, DNS label index advancement on full buffers, trailing HTTP version stripping, and JNI `ExceptionCheck` in `traffic.c`.
   - Replaced dead `../tui/catalog.toml` references and validated ADB package/key arguments in `scripts/disable.sh`, `restrict.sh`, `restore.sh`, `key.sh`, `env.sh`, `shot.sh`, `sync-football.py`, and aligned `tools/docker/Dockerfile` with SDK 36 + CMake 3.22.1 + NDK 28.2.13676358.
3. **9 Emulator Screenshot Defects Fixed**:
   - **TV #1–#6**: Added `emptyDockHint` onboarding bar & balanced card spacing for empty dock; preserved all 4 `Sepak Bola` standings rows + footer on populated dock; anchored `hero` label directly over focused dock tile & inset `WeatherEffects` raindrops away from screen edges; kept docked apps in `Semua Aplikasi` with pinned header, uniform `1.0x` tile width/indent, and always-visible labels; hid empty `PM2.5 –` / `AQI –` boxes when Copernicus air data is absent; defaulted `LauncherSettings.CLOCK` to 24-hour (`CLOCK_24`) for Indonesia.
   - **Phone App #7–#9**: Added `state_enabled="false"` grey button selectors + Step 3/4/Perangkat guidance cards; fixed Remote instruction text (`"Atur TV"`), true `76×76dp` circular `OK` button (`padCell` layout preservation), and disabled/thumb-hidden Volume slider when `"—"`; humanized `sdk_gphone64_x86_64` to `"TV Android (Emulator)"` (`"● TV Emulator · Android 14"` in compact header), completed 100% Bahasa Indonesia labels in `bloat.json` & `friendlyName()`, and replaced raw Java package subtitles with Indonesian descriptions.

## Verification & Remaining Limits

- Verified locally via `aapt2` + `javac` + `JUnitCore` (`18/18` `phone-app` tests, `294/294` `launcher` tests across 44 suites), `clang` (`libnetengine.so` 57 KB) + `gcc` (`test_native`), `bash -n` (20 shell scripts), and `python3 -m py_compile` (8 Python scripts).
- Live emulator re-screenshots and physical TV/Phone hardware checks were not executed in this offline sandbox VM.
