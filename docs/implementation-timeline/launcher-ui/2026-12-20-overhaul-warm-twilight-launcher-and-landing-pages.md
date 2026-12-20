# Overhaul Warm Twilight Glass Launcher (v1.2.29) and Cheerful Responsive Download Site

> Date: 2026-12-20
> Status: verified
> Change type: feature
> Scope: `launcher/` (Home UI, D-pad routing, cards, Bahasa Indonesia localization) and public download site (`index.html`, `id.html`, `ms.html`, `whats-new.html`, `id-whats-new.html`, `help.html`, `id-help.html`, `site.css`, `site.js`, `docs/`)

## Curated intent

Deliver a cohesive Warm Twilight Glass visual and ergonomic overhaul for SwadayaTV `1.2.29` on Android TV / Google TV alongside a cheerful, lightweight, bilingual (English and Bahasa Indonesia) download site, while preserving all Pro QRIS/token activation logic, OTA update contracts, and saved user data formats.

## Acceptance criteria

- Launcher compiles cleanly and passes `testDebugUnitTest`, `lint`, and R8 `assembleRelease` with release APK size remaining under 1 MB.
- Two-column Home cards route D-pad focus spatially without trapping focus when the dock or cards are empty (`HomeFocusNav` and `HomeFocusNavTest`).
- Muhammadiyah Subuh (+8 min) offset applies consistently between `PrayerPanel` and `Azan` alarms, and `SoccerPanel` pauses background polling whenever Home is off-screen.
- All user-visible Android TV strings and error messages use natural Bahasa Indonesia.
- Public download pages (`index.html`, `id.html`, `ms.html`, `whats-new.html`, `id-whats-new.html`, `help.html`, `id-help.html`, and `docs/` mirrors) share a consistent warm design, geometrically centered logo mark, inline SVG icons (zero raw emoji), honest real-TV screenshots, `prefers-reduced-motion` support, and zero horizontal overflow across `1280`, `768`, `390`, and `320` px viewports.
- Pro activation (`Aktivasi.java`), OTA update checking (`UpdateCheck.java`), and user configuration storage (`LauncherSettings.java`, `DockConfig.java`, `ButtonMap.java`) remain unchanged.

## Outcome

- **Warm Twilight Glass launcher UI (`1.2.29`)**: Updated Home cards, top-bar squircle pills, floating dock tray, warm dusk canvas (`launcher/app/src/main/res/drawable/home_canvas_bg.xml`), zero-allocation spring focus ring (`launcher/app/src/main/java/com/swadaya/tv/GlassHighlightView.java`), jewel-tinted non-banner app tiles (`launcher/app/src/main/java/com/swadaya/tv/TileRenderer.java`), centered brand vectors (`launcher/app/src/main/res/drawable/banner.xml`, `launcher/app/src/main/res/drawable/ic_home.xml`, `launcher/app/src/main/assets/remote.html`), and two-pane Settings (`launcher/app/src/main/java/com/swadaya/tv/SettingsScreen.java`).
- **Spatial 2D D-pad routing**: Added `launcher/app/src/main/java/com/swadaya/tv/HomeFocusNav.java` and `launcher/app/src/test/java/com/swadaya/tv/HomeFocusNavTest.java` so Left/Right crosses between the left card stack (Salat, Cuaca, Sepak Bola) and right stack (Sistem, Sedang Diputar / Harian), Up from Sistem reaches the top bar directly, and Now Playing never traps focus on an empty dock.
- **Reliability, memory, and localization**: Synchronized Subuh +8 min offset invalidation in `launcher/app/src/main/java/com/swadaya/tv/Azan.java` and `launcher/app/src/main/java/com/swadaya/tv/PrayerPanel.java`; gated `launcher/app/src/main/java/com/swadaya/tv/SoccerPanel.java` timers on `setVisible(boolean)` with 5-minute active refresh; moved daily JSON loading off the UI thread with day caching in `launcher/app/src/main/java/com/swadaya/tv/DailyPanel.java`; sampled video wallpaper posters off the main thread in `launcher/app/src/main/java/com/swadaya/tv/MainActivity.java`; eliminated `onDraw` `Locale` allocations in `launcher/app/src/main/java/com/swadaya/tv/GlobeView.java` and `launcher/app/src/main/java/com/swadaya/tv/DreamView.java`; and completed 100% Bahasa Indonesia TV strings including `launcher/app/src/main/java/com/swadaya/tv/TrafficEngine.java` and `launcher/app/src/main/java/com/swadaya/tv/TrafficGeo.java`.
- **Cheerful responsive landing site**: Finished `index.html`, `id.html`, `ms.html`, `whats-new.html`, `id-whats-new.html`, `help.html`, `id-help.html`, `site.css`, `site.js`, `logo-mark.svg`, and `docs/` mirrors with centered 460x460 `logo-mark.svg`, inline SVG icons, honest Xiaomi Mi TV captures, fixed version string formatting (`v1.2.28` instead of `vv1.2.28`), and `prefers-reduced-motion` handling.

## Verification

- **Unit tests (`testDebugUnitTest`)**: 42 test suites, 276 tests passed, 0 failures, 0 errors (`HomeFocusNavTest` 5/5, `AktivasiTest` 18/18, `UpdateCheckTest` 5/5, `DockConfigTest` 6/6, `UsageScoresTest` 8/8, `ButtonMapTest` 6/6).
- **Android Lint (`lint`)**: 0 errors, 4 pre-existing baseline warnings (`DrawAllocation` warning in `GlobeView` resolved).
- **Release build (`assembleRelease` + `netEngineRelease`)**: Built all 4 native ABIs (`arm64-v8a`, `armeabi-v7a`, `x86`, `x86_64`) and R8-minified release APK `launcher/app/build/outputs/apk/release/app-release.apk` (`versionName='1.2.29'`, signed `CN=SwadayaTV, O=SwadayaTV, C=ID`), measuring **934,675 bytes (912.77 KiB / 0.891 MiB)**.
- **Responsive & reduced-motion browser audit**: Verified all 8 HTML pages across `1280`, `768`, `390`, and `320` px widths in headless Chromium via Playwright (32/32 checks with `scrollWidth == clientWidth`, zero element overflow, zero HTTP/JS errors, and verified `prefers-reduced-motion: reduce` video pause + transform reset), plus `scripts/collect-site.sh` packaging (121+ files).

## Limitations and follow-up

- **Unproven on physical TV hardware in this session**: No physical Android TV or ADB-connected device was attached to the build VM; live hardware D-pad feel, real TV overscan, MediaCodec live-wallpaper playback, and live VPN tunnel forwarding on physical TV firmware remain to be smoke-tested on device before publishing a release tag.
- **Release artifacts untouched locally**: `release/tvhome-latest.apk` and `release/version.json` intentionally remain at published `1.2.28` (`build 81`) because official releases require CI injection of `AKTIVASI_HMAC_SECRET` and monotonic `APP_VERSION_CODE` via `.github/workflows/build.yml`.

## Related documentation

- `docs/development.md`
- `docs/features.md`
