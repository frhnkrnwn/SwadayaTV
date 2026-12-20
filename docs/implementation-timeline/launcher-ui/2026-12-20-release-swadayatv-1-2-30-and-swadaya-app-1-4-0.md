# Precision Home Layout & Localization Fixes (SwadayaTV v1.2.30) and Swadaya App v1.4.0 Overhaul

> Date: 2026-12-20
> Status: verified
> Change type: feature
> Scope: `launcher/` (v1.2.30 Home layout, compact dock mode, Bahasa Indonesia completion, background thread/JSON caching), `phone-app/` (v1.4.0 Warm Twilight UI/UX overhaul, Leanback + Dock editor, safe debloat defaults, `release/app.json` update check, Predictive Back, JUnit suite), `.github/workflows/` (Android TV 1080p & Phone API 34 CI emulator screenshot verification, concurrent release push retry), and public download site (`index.html`, `id.html`, `whats-new.html`, `id-whats-new.html`, `help.html`, `id-help.html`, `site.js`, `docs/`)

## Curated intent

Eliminate all remaining visual clipping/overlap, localization leftovers, and hot-path inefficiencies in SwadayaTV (`1.2.30`) proven via real 1080p Android TV CI emulator captures; deliver a comprehensive Warm Twilight UI/UX, functional, and safety overhaul of the companion Android phone application Swadaya App (`1.4.0`) verified via real API 34 (`1080x2400`) CI emulator captures; and synchronize the bilingual download site with real screenshots and live version/checksum metadata for both apps before publishing OTA releases.

## Acceptance criteria

- SwadayaTV `1.2.30` Home header (`holidayCountdown`, e.g., `"80 hari menuju Idul Fitri"`) maintains a clear gap above `prayerPanel` and `sysPanel` with zero overlap across empty-dock and populated-dock layouts.
- At rest on Home, the All Apps Grid does not bleed cut-off mid-tile slivers at the bottom edge (`PEEK = 0`), and populated-dock mode compacts Home cards cleanly so the focused dock `hero` title sits in a clear gap while `DailyPanel` displays two full lines of Doa translation without truncation.
- All user-visible strings across SwadayaTV (`AppRepository`, `WeatherPanel`, `SoccerData`, `SettingsScreen`, `Wallpapers`, `ButtonMap`, `ButtonActions`, `UpdateActivity`, `RemoteApi`, `remote.html`) and Swadaya App (`MainActivity`, `RemoteActivity`, `AppUpdateCheck`, `Tv`, `RestoreStore`, `bloat.json`) use natural Bahasa Indonesia.
- Swadaya App `1.4.0` preserves reversible `pm disable-user --user 0` behavior, pre-selects conservative categories (`ads`, `tracking`, `bloat`) as `"Disarankan"` while leaving `"extra"` unchecked as `"Opsional"`, grants SwadayaTV optional ADB permissions after install, discovers and launches native Android TV `LEANBACK_LAUNCHER` apps alongside `LAUNCHER` apps, edits `/sdcard/Android/data/com.swadaya.tv/files/dock.txt` live, supports Android 13+ Predictive Back (`OnBackInvokedDispatcher`), and checks `release/app.json` non-intrusively.
- Hard guards hold: `Aktivasi.java` and `UpdateCheck.java` have zero diff, user storage schemas (`LauncherSettings`, `DockConfig`, `ButtonMap`, `RestoreStore`) and signing key (`CN=SwadayaTV`) remain unchanged, and SwadayaTV's release APK stays under 1 MB.
- Real CI emulator screenshot jobs pass for both Android TV (`1920x1080`) and Android Phone API 34 (`1080x2400`), and all 9 site pages pass responsive (`1280`, `768`, `390`, `320` px) and `prefers-reduced-motion: reduce` checks with zero horizontal overflow.

## Outcome

- **SwadayaTV `1.2.30` layout, localization, and hot-path fixes**:
  - Repositioned `clockBlock` (`15dp`), `pills` (`17dp`), and `leftCards`/`sysPanel` (`96dp`) in `launcher/app/src/main/res/layout/activity_main.xml` and updated `centreDatesOnClock()` in `launcher/app/src/main/java/com/swadaya/tv/MainActivity.java`, proving a 19 px clear gap (`y=173` vs `y=192`) between `holidayCountdown` and the top cards.
  - Eliminated bottom-edge mid-tile grid peek (`PEEK = 0`, `PEEK_ALPHA = 0f`) and added `applyCompactCards(boolean hasDock)` across `MainActivity.java`, `PrayerPanel.java`, `WeatherPanel.java`, `SystemPanel.java`, `SoccerPanel.java`, and `DailyPanel.java` (2-line compact Doa translation + typo fix `"orang mukmin"` in `launcher/app/src/main/assets/daily_dua.json`).
  - Localized Android system `"Settings"` app label to `"Pengaturan TV"` (`AppRepository.java`), `"Screen saver"` to `"Penjaga layar"` (`SettingsScreen.java`), BMKG timestamp without `Locale.ENGLISH` AM/PM (`WeatherPanel.java`), Indonesian timezone kick-off badges `WIB`/`WITA`/`WIT` (`SoccerData.java`), built-in Wikimedia wallpaper names (`Wallpapers.java`), and browser phone remote copy + reduced-motion CSS (`RemoteApi.java`, `remote.html`).
  - Replaced per-minute `SimpleDateFormat` / holiday date parsing with static `DateTimeFormatter` & `LocalDate[]` (`MainActivity.java`), bounded `SoccerData` threads via a shared 2-thread daemon `ExecutorService`, memoized parsed BMKG/Aladhan JSON in `CardDetailScreen.java`, and fixed a cold-boot `restoreFocus()` race in `MainActivity.java` where background `applyApps()` could clobber `section == SETTINGS` (opened via `ACTION_SETTINGS` / `ACTION_NET_TRAFFIC`) back to `TOP` while leaving `settingsPage` visible.
- **Swadaya App `1.4.0` Warm Twilight overhaul (`phone-app/`)**:
  - Rebuilt themes, drawables, and layouts (`colors.xml`, `styles.xml`, `activity_main.xml`, `row_*.xml`, `bg_*.xml`, `ic_launcher.xml`, `ic_back.xml`, `ic_mic.xml`) with WCAG AA/AAA contrast (6.77:1 to 18.23:1), `fitsSystemWindows="true"`, 48dp+ touch targets, automatic soft-keyboard dismissal across step/tab transitions, and Android 13+ `OnBackInvokedDispatcher` step navigation.
  - Enhanced `Tv.java` with thread-safe lifecycle management, port validation (`1..65535`), post-install `grantSwadayaPermissions()`, merged `LEANBACK_LAUNCHER` + `LAUNCHER` package queries, deduplicated `formatBrandDisplay()`, and atomic `readDock()` / `writeDock()` sync.
  - Updated `MainActivity.java` and `RemoteActivity.java` with non-destructive `"Disarankan"` / `"Opsional"` presets, offline-accessible `Pulihkan` history and `.sh` script export (using actual ADB port in `RestoreStore.java`), live **Dock Beranda SwadayaTV** editor in `Aplikasi & Dock`, `AppUpdateCheck.java` against `release/app.json`, and JUnit tests (`PlannerTest`, `LauncherApkTest`, `TvParseTest`).
- **CI emulator verification & landing site sync**:
  - Added `.github/workflows/emulator-screenshots.yml` (`capture-tv` on Android TV API 34 `1920x1080` and `capture-phone` on Google APIs API 34 `1080x2400` with live loopback ADB connection), `scripts/ci-capture-screenshots.sh`, and `scripts/ci-capture-phone-screenshots.sh`, plus a 5-attempt `git fetch` + `git rebase` push retry loop in `.github/workflows/release-app.yml`.
  - Updated `site.js` (`[data-app]` live hydration from `release/app.json`), `index.html`, `id.html`, `docs/index.html`, `docs/id.html`, `whats-new.html`, `id-whats-new.html`, `help.html`, `id-help.html`, and real CI screenshot assets `docs/*-emulator-ci.jpg`.

## Verification

- **CI builds, Lint, and unit tests**: Both `launcher` (`lint`, `testDebugUnitTest`, `assembleRelease`) and `phone-app` (`lint`, `testDebugUnitTest`, `assembleDebug`, `assembleRelease`) passed on GitHub Actions (`50605912189` and final pre-merge run).
- **Real CI emulator screenshot & XML bounds audit**: Verified 8 Android TV `1920x1080` PNGs and 8 Android Phone `1080x2400` PNGs with UIAutomator XML bounds dumps (`0` out-of-bounds views, `0` runtime `AndroidRuntime` crashes in `logcat`, 19 px clear header-to-card gap on TV, live loopback ADB `Analisa` + `Aplikasi & Dock` on Phone).
- **Browser responsive & reduced-motion audit**: Verified all 9 collected HTML pages across `1280`, `768`, `390`, and `320` px widths in headless Chromium (`scrollWidth == clientWidth`, `43/43` images loaded cleanly, `0` broken local links, and `prefers-reduced-motion: reduce` pausing autoplay videos and disabling `.screen` tilt).

## Limitations and follow-up

- **Physical TV and phone hardware untested in CI VM**: Real screenshots and functional flows in this session were executed on x86/x86_64 Android 14 CI emulators; physical OEM TV firmware quirks (e.g., vendor wireless ADB pairing dialogs, hardware overscan, and MediaCodec video wallpaper decoding) remain subject to real-device verification.

## Related documentation

- `docs/development.md`
- `phone-app/README.md`
- `docs/implementation-timeline/launcher-ui/2026-12-20-overhaul-warm-twilight-launcher-and-landing-pages.md`
