# How the launcher works

Every feature in detail: what it shows, how to use it, and how it gets its data. For installing, see the [install guides](../README.md#install).

## Overview

- **Dock:** empty by default — the row is yours from the first app you add (change it from the TV or phone, see [Change the dock](#change-the-dock)). The focused app's name appears large above the dock, with a glow in a colour taken from its banner.
- **Top bar** (round icon buttons):
  - **Bell** shows notifications (see below).
  - **Inputs** opens a dropdown with HDMI 1–3, AV and Live TV. It switches through the TV input framework.
  - **The remote's Input button** works again. The TV's hotkey dispatcher opens one named screen of the stock TV launcher for it, so with that disabled the button did nothing. TV Home's accessibility service (the phone remote's, already on) now catches that key (and any set up in [Button Mapper](#button-mapper)), letting every other key through untouched, and opens the TV's own input picker when it has one (PatchWall's on Xiaomi), otherwise this dropdown (`InputsActivity`).
  - **Wi-Fi** shows the connection state by colour and opens Wi-Fi settings.
  - **Settings** (gear) opens the launcher's own Settings (see below); its last row, **About → TV settings**, opens the TV's Settings.
- **Remote:**
  - Down from the dock slides up to all other apps, as many per row as the dock holds (5; 6 or 7 in **Settings → Home screen → Apps per row**). The tiles shrink so a row always fills the same width. Up/Down always move exactly one row.
  - Up from the dock goes to the top bar. Up from the top bar slides down the running-apps screen (see below).
  - Ends of the top bar and rows don't wrap.
  - Back returns to the dock.
  - Home while already home jumps back to the dock.
- **Focus memory:** the last focused tile is remembered, even if the TV kills the launcher.
- **Cards:** the home cards take focus — press OK to refresh just that card, or hold OK to open Settings at the section that belongs to it.
- **Any screen size:** the layout is designed for 960 × 540 dp (1920 × 1080 at density 320). On other TVs the launcher picks the density that keeps those proportions, so a 720p box or a denser screen shows the same layout scaled to fit, not shrunk or overlapping (`UiScale.java`).
- **Button Mapper** (Settings → Button Mapper, optional): new actions for the remote's buttons on a single, double or long press (see [Button Mapper](#button-mapper)).
- **Net traffic** (Settings → Net traffic, optional): which app connects to which server and country, as a list with details and as routes on the Globe (see [Net traffic](#net-traffic-internet-connection-monitor)).
- **Resource use:** about 85–115 MB of memory, idle to after navigating (see the benchmark). There is no blur, video or network polling; the clock updates from the system's minute tick. (The Globe screen saver fetches its live data only while it's on screen.)
- **New apps:** they appear automatically; the grid lists your most used apps first, then the rest A–Z.

## Date, Hijri date and prayer times

The top left shows the big clock with the date and Hijri date stacked beside it, level with the pills. Below it, the prayer card's top lines up with the system card's. It shows today's Subuh, Dzuhur, Ashar, Maghrib and Isya from Kemenag (through Aladhan, method 20). The next prayer is in gold, with a countdown in the card's header. After Isya it shows tomorrow's Fajr.

- **Fetching:** the whole month is fetched once from `api.aladhan.com/v1/calendar/{year}/{month}?latitude=…&longitude=…&method=20` (Kemenag's method) and cached on the TV. It's fetched again only when the city or month changes. If there's no network, it retries when the network comes back, at most once a minute. The display updates on the clock's minute tick.
- **Azan:** at each of the five prayer times the launcher plays the azan (`res/raw/azan.mp3`, bundled in the APK) and slides in a banner like "Azan Maghrib · 19:01" over any app, like the Wi-Fi banner. Apps that support it (Netflix, YouTube) pause and resume afterwards. It only plays while the screen is on and within 2 minutes of the time, and not until the clock is set after a power cut. Switch it off in **Settings → Prayer times → Azan**; **Play azan now** plays it straight away to check the volume. A silent reminder banner ("Maghrib in 5 min · 19:01") also comes before each prayer; set how early (Off, 5, 10, 15 or 30 min) in **Settings → Prayer times → Reminder before prayer**. To use another recording, replace `azan.mp3` and rebuild.
- **Zone:** **Auto** by default: the Indonesian district (kecamatan) the TV is in, from its network location (Google's, from nearby Wi-Fi networks), matched offline to the nearest district point, so no online service is asked. It's looked up when the launcher starts and, if it wasn't found yet, when the network comes back. With no location (location off, no answer, or outside Indonesia) it stays on the last zone found, else Jakarta. Or pick your own district in **Settings → Prayer times → Zone**: all 7,285 kecamatan are built in (`assets/districts.txt`, each with its representative coordinates), searchable by district name, regency/city name or postal code — on the TV and in the phone remote. The card switches straight away and fetches that zone's month.

## Notifications (bell)

The top bar is four round icon buttons: **bell**, **Inputs**, **Wi-Fi**, **Settings**.
- **Wi-Fi:** the button shows the connection state by its colour (green / amber / red). The network name is on the System card's IP line.
- **Bell:** gets an amber count badge when something new arrives. **OK** shows the newest 5. OK on one opens it and clears it, and **Clear all** empties the list.

| Source | How it's detected | OK opens |
|---|---|---|
| TV Home updates | A newer release on GitHub (`releases/latest`, so never a draft or pre-release), checked a minute after the launcher starts, then once a day (an hour later if a check couldn't reach GitHub). A banner shows once per version. | The update: TV Home downloads the release APK, checks its size and SHA-256, and opens Android's installer. Choose **Update**: settings are kept, because Android only accepts an update signed with the same key. It needs "install unknown apps" for TV Home: `build-and-install.sh` allows it, otherwise TV Home asks once. |
| Play Store updates | One alert per app with an update waiting. The Play Store rarely posts its "updates available" notification on a TV, but every update check writes each pending app to the system log (`Finsky: UCtl: For package <app>, first update discovery…`). The launcher reads those lines at start, every hour and right after any app is updated, and keeps its own list, because the log only holds a day or two. An app leaves the list once it's updated, disabled or removed. Reading the log needs `READ_LOGS` (granted by `build-and-install.sh` below Android 13; Android 13+ asks on screen whenever an app reads the log, so there it's read over the launcher's own ADB connection while USB debugging is on). Without either, it falls back to the Play Store's own notification, read from `dumpsys notification`. | That app's Play Store page |
| New HDMI device | HDMI-CEC devices (child inputs under an HDMI port) that appear after start-up. Needs a CEC-capable device. | That HDMI input |
| Bluetooth | A device connecting, or staying disconnected for 2 min. The TV remote and quick reconnects are ignored. | Bluetooth settings |
| Low memory | RAM use above 85 %, checked every minute while the screen is on. Re-arms below 80 %. | TV Manager |

Device and memory alerts, and a new TV Home version, also slide in a short banner over any app. The list is kept in memory, so it starts empty after the launcher restarts.

## Connection indicator

- **The Wi-Fi button shows the state** (icon only; the name is on the System card):

  | State | Icon | Text |
  |---|---|---|
  | Connected | green Wi-Fi | network name |
  | Connected, no internet | amber Wi-Fi with a warning | **No internet** |
  | Disconnected | red crossed-out Wi-Fi | **Disconnected** |

- **Banner:** whenever the state changes, a small banner slides in at the top of the screen for a few seconds, **over any app**. It reads "Wi-Fi connected · name", "name · no internet" or "Wi-Fi disconnected". It's shown by the always-running phone-remote service and uses the overlay permission.
- **"No internet"** uses Android's own internet check. It also appears behind a captive portal, and when Private DNS can't be reached.
- **Settling:** changes are settled for 3 s, and a fresh connection gets 10 s to pass the internet check, so a normal reconnect doesn't flash "no internet".

## Info overlay over apps

A thin bar over every other app, made of three independent **pills**: **network speed** (`↓ 1.2 Mb  ↑ 34 Kb`), **uptime** (`0h26m`, or `2d1h55m`) and a **clock** (always 24-hour). Turn the bar on in **Settings → Info overlay → Show over apps**; it's off by default.

- **Each pill has its own switch and its own position** (left, centre or right): turning a pill on or off, or moving it, swaps places with the pill that was there. (An older "elapsed time since you left home" pill was removed in 1.2.7.)
- **Never on the home screen** (which has its own clock and System card), and not while the screen is off. It comes back as soon as an app is in front.
- **Speed** is all traffic in and out of the TV (`TrafficStats`), in decimal bits per second, updated every 2 s.
- **Cost:** it ticks once a second only while it's showing. On the home screen, with the screen off or switched off, nothing runs.
- It can't be focused or touched, so it never takes a key press from the app underneath.

## Screen savers: Prayer time, Live log and Globe

Three screen savers, all on black and moving so nothing burns in. Everything about them is in TV Home's **Settings → Screen saver** (under Prayer times):

- **Screen saver:** on or off. Off means the TV never starts one.
- **Show:** OK cycles Prayer time → Live log → Globe → the TV's own screen savers (A–Z; ones turned off, for example by Clean up, are left out); the row shows the one in use.
- **Start now:** a preview of the chosen one; any key ends it (on the Globe, any key but the arrows). It works even with the screen saver off: it's switched on just for the preview and back off when you return. TVs that can't start a screen saver on request (Google TV) get TV Home's three from TV Home itself, full screen with the info overlay and other apps' overlays hidden, like the real one; the TV's own start there only when the TV is idle.
- **With Globe chosen:** a switch for each of its layers, listed under [Globe](#globe) below.

Some TVs, like this Mi TV, can't open their screen-saver page from another app, so TV Home sets these itself. That needs `WRITE_SECURE_SETTINGS`, granted by `build-and-install.sh`. Without it, the page offers **Choose a screen saver** (opens the TV's Settings) and **Start now**. The TV's own Settings → Device Preferences → Screen saver still works too.

- **Prayer time:** a big clock with seconds, the date, the Hijri date and today's five prayer times, each with its icon from the prayer card, the next one in amber. The Hijri date and times come from the prayer-times data, so they match the home screen. The whole block moves to a new spot every minute, fading out and in.
- **Live log:** the TV's log, live. Newest lines at the bottom, one per line in a small monospace font: time, level, tag and message. Errors are dim red, warnings dim amber, everything else grey. New lines glide in from below (faster when many arrive at once) rather than jumping. A small clock with seconds sits near an edge. Every minute the log block slides to a new offset (up to 24 dp either way) and the clock jumps to another edge.
  - **When the log can't be read** (no `READ_LOGS`, and USB debugging off), it shows the Prayer time picture instead, and tries the log again every 30 s.
  - It reads the log like the bell's Play Store updates: with `READ_LOGS` below Android 13, else over the launcher's own ADB connection while USB debugging is on.
  - Everything in the log appears on screen, which can include Wi-Fi names or account names.
- **Against burn-in:** nothing is white, the screen is dimmed, and the picture keeps moving even when nothing changes.
- Any key wakes the TV (on the Globe, any key but the arrows).

### Globe

<img src="screensaver-globe.jpg" width="100%" alt="Globe screen saver: the Earth with day and night, the prayer lines, Makkah and your city, live map edits and earthquakes, the space stations and Hubble, a legend and the latest edit and earthquake">

The Earth as it really sits in space right now, filling 90 % of the screen's height, with what's happening on it live.

**Why a globe at all?** Because none of what it shows is flat. The day–night terminator is a real circle sweeping the planet as the Earth turns, and the Maghrib and Fajr lines are the same geometry, drawn from the sun's true position. Qibla is a great-circle bearing, the stations fly real orbits, and the live feeds happen everywhere at once — pressed onto a flat map, all of it distorts. The globe is the one honest shape for it: the Earth as it is at this moment.

- **True to the moment:** the Earth is turned to its real rotation (sidereal time), its axis tilted 23.44° against its orbit (towards the sun in June, away in December), ecliptic north up, and lit by the sun where it really stands. The viewpoint circles it once every 2 minutes, westward, so the land passes west to east. Or, with **Turning: Real time** (Settings → Screen saver), the viewpoint stays still and the Earth turns at its own speed, once a day (about a quarter of a degree a minute), with the stars standing still behind it. There the Sun stands still too, so against burn-in the viewpoint wanders slowly (±20° north and south over about 1½ hours, ±8° sideways over 4 hours), carrying the lit half and the sun glint across about a tenth of the screen; sideways it's slower than the Earth's own turning, so the Earth never looks to turn backwards. It starts facing your prayer zone either way.
- **The sky:** instead of plain black, the Sun where it really stands (in line with the light on the globe, so it hides behind the Earth when you face the night side), the Moon where it really is and in tonight's phase (full, new, crescent or quarter as seen from the Earth, its lit side towards the Sun, its dark side faintly there; it can even cover the Sun in an eclipse), the real stars to magnitude 6.5 (the naked-eye limit) and the 109 Messier galaxies, nebulae and clusters, placed from their catalogued positions and turning with the camera's inertial view. Dim, and nothing white, for burn-in: the Sun is a warm amber disc, the Moon grey. The catalogues aren't in the app: the first time the Globe runs with Sky on, the TV downloads HYG and OpenNGC (about 17 MB, once), keeps just those 9,029 objects (a 0.3 MB file) and draws the stars from then on, offline too. The Sun and the Moon need no download: they're worked out on the TV (the Moon with the Astronomical Almanac's series, within about 0.2°).
- **The maps:** NASA's Earth by day (Blue Marble) and at night (city lights), 1920 × 960, downloaded once from Wikimedia Commons (about 0.5 MB). Until they're in (first run, or offline), the Prayer time picture shows instead and the globe takes over once they arrive.
- **Satellites:** the ISS, Tiangong and Hubble move at their calculated orbital height: in front of the Earth, briefly beyond its rim, then hidden behind it. Their fading trails follow the same paths.
- **The remote:** the arrows turn it. Left and right go round it, up and down tilt it (up to 70°) to see more of the north or south. A press moves it about 10°, and holding keeps it going. Ten seconds after the last arrow it turns on its own again and levels out. Any other key ends the screen saver; it ends on the key's release, so the key never reaches the app underneath. A hint in a top corner says so for the first 8 seconds.
- **The text:** a small clock in a top corner; under it in that bottom corner the legend (each layer's line, dot or icon, with live counts: "52 map edits a minute", "35 earthquakes today"); in the other bottom corner the latest map edit (green dot, how long ago, its comment in quotes), the latest earthquake (orange ring, how long ago, magnitude and place) and the credits. The two sides swap every minute.
- **Against burn-in:** the globe slides to a new offset (up to 24 dp) every minute (and in Real time the viewpoint also wanders slowly, see above), the text swaps sides, the screen is dimmed and nothing is white (the brightest, the sun glint, stays near 65 %).
- **What it costs:** about 12 % of one CPU core on the Mi TV (about 3 % of its four), about 19 % with Wind on. It's drawn with OpenGL ES 2.0, which every Android TV has: one square around the globe whose shader turns each pixel into a spot on the sphere, so there's no 3D model.

Each layer has its own switch (Settings → Screen saver, with Globe chosen). Nothing is fetched for a layer that's off, and everything is fetched only while the Globe runs, then kept in the app's files for offline use.

| Switch | What it shows | From | Fetched | Starts |
|---|---|---|---|---|
| Prayer lines | Where it's Maghrib right now (amber: the sun at −0.833°, on the side where it's setting) and Fajr (rose: −20°, where it's rising; Kemenag's Subuh times put the sun 20° down) | Worked out on the TV | – | On |
| Makkah and qibla | A Kaaba icon on Makkah and a dotted great-circle arc to it from your zone | – | – | On |
| Your zone | A person icon on your prayer zone's main town (Settings → Prayer times → Zone) | – | – | On |
| City lights | The night side's lights | NASA | Once | On |
| Sun glint | The sun's reflection on the sea, where it would mirror towards you; none on land, ice or cloud | Worked out on the TV | – | On |
| Sunlit rim | The atmosphere's edge, brighter and a little warm on the sun's side | Worked out on the TV | – | On |
| Snow and sea ice | A soft white where there's snow or sea ice now (2–3 days behind) | NASA GIBS: SMAP snow, GHRSST sea ice | Every 12 h, ~100 KB | On |
| Sky | The Sun and the Moon (in its real phase) where they stand now, real stars to magnitude 6.5 and the 109 Messier objects, dimmed for burn-in | The Sun and the Moon worked out on the TV; stars from HYG v3.8 and OpenNGC | Once, ~17 MB (0.3 MB kept) | On |
| Clouds | Clouds by day; at night they hide the city lights | [Live Cloud Maps](https://clouds.matteason.co.uk), from EUMETSAT's satellites | Every 3 h, ~390 KB | Off |
| Wind | 900 drifting streaks, faster and brighter where the wind is stronger (10 m above the ground) | NOAA GFS, 1°, the forecast step nearest to now | Every 3 h, ~160 KB | Off |
| Aurora | A green glow on the night side where it's forecast | NOAA SWPC OVATION | Every 15 min, ~150 KB | On |
| Map edits | A green dot for each OpenStreetMap edit saved in the last minute, appearing through the minute and fading over 3 minutes | OpenStreetMap minutely changesets | Every minute | On |
| Earthquakes | Orange rings for the past day's M2.5+ quakes, sized by magnitude (7 dp at M2.5 to 30 dp at about M7); the last hour's pulse | USGS | Every 5 min | On |
| ISS, Tiangong, Hubble | Each with its icon and its path over the last 10 minutes | CelesTrak's orbits; positions worked out on the TV | Every 12 h | On |
| Countries | Now and then (every 10–20 s) a country facing the screen, in the left two-thirds of the globe (the land moves left to right, so it stays in view), pops up: its border drawn on the globe (by the GPU in the globe's own frame, so it turns smoothly with it, even Canada's 6,900 points), a dot on it, and a card with its flag and name (and, for a territory, its country: "Pitcairn Islands · United Kingdom"), about 7 s, following it as the globe turns. 1.5 s after you stop turning with the arrows, the country nearest the middle pops up. Indonesia gets a warm amber card, "Your country". Israel is shown as Palestine, with Palestine's flag (Natural Earth's separate Palestine entry is left out, so it isn't shown twice). All 242 countries and territories; a different one each time | Natural Earth 1:50m (public domain) for the names and label points; Flagpedia (flagcdn.com) for the flags | Once, 3 MB (15 KB of names and 250 KB of thinned outlines kept); each flag (~1 KB) the first time it shows | Off |
| Internet connections (experimental) | Cyan dotted arcs that rise off the globe from the prayer-zone location and come down on up to 24 approximate destination countries (longer routes arc higher). Arcs fade in steps by when the connection was last seen: up to 5 min, full brightness with a glowing dot hopping along the arc and landing with a ping; 5–10 min, 75 %, no hopping; 10–20 min, 50 %, thinner and sparser; 20–30 min, 30 %, thinnest; after 30 min, gone. The legend shows "Net traffic · 16" (connections in the last 30 minutes; "· off" once the monitor is stopped) and the latest app → country | Opt-in local VPN; an offline IP-to-country list (open data, PDDL) and Natural Earth label points | Capture continues across TV apps until stopped; Globe snapshots every 5 s; history at most 30 min | Off |
| Legend | The key, the latest edit and the latest earthquake | – | – | On |

- **Satellites:** CelesTrak publishes each satellite's orbit (two-line elements); `Orbit.java` works out where it is with SGP4, the model those are made for. Tested against the reference implementation: within 10 m for the ISS and Tiangong.
- **Wind:** NOAA sends GFS as GRIB2; `Grib.java` reads it (the complex packing NOMADS uses). Its values matched Open-Meteo's GFS within 0.2 m/s. If the newest run isn't out yet, it takes the one before.
- **Credits** (shown on screen too): Earth, snow and ice: NASA · Clouds: contains modified EUMETSAT data · Aurora and wind: NOAA · Map edits © OpenStreetMap contributors (ODbL) · Earthquakes: USGS · Orbits: CelesTrak · Stars: HYG Database (CC BY-SA 4.0) · Deep sky: OpenNGC (CC BY-SA 4.0) · Countries: Natural Earth (public domain) · Flags: Flagpedia.

## Net traffic (internet connection monitor)

New in 1.15, optional and off until you start it: see which apps on the TV connect where, with each server's name, the protocol and the data used, listed in Settings → Net traffic and drawn as routes on the Globe screen saver. Experimental.

**Pro feature.** Starting capture needs an activated licence — see [Activation (Pro)](#activation-pro) below. Everything else in the launcher is free.

1. Open **Settings → Net traffic** (the notification while it runs opens it too). Capture is off by default and does not start at boot or restart after the service is killed.
2. Read the two notes, choose **Start capture**, and approve Android's VPN dialog yourself. The first use downloads the monitor's engine (about 30 KB for the TV's processor, from the GitHub release of the installed version, checked against fingerprints built into the APK; it isn't in the APK, to keep TV Home small) and about 30 MB of offline IPv4/IPv6 country ranges; allow roughly 60 MB of storage. The downloads happen before traffic is rerouted. If preparation fails, normal routing is left alone.
3. Select **Globe** as the screen saver. The Globe's **Internet connections** layer (Settings → Screen saver) controls drawing only; it does **not** stop capture. Use **Start now** to preview the Globe. Capture continues while other apps play.
4. Net traffic lists the newest 40 connections (up to 256 kept), updating every 3 s while it's open: "App → Country", then the time, the server's name (or its IP/port) and connection starts, with received ↓ and sent ↑ **IP bytes** (including protocol overhead and retransmissions). These are grouped connections, not individual HTTP requests. **OK on one** opens its details: app and package (for a shared system identity, the apps that share it: Android can't say which one connected), server name, address and port (with what the port usually is), protocol (HTTPS and the protocol it asks for, HTTP, QUIC, DNS, DNS over TLS), the request, country, first and last seen, and data.
   - **What can be seen:** the server name comes from the start of each connection, which apps send openly: the TLS hello's server name (SNI) for HTTPS, the Host header for plain HTTP. Plain HTTP also shows its request line ("GET /path"), and plain DNS the name looked up.
   - **What can't:** HTTPS encrypts the path, the query and the data, and QUIC (HTTP/3, used by YouTube and Google) and Private DNS encrypt even the name. Showing those would mean decrypting the TV's traffic, which this monitor doesn't do.
5. Use **Stop capture** (the same row), the notification's **Stop** action, or Android's VPN controls to restore normal routing (the TV's ADB connection drops for a moment when the VPN starts or stops, as the network changes). **Clear history** discards the in-memory list at any time; while capturing, it starts again from then. Starting/stopping a VPN can reconnect streams.
6. **Sleep and Wi-Fi changes:** when the TV's Wi-Fi (or Ethernet) comes back as a new network, for example after a long sleep, the monitor rebuilds its VPN on it by itself, as switching capture off and on would. It takes about a second, and capture carries on. When the TV wakes on the same network, the monitor resets every connection that was open before it slept (their far ends are gone by then), so apps reconnect at once instead of waiting minutes on a dead one; this matters most for Private DNS, which on Android 10 would otherwise resolve nothing for up to about 10 minutes after waking.

While any VPN is up (this monitor's or another), the home screen's System card shows a "VPN" badge in place of the network icon and "VPN · <network>" under the IP, which stays the TV's real address.

The VPN forwards traffic directly on the TV using zdtun; there is **no remote VPN server**, no HTTPS decryption, and no packet/payload logging: only each connection's first outgoing bytes are read, for the server name, HTTP request line or DNS name above, and nothing else of them is kept. Destination IPs are looked up locally, never sent to a geolocation-query service. Raw IPs/app names/totals are memory-only and disappear on process exit or clearing. Aggregation uses 30 one-minute buckets and a 256-endpoint cap; old endpoints can be evicted earlier under load. Nothing before capture starts can be reconstructed.

**Accuracy/coverage:** the plotted origin is the selected prayer zone, not the TV's measured location. IP country data and country label points are estimates, not exact cities/servers; CDNs, anycast, VPNs and missing country mappings affect results. Unmapped connections remain in the list but are not plotted. LAN, loopback, multicast and link-local traffic bypass capture to preserve local remote/casting access. IPv6 is captured only when the TV's network actually has IPv6 (then global-unicast and the standard NAT64 prefix); on an IPv4-only network the VPN offers no IPv6 at all, so apps don't try IPv6 through it and stall. App identification is best effort on Android 10+; older or restricted TVs show **Unknown app**. The system's own DNS lookups (Private DNS such as AdGuard on port 853, or plain DNS on 53) show as **Android system (DNS)**, Google Play services' shared identity as **Google Play services**, other system traffic as **Android system** (including the system identity many built-in apps share, on a Mi TV Android itself and Xiaomi's own services, since it can't say which of them connected), and the launcher's own (weather, Globe data) as **TV Home**. The monitor does not count its protected forwarding sockets twice.

**Performance/reliability:** this occupies Android's single VPN slot, can conflict with an existing VPN, adds native forwarding work, and increases the APK size. The forwarding engine supports up to **128 simultaneous sockets** and may purge flows under pressure, interrupting transfers. Stop capture if a streaming app or network behaves incorrectly. It is experimental until tested with your apps, IPv4/IPv6, DNS, pause/resume, consent revocation and stop/reconnect behavior. Do not enable Android's always-on VPN or “block connections without VPN” for this optional monitor.

**Licenses:** the forwarding library is dynamically linked under LGPL-3.0-or-later; its pinned, unmodified source and notices are in `launcher/app/src/main/cpp/zdtun/`. It isn't in the APK: each release carries it as `netengine-<cpu>-<lib>.so` files, with the licence texts and source notice beside them. The IP-to-country ranges are open data (PDDL), downloaded once; country points are Natural Earth (public domain).

**Always on.** The **Always on** switch in Settings → Net traffic makes capture start again by itself after the TV reboots, so the monitor survives restarts without anyone opening Settings.

### Private DNS

At the end of the same Settings section, **Private DNS** picks the TV's encrypted DNS for every app: **Automatic** (Android's opportunistic mode), **Off**, or one of 12 providers — Google, Cloudflare (plus its Family and Anti-Malware variants), Quad9, AdGuard (plus Unfiltered and Family), Mullvad (plus Adblock), Control D and CleanBrowsing Family. Technically it writes Android's own `private_dns_mode` / `private_dns_specifier` settings (DNS-over-TLS), the same place Android Settings writes, so it applies system-wide, survives reboots, and the home screen's System card reads the state back ("Otomatis · TLS"). Changing it needs `WRITE_SECURE_SETTINGS` from the setup. The phone remote's Settings tab offers the same picker. Note: strict (hostname) mode plus an always-on VPN can break DNS entirely on some boxes — if name resolution dies after switching, go back to Automatic.

## Activation (Pro)

SwadayaTV is free, and the launcher itself is never locked. Two features are Pro: the Net traffic monitor above, and using a photo of your own as the wallpaper. Without a licence they explain instead of starting; with one, they work exactly as described.

Activation is fully offline. **Settings → About → Aktivasi** shows this TV's device code (derived from its Android ID) and the activation status. Enter a code under **Masukkan kode aktivasi** and the TV checks it itself — no account, no server, nothing is sent anywhere. Three forms exist, all made for that one device code:

- **The long token:** a signed (ECDSA) token checked against a public key built into the app. Either permanent or carrying an expiry date.
- **The short code (since 1.2.2):** 8 characters, shown `XXXX-XXXX` — the first characters of an HMAC-SHA256 over the device code, easy to type with the TV remote. Permanent only.
- **The word code (since 1.2.6):** a word you choose yourself (3–12 letters/digits, e.g. `AYAM12345`) plus a 6-character proof suffix from the same HMAC, so the TV can still verify it offline while the code stays memorable. Permanent only, and bound to that one TV.

An expired code simply turns Pro off again, and **Remove activation code** forgets the code on the TV. A factory reset changes the device code, so keep the code you were given somewhere safe: it belongs to the device code it was made for.

**Paying.** The same screen shows this TV's price and a **Cara bayar (QRIS)** row: Rp5.000 plus a unique suffix (Rp5.001–5.999) derived from the device code, and the developer's QRIS (DANA Bisnis) drawn by the app itself. The wording presents it as support: the app stays free, and paying is how viewers support its developer. The buyer scans it with any e-wallet or banking app, pays that exact amount, sends the device code and payment proof to the developer on WhatsApp (0822-5893-4843), and receives the token to enter. The suffix is how a payment in the seller's history is matched to one TV — the seller's generator prints the expected amount for any device code (`jumlah` command). A custom wallpaper already set before activation existed stays set — only choosing or uploading one is gated.

## Now Playing

Under the System card, whenever an app has a media session (RadioStream, Spotify, music apps). The card is only there while something plays; when playback stops it hides again:
- **Shows:** cover art, title, artist, the app and its state (Playing / Paused).
- **Progress:** a progress bar with time when the track has a length; **LIVE** for streams.
- **Buttons:** **Previous**, **Play/Pause**, **Next**, **Stop** and **Open app** (since 1.2.15 the card is a full music control centre: transport goes through the session's own controls, with remote key events as a fallback). Press **Up** from the dock to reach them, Left/Right to move between them, Up again for the top bar.
- **Equaliser:** a 12-bar EQ beside the art, moving with the music. With the Visualizer's permission (RECORD_AUDIO) it draws the real sound; without it, a procedural animation keeps the rhythm.
- **How it reads the session:** this low-RAM TV refuses the permission apps normally use to read other apps' media sessions (notification-listener access). So:
  - **Detecting playback:** every 4 s the card asks Android whether any audio is playing, which is nearly free. Only if something is playing does it read `dumpsys media_session` (the `DUMP` permission, granted by `build-and-install.sh`). That gives the app, title, artist, state and elapsed time.
  - **USB debugging on:** once a session is found, a small helper (`MediaHelper`) starts as the shell user over the launcher's loopback ADB connection and reports the session every 2 s, with cover art, track length and position. It costs about 23 MB and stops when playback ends.
  - **USB debugging off:** no cover art or progress bar, so the app icon stands in.
  - **When it runs:** all of this only while the home screen is up and in focus. It stops under the screensaver.
- **Apps that pause when hidden** (YouTube, Netflix) don't show up while you're on the home screen, because their session ends.

## Running apps (Up from the top bar)

Press **Up** on the top bar and the home screen slides away. A screen with three borderless columns comes down from above. Column 1 lists the running apps; columns 2 and 3 are empty for now.

- **What's listed:** apps you can launch that have a process right now (from `dumpsys activity lru`, which uses the `DUMP` permission). Each row shows the icon, name, memory and state: **On screen**, **Service** (playing or running a foreground service), **Recent** or **Cached**. The most active apps come first, then the biggest.
- **Left out:** the launcher itself, and apps with an enabled accessibility service (Button Mapper). Closing Button Mapper would stop the remote's remapped buttons.
- **Remote:** Up/Down move between rows. **OK** force-closes the focused app (the round ✕ button turns amber on the focused row). Down past the last row, or **Back**, returns to the top bar.
- **Hold OK** (or Menu) on an app: **Hide from this list**, **Force close** or **Open**. Hidden apps aren't offered for force close. They're kept under a **Hidden apps (n)** row at the bottom of the list (only while one of them is running): OK on it shows them, and OK on a hidden app gives **Show in list again**. The hidden list is saved on the TV and survives restarts and reinstalls (not a clean uninstall).
- **USB debugging on:** force close runs `am force-stop` over the launcher's loopback ADB connection, so it closes anything, including apps that are playing. Memory (resident size, from `/proc/<pid>/status`) is read the same way.
- **USB debugging off:** the launcher can only use Android's background kill (`KILL_BACKGROUND_PROCESSES`). It can't stop apps that are on screen or running a service, and the screen says so. Memory isn't shown.
- **Refresh:** the list is read when the screen opens and after each close. Nothing runs while the screen is closed.

## Speed test

**Settings → Speed test** (under Running apps) measures the TV's download speed and latency against **fast.com** (Netflix). On an Indonesian line fast.com's servers often sit inside the ISP (a Netflix cache), so the result reflects streaming speed. It needs no USB debugging — it's plain HTTP from the launcher — and keeps the last 10 results so they can be compared.

- **Run speed test:** a few quick latency round-trips, then a ~10-second download over a few connections. The speed climbs live as it runs; the latency is the quickest round-trip (shown below the Run row). If audio or video is playing when you start, it asks first (press OK again) rather than stutter it.
- **History:** the last 10 runs, newest first, each as "93.1 Mbps · 5 ms" tagged **fast.com**, with the network it ran on (Wi-Fi name, or Ethernet) and how long ago. **Clear history** (press OK twice) empties the list.
- **No phone remote:** like Net traffic, the speed test is on the TV only.

## Settings (gear)

**Quick actions:** hold OK (or press Menu) on the gear for a short menu under it:

| Action | What it does |
|---|---|
| Start screen saver | Starts the chosen screen saver now |
| Sleep timer | Turns the TV off in 30, 60, 90 or 120 min, or Off when one is set; the menu shows the minutes left. The same timer as the phone remote's |
| Sleep now | Standby, like the remote's power button |
| Restart… | Asks first ("Restart the TV?", Cancel focused), then restarts the TV. Without USB debugging: opens the TV's own power menu (Sleep mode, Restart, Power off) to choose there |
| Shut down… | Asks first ("Turn the TV off completely?", Cancel focused), then turns it fully off; the remote's power button starts it again (a full start, slower than from standby). Without USB debugging: the TV's own power menu, as above |

**What needs USB debugging:** nothing to sleep. An app can't put the TV to sleep, restart it or turn it off by itself, so:
- **Sleep now and the sleep timer** use TV Home's accessibility service (the one that gives the phone remote Back and Home): its "lock screen" action turns the screen off like the power button. It stays on with USB debugging off. If it's off too, they use the loopback ADB connection instead.
- **Restart and Shut down** run `reboot` / `reboot -p` as the TV's shell over the loopback ADB connection, so they need USB debugging on. Without it, the accessibility service opens the TV's own power menu instead, and the TV's Restart and Power off do it from there.

The gear at the end of the top bar opens the launcher's Settings: categories on the left, their options on the right. Left/Right switch sides, OK changes the focused option (switches flip, choices cycle, ›-rows open a list), Back steps out (list → options → categories → home). Changes apply straight away and are kept in the launcher's `settings` prefs. Everything starts as the launcher behaved before Settings existed.

| Category | Options |
|---|---|
| Home screen | Clock Auto / 12-hour / 24-hour, apps per row (5, 6 or 7: the dock and the app list), System card, Now Playing card (the Weather card is under Weather), wallpaper dim (Off/Low/Medium/High), wallpaper (Bing daily photo, seven built-in photos, your pictures or none), weather effects on/off (they work with the Weather card off too). A hidden card's column closes up. |
| Prayer times | Prayer card on/off, zone (Auto from the TV's location, or a picker), azan on/off, reminder before prayer (Off / 5 / 10 / 15 / 30 min), play azan now |
| Weather | Weather card on/off and the place (Auto, or any of the 7,285 districts) |
| Most used | Week starts on (Monday / Sunday), leave out (app picker) — feeds the usage order of the grid |
| Screen saver | On/off, which one (OK cycles Prayer time, Live log, Globe and the TV's others), Start now (preview); with Globe chosen, a switch for each of its layers (clouds, wind and countries start off) |
| Net traffic | Start / Stop capture with its status (a spinner with "Starting…" / "Stopping…" while it changes), Always on (capture restarts by itself after a reboot), Clear history (any time; while capturing, the list starts again from now), two notes, the latest connections (see [Internet connection monitor](#net-traffic-internet-connection-monitor)), and **Private DNS** (see below) |
| Notifications | TV Home updates, Play Store updates, new HDMI devices, Bluetooth, connection status, low memory (each on/off), low-memory level 80/85/90 % |
| Info overlay | Show over apps on/off (off by default), and for each pill (network speed / uptime / clock) its own switch and position (left / centre / right) |
| Phone remote | Remote on/off (the banner and bell keep working when it's off), its address, forget all paired phones (press OK twice), and each paired phone with when it was last used and its own Forget (OK twice) |
| Button Mapper | The buttons with new actions, Add a button (press it), Add the Back button, long-press time (Short / Medium / Long), double-press time (Fast / Medium / Slow); see [Button Mapper](#button-mapper) |
| Running apps | Apps hidden from the running-apps screen; OK shows one again |
| Speed test | Test from fast.com, Run speed test (download + latency, live while it runs), the last run's latency, and the last 10 results. See [Speed test](#speed-test) |
| About | Version, install time, APK size, Check for updates (shows the last check's answer, from here or the bell's daily check: "You have the latest version", or the row becomes "Update to x.y.z" to download and install it, settings kept), TV settings |

## Button Mapper

<table>
  <tr>
    <td width="50%"><a href="button-mapper.jpg"><img src="button-mapper.jpg" width="100%" alt="Settings → Button Mapper: the Red (183) and Green (184) buttons with their actions, Add a button and timing"></a></td>
    <td width="50%"><a href="button-mapper-button.jpg"><img src="button-mapper-button.jpg" width="100%" alt="The Red (183) button's page: single press opens an app, double and long press Normal, and Remove this button"></a></td>
  </tr>
</table>

New in 1.16. **Settings → Button Mapper** gives the remote's buttons new actions, for a single press, a double press (two quick presses) or a long press (holding it). It works with USB debugging off.

- **Add a button:** choose Add a button, then press the button on the remote. It's listed by name with its Android key code, e.g. "Red (183)". A button the TV keeps for itself, like Power, never arrives, so it can't be added. Back cancels, so Back has its own row, **Add the Back button**. The arrows and OK can't be added: they move around the TV.
- **Actions:** Normal (what the button does), Nothing, Open an app (the list shows each app's icon), Home, Back, Recent apps, Android settings, Wi-Fi settings, Sound settings, App settings, TV Home settings, Power menu, Assistant, Inputs, Start the screen saver, Sleep, Quick menu, Take a screenshot (Android 9+, Android's own, saved where the TV keeps screenshots), Mute, Volume up, Volume down, Play / pause, Next track, Previous track, Info overlay on or off, Net traffic on or off.
- **Only what the TV has:** a Settings page or the assistant that this TV doesn't have isn't listed (on the development Mi TV the assistant isn't; Take a screenshot needs Android 9).
- **Normal:**
  - A remapped button's presses are taken to tell single, double and long apart, so "Normal" has to be played back by TV Home. Without USB debugging, an app can do that only for some keys:
    - Back, Home and Recent apps (the accessibility service);
    - volume and media keys (Android's audio service);
    - Input (TV Home's picker), Settings and Notifications.
  - These buttons can have any press remapped and keep the others normal.
  - Other buttons (Menu, colour keys, app buttons…) can have their single press remapped any time. They get a double or long press once their single press has an action too, and setting the single press back to Normal clears them.
- **Timing:**
  - A button with a double-press action waits a moment after one press (the double-press time) to see if a second comes. Buttons without one act at once.
  - A long press fires after the long-press time, while the button is still held.
  - A remapped button loses an app's own long press for that button.
- **Fixing a mistake:** on the Button Mapper page every button works normally, so a mapping can always be changed there. The phone remote's Settings tab has **Reset all buttons**, which puts every button back to normal (it asks first).
- **How:** TV Home's accessibility service (the phone remote's, already on) sees every key before apps do. It takes only the remapped buttons; every other key passes through untouched.
- **Other remapping apps:** a button remapped both here and in another app (any app that catches keys through accessibility) does both. Remap each button in one place only.

## Weather

Under the prayer card (its title has a ring sun, apart from the prayer card's solid one): today's weather and two air-quality readings for your place.

```
☀ WEATHER · CENGKARENG               Partly cloudy
☁ 28–28°C FEELS 33°C        PM2.5 137              AQI 117
☀ MORNING ☁ AFTERNOON ☁ NIGHT  VERY UNHEALTHY        SENSITIVE
BMKG · 22:54                 Haze 0.59 · COPERNICUS  PM2.5 137 · COPERNICUS
```

Each air-quality gauge is three lines: the value on the first line, the band name alone on its own line — written out in full, in the band's colour — and the detail plus source on the last line. Since 1.2.18 the band is never squeezed beside the number, so a long band like "SGT TIDAK SEHAT" is never cut off into "TIDA…" again. The gauge keeps exactly the same height as before, so the cards below it never move.

| Part | What it shows | From | Fetched |
|---|---|---|---|
| Weather | The title with the city and today's outlook in words ("Light Rain", "Partly Cloudy"); today's low and high from BMKG (°C); an icon each for the morning, afternoon and night (no rain, cloudy, rain, thunderstorms); when the forecast was fetched | BMKG's open forecast (api.bmkg.go.id, no key), per kelurahan, three days every three hours | Hourly |
| AQI | Copernicus's US AQI for the city, its band in the band's colour (Good, Moderate, Unhealthy for sensitive groups, Unhealthy, Very unhealthy, Hazardous), and the reading's hour | Copernicus Atmosphere Monitoring Service, via Open-Meteo (CC BY 4.0, no key) | Once an hour |
| PM2.5 | Fine particles (µg/m³), its band on the same breakpoints the US AQI uses for PM2.5, and the haze's aerosol optical depth | Copernicus, via Open-Meteo | Once an hour |
| Feels | Beside the range: how hot it feels now (heat and humidity together, the heat index), after a small word: "FEELS 35°C". Hidden until it first loads. | BMKG's nearest forecast slot for the city (temperature and humidity) | Hourly, with the forecast |
| AQI | The US Air Quality Index for the city and its band (≤50 green, ≤100 yellow, ≤150 orange, ≤200 red, ≤300 purple, above maroon, as pastels); PM2.5 (µg/m³) and haze: the aerosol optical depth, how much the air's particles dim the sunlight (about 0.1 clear, 0.5 hazy, 1 or more thick haze); the model's hour | The EU's Copernicus Atmosphere Monitoring Service (CAMS) model, through Open-Meteo (no key) | Once an hour, at the start of each hour (its values are hourly) |


- **AQI and PM2.5.** Copernicus gives both for the city: the US AQI with its band, and the fine-particle concentration beside it, so a hazy day is readable at a glance.
- **Where:** Settings → Weather. **Location** is Auto by default: the Indonesian district nearest the TV (from the same location the prayer zone is found from; the bundled district list carries each kecamatan's coordinates, so nothing is asked online). With no location, or a place picked by hand, it's the prayer zone. Any of the 7,285 districts can be picked, by name or postal code. The TV's location is kept only on the TV, rounded to about 100 m.
- **The forecast text** is BMKG's own English description (`weather_desc_en`: "Partly Cloudy", "Light Rain"); the Indonesian description is used when the English one is missing.
- **Offline:** everything is kept in `files/weather/` and shown from there straight away. A reading over 3 hours old turns grey, and a part that has never loaded shows "–".
- **BMKG has no public warnings feed in this API:** the card shows the forecast and air quality; BMKG's early warnings aren't shown yet.
- **Weather effects** (Settings → Home screen, on by default): the home screen shows the weather as it is now, behind the cards, from ECMWF's weather code (fetched with the feels-like, every 15 min):
  - **Drizzle or fog:** a misty glass with fine droplets.
  - **Rain:** small drops land on the glass and stay, more of them the heavier the rain; the big ones run down it, wiping a clear trail and leaving a few droplets in it, and slide off the bottom, so no big drop hangs on the glass. Each drop shows the wallpaper behind it shrunk and upside down, as real water does.
  - **Thunderstorm** (BMKG's weather code 95–99): soft lightning flashes every 5–13 s, sometimes a double flash.
  - **Unhealthy air** (API over 100): a faint warm haze.
  - **It plays, then settles:** for 45 seconds after home comes back to the front, or the weather gets worse, then everything stops where it is and the screen is still, so a home screen left on uses no CPU for it. It runs at about 30 frames a second while it plays. When the rain stops, the glass clears over 2–3 seconds.
- **Credits:** Weather: BMKG (api.bmkg.go.id) · Feels like: BMKG's temperature and humidity (heat index) · Air quality: Copernicus Atmosphere Monitoring Service, via Open-Meteo (CC BY 4.0).

## Football card

Under the Weather card: your favourite team's next match, its recent form, its last result and the league table — with your team highlighted at its real position (top three, a separator, then your team's row when it sits outside the top places; the full table position and points are always shown).

- **Your team:** pick it in **Settings → Home screen → Football card**, or from the phone remote's Settings tab — the picker shows every team **with its crest**, for all seven leagues: Premier League, La Liga, Serie A, Bundesliga, Ligue 1, Liga Champions (UCL) and Liga 1 Indonesia.
- **Data:** a server-side sync refreshes every league's fixtures and standings **every 15 minutes** (ESPN first, TheSportsDB as fallback, football-data.org as last resort; Liga 1 comes from the official ileague.id), and the TV caches the same data for 15 minutes. OK on the card refreshes it; holding OK opens the related Settings.
- **Live score (since 1.2.17):** while your favourite is playing, the card polls ESPN's scoreboard for that league **every 30 seconds** and merges the live score and minute into the card — the delay target is under a minute. Polling starts when the synced data says the match is live (or its kick-off has passed) and stops at full time, keeping the final score until the next sync. Liga 1 has no ESPN board, so it follows the 15-minute sync.

## Daily verse and prayer

The Daily card (Harian) shows one Qur'an verse and one daily prayer, chosen fresh every day:

- **The stock (since 1.2.18):** **2,494 verses** and **145 prayers**, bundled in the APK (`daily_quran.json`, `daily_dua.json`) — no network needed. Verses are the **Tanzil Uthmani** Arabic text (CC BY 3.0) with the **complete Kemenag Indonesian translation**, never summarised or cut; prayers come from Hisnul Muslim (Indonesian edition) and other daily-dua collections, each entry reviewed so only the prayer text itself is kept.
- **Only what fits:** from the full 6,236 verses, the card keeps the ones whose complete Arabic *and* complete translation fit the card whole — 2,489 verses from 111 surahs (three surahs have no verse short enough, so they are left out rather than truncated). The five original verses and prayers are kept verbatim at the head of the stock.
- **Rotation:** the entry is picked by the **epoch day** (`LocalDate.toEpochDay()` modulo the stock size), so the whole stock cycles instead of only the first 365 entries: a verse repeats after about **6.8 years**, a prayer after 145 days.

Usage counting no longer has a card of its own (the weekly Most used card was removed in 1.2.4); it now only orders the app grid and the phone remote's app list.

- **The grid:** most used first by **all-time** use (since the launcher started counting), every app included, even the ones left out of the count. Apps never used stay A–Z after them. The phone remote's app list uses the same order. The grid refreshes every time you come back to the home screen.
- **How time is counted, per day:**
  - **Visible time.** This counts watching HDMI or tuner through Live TV, which Android barely counts as "foreground".
  - **Background playback (e.g. RadioStream audio)**, but only on days the app was also on screen. On this TV a group of always-on services, such as an overlay app, MiLink and Live TV's service, log identical whole-day service times that aren't real use.
  - **On Android 8 and 9** (e.g. an older Mi Box), Android only reports foreground time, so that's what counts. Background playback isn't counted there.
- **Excluded apps:** Live TV (`com.mediatek.wwtv.tvcenter`) is left out of the ranking. It's only the screen for HDMI, AV and the antenna, so its time is input-watching time, not app use. To leave out more apps, tick them in **Settings → Most used → Leave out** (`usage_excluded` in apps.xml is only the default).
- **Usage access:** turn it on in **Settings → About → Usage access**, which opens Android's own toggle; `scripts/build-and-install.sh` grants it too (`adb shell appops set com.swadaya.tv GET_USAGE_STATS allow`). Without it the grid stays A–Z.
- **History:** the launcher keeps its own copy of each day's times for the last 7 days (`files/usage-history.json`), which always includes the week's first day whichever day it starts, because this TV has no clock battery: after a power cut it boots thinking it's 1974 until internet time fixes the clock, and that jump pushes Android's own usage history out of the week. The copy is only saved while the clock is right, and each day counts whichever is larger, the copy or Android's figure. Standby doesn't affect any of this; only a real power-off does.
- **All-time total (grid order):** when a day leaves the 7-day copy, its times are added to `files/usage-alltime.json`. The grid ranks by that total plus the days still in the copy, so it survives reboots and power cuts. It starts from zero: only use the launcher itself counted.

## System panel

The card sits under the pills, starting at the Inputs pill. It shows:

| Row | Cells |
|---|---|
| 1 | CPU clock (average of the cores), RAM used/installed (2 GB; the ~250 MB the firmware reserves for video counts as used), storage used/total for the whole 16 GB chip as in Settings (system partitions count as used), uptime |
| 2 | IP address, Wi-Fi signal (dBm and link speed), Private DNS (Android 9+), USB debugging |

- **Bars:** RAM and storage turn amber over 80% and red over 92%.
- **USB debugging:** shows amber **ON :5555** while network ADB is open, and green **OFF** once you switch it off. It updates the moment the setting changes.
- **CPU:** this firmware blocks apps from reading true CPU load, and the TV has no temperature sensor service. `/proc/stat`, `/proc/loadavg` and the thermal zone are all denied by SELinux, and the thermal HAL is absent. So the card shows the cores' current clock instead. The `ondemand` governor raises it under load. For real CPU % use `adb shell dumpsys cpuinfo`.
- **Refresh:** CPU, RAM and uptime refresh every 2 s, only while the home screen is on screen; the card stops sampling when the app grid or another app is open. Storage refreshes every 30 s. Network and USB values only change on events.
- **Code:** the card lives in `launcher/app/src/main/java/com/swadaya/tv/SystemPanel.java`.

## Phone remote

Open **http://\<TV IP\>:8486** on your phone, on the same Wi-Fi (Settings → Phone remote on the TV shows the exact address). For **full screen**: on Android, tap the TV's name at the top (it hides the address bar; tap it again to leave, and it's remembered after a reload). On iPhone, use **Share → Add to Home Screen** and open it from there: it opens full screen, like an app.

<table>
  <tr>
    <td align="center" width="33%"><a href="remote-home.jpg"><img src="remote-home.jpg" alt="Remote tab: swipe pad, Back, Home, playback, volume, screenshot and keyboard"></a></td>
    <td align="center" width="33%"><a href="remote-tv.jpg"><img src="remote-tv.jpg" alt="TV tab: Now Playing, prayer times, system, power, inputs and Send to TV"></a></td>
    <td align="center" width="33%"><a href="remote-apps.jpg"><img src="remote-apps.jpg" alt="Apps tab: dock editing and all apps, most used first"></a></td>
  </tr>
  <tr>
    <td align="center"><b>Remote</b>: swipe to move, double-tap for OK, plus Back, Home, media, volume, typing and screenshots</td>
    <td align="center"><b>TV</b>: what's playing, prayer times, system, power and sleep timer, inputs, and Send to TV</td>
    <td align="center"><b>Apps</b>: running apps, the dock, then every app with the most used first. Hold one for more</td>
  </tr>
  <tr>
    <td align="center"><a href="remote-files.jpg"><img src="remote-files.jpg" alt="Files tab: TV storage and the Wallpapers folder"></a></td>
    <td align="center"><a href="remote-settings.jpg"><img src="remote-settings.jpg" alt="Settings tab: clock, cards, wallpaper dim and wallpaper choices"></a></td>
    <td></td>
  </tr>
  <tr>
    <td align="center"><b>Files</b>: browse the TV's storage, upload from the phone, open files on the TV</td>
    <td align="center"><b>Settings</b>: the TV's Settings, with wallpaper thumbnails and a searchable zone list</td>
    <td></td>
  </tr>
</table>

**Pairing (once per phone):**
1. Tap **Show PIN on TV**. A 6-digit PIN appears in the middle of the TV for 60 seconds.
2. Type it on the phone. The phone's name above it starts as a random one ("Calm Otter"); change it if you like. The phone keeps a token.
3. After 5 wrong tries the PIN is voided and you ask for a new one.

**Phone names:** the list of paired phones (Settings tab) uses the name typed when pairing. Without one, it guesses from the browser, but Chrome no longer tells plain-HTTP pages the phone's model: its browser description reads "Android 10; K" on every phone, so those show as "Android phone". **Rename** next to "(this phone)" in that list names it.

**Unpairing:** the broken-link button next to the TV's name.

| Tab | Does | Works |
|---|---|---|
| Remote | Swipe = D-pad, double-tap = OK | Home screen always. **In any app while USB debugging is on**; otherwise the pad dims in apps |
| Remote | Keyboard, Delete, Enter (only shown while USB debugging is on) | Type into any text field on the TV, e.g. YouTube or Netflix search (letters, numbers, symbols) |
| Remote | Back, Home | Everywhere, through the launcher's accessibility service |
| Remote | Screenshot (only shown while USB debugging is on) | Captures whatever is on the TV and shows it on the phone; **Save** downloads the PNG, or press and hold it to save to Photos. DRM video (Netflix, etc.) comes out black |
| Remote | **Live screen** (since 1.2.14) | Watch the TV screen from the phone: a 960 px-wide JPEG refreshed about every 2 seconds (`/api/screenshot`). DRM apps come out black |
| Remote | **Voice commands** (since 1.2.16) | The microphone button uses the browser's speech recognition in Indonesian. A final result starting with "buka …" or "jalankan …" opens the matching app (one match opens it, several ask which); anything else is dictated into the keyboard box and mirrored to the TV like typing |
| Remote | Play/Pause | Whatever is playing (Netflix, YouTube, RadioStream…) |
| Remote | Vol −, Mute, Vol + | Everywhere; shows the TV's volume bar, and the new volume number (or *Muted*) on the phone for a moment |
| TV | **Now Playing**: app, title and state, with Play/Pause, Stop and Open app | Everywhere |
| TV | **Prayer times**: today's five, the next one highlighted with a countdown | Everywhere |
| TV | **System**: CPU clock, RAM, storage, IP and network, Wi-Fi signal, uptime | Everywhere |
| TV | **Notifications** (only when there are some): what the bell shows. Tap one to open it on the TV; **Clear all** | Everywhere |
| TV | **Power**: Sleep now, Restart (asks first), and a sleep timer (30, 60 or 90 min, or Off) | Sleep and the timer: TV Home's accessibility service **or** USB debugging on. Restart: **USB debugging on** |
| TV | **Send to TV → Message**: up to 120 characters, in a box over any app (like the pairing PIN) that stays until someone presses **OK** or **Back**, on the TV remote or the phone. Volume still works while it shows | Everywhere |
| TV | **Send to TV → Link**: YouTube links open in the YouTube app, Netflix links in Netflix, other links in a browser if the TV has one | Everywhere |
| TV | **Inputs**: HDMI 1–3, AV, Live TV | Everywhere |
| Apps | **Running**: what's running, its memory and state; **Close** force-closes, **Hide** hides it (here and on the TV) | Everywhere |
| Apps | Dock, then all apps most-used first. Tap to open; **hold** (or right-click) for Open, Add to/Remove from dock, Force close and Disable | Disable needs **USB debugging on** |
| Apps | **Disabled from this phone**: Enable brings an app back. **Free up cache (all apps)** clears every app's cache | **USB debugging on** |
| Files | Browse internal storage and USB drives. Upload from the phone (with progress), download to the phone, open a video, photo or song on the TV | Everywhere |
| Settings | The TV's Settings from the phone: clock, cards, wallpaper dim, **wallpaper** (thumbnails, or upload a photo and set it in one go), prayer **zone** (searchable by district or postal code), azan, reminder, **Play azan now**, **football team with crests**, Private DNS, Most used week and Leave out, notifications. Changes show on the TV straight away | Everywhere |

**How it works:**
- **No ADB, so USB debugging can be switched off.**
- **Server:** the launcher runs a small foreground service (`RemoteService`) with an HTTP server on port 8486 (`RemoteServer`). It serves `assets/remote.html`.
- **What drives each action:**
  - D-pad keys go to the launcher's own focus logic.
  - Back and Home use `RemoteAccessibilityService`, which only performs those two actions and doesn't read the screen.
  - Media keys and volume go through `AudioManager`.
  - Apps and inputs are normal intents.
- **What it can't do:** without ADB it can't press D-pad keys or type inside other apps. Use the physical remote there.

**D-pad and typing in any app (USB debugging on):**
- **How it works:** Android doesn't let an app press keys in other apps, and on this TV the ADB shell can't write to the remote's `/dev/input` devices either (SELinux). It can create a virtual USB keyboard through `/dev/uhid` with Android's own `hid` command, so the launcher (`AdbKeys`):
  1. Opens an ADB connection to itself (`127.0.0.1:5555`, via the dadb library).
  2. Registers a virtual **keypad** with arrows, Enter, Esc and Delete.
  3. Sends key reports to it, about 50 ms per press.
- **Typing:** uses a second virtual **keyboard**, which is removed after a minute idle. While it exists, Android treats the TV as having a physical keyboard and hides the on-screen keyboard. The keypad has no letter keys, so it doesn't do this.
- **First use:** the TV asks **"Allow USB debugging?"** for the launcher's own key. Tick *Always allow* and accept. The fingerprint is the launcher's key in its private storage.
- **It connects** when a paired phone opens the remote, and drops when USB debugging is turned off. Then the remote falls back to home-screen-only, and the page says so.
- **After a reboot** network ADB (port 5555) may be off again. Turn it back on to get in-app D-pad.
- **Cost:** each virtual device is a small `hid` process, about 20 MB. The keypad is created on the first phone-remote key press inside an app and removed after 5 minutes without one; the keyboard only exists while typing (1 minute idle).
- **Security:** while debugging is on the launcher has ADB shell access, the same power network ADB already gives anyone on your Wi-Fi. Only paired phones can use it.

**Power and sleep timer:**
- **Sleep** uses TV Home's accessibility service (its "lock screen" action, like the power button), else the TV's sleep key over the launcher's ADB connection (`input keyevent KEYCODE_SLEEP`), so Sleep and the timer show while either is on. **Restart** runs `reboot` over the ADB connection, so it only shows while USB debugging is on.
- **Sleep timer:** a banner on the TV when it's set and one minute before, then the TV sleeps. Setting a new time replaces the old one; it's forgotten if the launcher restarts.

**App manager (USB debugging on):**
- **Disable** runs `pm disable-user --user 0`, so the app is hidden and can't run, but nothing is uninstalled and its data stays. **Enable** reverses it.
- **Never disabled:** this launcher and any other home-screen app, the TV's keyboard, Settings, the system UI, Play Store and Play Services, and the TV-input packages. Only apps with a launcher icon are offered.
- **Logged** in TV Home's private storage, with a copy in `Android/data/com.swadaya.tv/files/disabled-by-remote.txt` that `scripts/restore.sh` reads to re-enable those apps too. The copy is written again at start and every hour, in case a junk cleaner removed it, and apps that are back on drop off the log by themselves.
- **Free up cache** runs `pm trim-caches`, which empties every app's cache (Android 10 doesn't let the shell clear one app's). No "clear data": that would sign you out of apps.

**Settings tab:**
- It's drawn from a list the TV sends (`GET /api/settings`), and every change is checked against it on the TV, so the phone can only set what the TV's Settings page offers.
- **Left out on purpose:** the phone remote's own switch and "Forget all paired phones". Changing either from the phone would cut the phone off; they stay on the TV.
- **Your photo** (Wallpaper): the phone redraws the photo as an upright JPEG no bigger than 1920 px, uploads it to the TV's `Wallpapers` folder and sets it. A 12 MP photo becomes about 0.3–0.6 MB.

**Files tab:**
- **Uploads** stream straight to disk, so the size limit is the TV's free space. A 50 MB file takes about 4 s on Wi-Fi.
- **Duplicate names** get " (1)".
- **USB drives:** uploads may be refused, because Android 10 limits apps writing to removable drives. Browsing and downloading still work.
- **Open on TV** uses your "Always" choice if you've set one. Otherwise it picks MX Player for video and audio and X-plore for photos, so Android's "Open with" chooser never appears.
- **Access is limited** to internal storage and USB drives. Paths outside them (`/data`, `../`) are refused.

**Set up by `scripts/build-and-install.sh`:**
- Overlay permission (`appops … SYSTEM_ALERT_WINDOW allow`). It shows the PIN, and Android 10 needs it before the remote can open apps while another app is on screen.
- Storage permissions for the Files tab. On Android 8–10 that's `READ`/`WRITE_EXTERNAL_STORAGE` (plus `requestLegacyExternalStorage`); on Android 11+ it also needs **All files access**, which **Settings → About → All files access** opens (or `appops … MANAGE_EXTERNAL_STORAGE allow` from the script), since scoped storage otherwise blocks the Files tab, the `Wallpapers` folder and reading screenshots.
- The accessibility service, appended next to Button Mapper's. If the Back button says it needs the accessibility service, re-run the script or enable "TV Home phone remote" in Settings → Device Preferences → Accessibility.
- **Accessibility keeper** (Settings → Other → *Keep accessibility on*, an explicit opt-in): some firmware clears accessibility while the launcher is still running, which silently kills the service above. While the keeper is on, the launcher watches the enabled-services list and the accessibility flag — on every change, and again every 30 seconds — and if the TV cleared them it adds its own service back, merged into the list so another service is never replaced, and turns the flag back on. Restoring writes secure settings, so it needs the `WRITE_SECURE_SETTINGS` grant from setup; while the keeper is off it does nothing at all, and it has to be switched off before the service is disabled by hand. Its status row in the same Settings category reads Connected / Off / Waiting to restore.

**Security:**
- It's plain HTTP on your LAN, so treat it as trusted-network only: don't forward port 8486 through your router and turn USB debugging off when you're done. The PIN card shows which phone (its IP) asked for it.
- Pairing needs a 6-digit PIN shown on the TV; five wrong tries (across PINs) locks pairing with a wait that doubles each time, up to 15 minutes.
- Only paired phones can control it. Tokens are stored on the TV only as a SHA-256 hash, sent as an `X-Token` header, and kept in an `HttpOnly`, `SameSite=Strict` cookie for downloads and images, so a token never appears in a URL. Each phone can be forgotten on its own in the remote's Settings tab.
- Requests addressed by hostname instead of IP are refused (DNS rebinding), and cross-site requests are refused too. Responses carry a strict `Content-Security-Policy` (scripts run only from a per-load nonce), `X-Content-Type-Options: nosniff` and a no-referrer policy.
- If the TV's IP changes, the bookmark breaks. Reserve the TV's IP address in your router.

**Undo:** `scripts/restore.sh` removes the accessibility service and keeps Button Mapper's (and turns `accessibility_enabled` back off if nothing else uses it).

## Change the dock

The dock holds **one row of apps** (5 by default; **Settings → Home screen → Apps per row** sets 5, 6 or 7), in any order. Lowering the number hides the dock apps that no longer fit; they're kept and come back when you raise it again.

**On the TV**, hold **OK** (or press **Menu**) on an app:
- **On a dock app:**
  - **Move:** the app wiggles. Use ◀ ▶ to slide it, then **OK** (or Back) to place it.
  - **Remove from dock.**
  - **Open.**
- **On an app in the app list:**
  - **Add to dock**, or **Replace a dock app…** when the dock is full. That jumps to the dock, which asks "Replace which app with …?"; pick one with OK, or press Back to cancel.
  - **Open.**

**From the phone remote**, on the Apps tab tap **Edit** next to DOCK:
- ◀ ▶ reorders an app and ✕ removes it.
- **+** on any app below adds it.
- **Done** saves it to the TV, which updates at once.

**Missing apps:** if a dock app isn't installed, or is disabled, it's skipped and the dock shows the others. It comes back by itself once the app is installed or enabled again. The next time you edit the dock it's dropped, so it doesn't hold a hidden slot.

**Where it's stored:** in TV Home's private storage, so updates and junk cleaners can't touch it. Xiaomi's TV Manager deletes files in apps' shared folders when the TV wakes, which used to reset the dock to the built-in default (`res/values/dock.xml`). A copy is kept in `/sdcard/Android/data/com.swadaya.tv/files/dock.txt`, one package per line, left to right, and written again if a cleaner removes it. Push your own `dock.txt` there over ADB to replace the dock; TV Home takes it in the next time the home screen opens.

## Change the wallpaper

**Settings → Home screen → Wallpaper** offers **Bing wallpaper of the day**, seven built-in photos (lakes, landscapes, forest, night sky and a galaxy), **Your picture** (if you pushed one) and **None**, plus live video wallpapers (below). Bing and the built-in photos are free; **Your picture** — uploading one with **Wallpaper from phone**, or choosing one here or from the phone remote — is a Pro feature (see [Activation (Pro)](#activation-pro)).

**Live (video) wallpapers** sit in the same list. A catalogue of ambient videos — real scenes and cartoon landscapes, all freely licensed from Wikimedia Commons, with each credit kept in the catalogue — is hosted with this site; the TV downloads the one you pick once (H.264, 720p, about 1–3 MB) and plays it locally behind the home screen, muted and looped, and only while the home screen is showing. **Follow the weather** instead picks the video for you, from the BMKG condition the Weather card already loads and the hour — bright morning, rainy night — re-checked every minute, quietly prefetching the next phase. Your own MP4/WebM files in the Wallpapers folder appear as **Your videos** and are Pro, like your own pictures. If a video can't play (offline, damaged, unsupported), the last good photo wallpaper comes back instead of a black screen.

- **Bing wallpaper of the day** changes by itself every day. It pulls Bing's daily photo from `bing.com`'s public feed (`HPImageArchive.aspx`), keeping the last 7 days cached (~0.3 MB each) and showing today's; the picker sub-line names the place. Only scenic pictures are kept — any whose caption names people, or where a face is detected (Android's built-in `FaceDetector`), is skipped, so there are no people or faces. Bing's day follows its market, which is the TV's language: for en-US the new photo appears at 07:00 UTC (14:00 in Indonesia), and the launcher checks again only when that next photo is due. Offline it keeps showing the last one.

**The seven built-in photos** aren't in the APK. The TV downloads each one once (1920 px, 0.5–1 MB) from Wikimedia Commons and keeps it in the launcher's storage:
- the default (Stargazer, the first in the list) on first start;
- the rest when you first open the Wallpaper list, where their thumbnails appear as they land.

Moving the focus through the list previews each one behind Settings; **OK** sets it, and Back without OK keeps the one you had. **Wallpaper dim** sets how dark it is behind the cards.

| Wallpaper | Photo | Credit · licence |
|---|---|---|
| Stargazer (default) | [Looking at the stars during the Perseids](https://commons.wikimedia.org/wiki/File:018_Human_looking_at_the_stars_during_Perseids_with_the_Milky_Way_in_the_background_Photo_by_Giles_Laurent.jpg) | Giles Laurent · CC BY-SA 4.0 |
| Lake Seliger | [Lake Seliger, view of Voroniy Island](https://commons.wikimedia.org/wiki/File:Lake_Seliger._Ostashkov._View_of_Voroniy_Island.jpg) | Aleksandr Baydukov · CC BY-SA 4.0 |
| Misty sunrise | [Dülmen, Umland, 2014](https://commons.wikimedia.org/wiki/File:D%C3%BClmen,_Umland_--_2014_--_7056.jpg) | Dietmar Rabich · CC BY-SA 4.0 |
| Galaxy M81 | [Messier 81 (Hubble)](https://commons.wikimedia.org/wiki/File:Messier_81_HST.jpg) | NASA, ESA and the Hubble Heritage Team · public domain |
| Dome Creek | [Lake in Dome Creek](https://commons.wikimedia.org/wiki/File:Lake_in_Dome_Creek.jpg) | Jakub Fryš · CC BY-SA 4.0 |
| Forest light | [Roruper Holz nature reserve, 2021](https://commons.wikimedia.org/wiki/File:D%C3%BClmen,_Rorup,_NSG_Roruper_Holz_--_2021_--_8187-91.jpg) | Dietmar Rabich · CC BY-SA 4.0 |
| Night clouds | [Noctilucent clouds over Kuresoo bog](https://commons.wikimedia.org/wiki/File:Helkivad_%C3%B6%C3%B6pilved_Kuresoo_kohal.jpg) | Martin Koitmäe · CC BY-SA 4.0 |

**Your own pictures** go in the **Wallpapers** folder on the TV's internal storage (`/sdcard/Wallpapers`). Any JPG, PNG or WebP there shows up at the end of the Wallpaper list under its file name, with a thumbnail; preview and set it like the built-in ones. Ideally 1920×1080 or larger; big photos are scaled down when loaded.
- **Phone remote:** Settings tab → Wallpaper → **Your photo** uploads a photo and sets it in one go. Or Files tab → **Wallpapers** (the shortcut under the storage list) → Upload, then pick it on the TV.
- **QR code on the TV:** Settings → Home screen → **Wallpaper from phone** shows a QR code and a 6-digit code, no pairing needed. Scan the code (or type the address) on a phone on the same network, enter the code, pick a picture: it lands in the `Wallpapers` folder and becomes the wallpaper at once. Five wrong codes put a new one on the TV, and pressing OK makes a fresh code. Needs **All files access** (Settings → About).
- **ADB:** `adb push mypicture.jpg /sdcard/Wallpapers/`

Deleting a picture that's in use switches back to the default. The folder survives a launcher uninstall; the downloaded built-in photos don't. (An older picture pushed to `Android/data/com.swadaya.tv/files/wallpaper.jpg` still appears as **Your picture**.)

## Hidden system apps

Some system apps only have a phone-style launcher entry. On this TV those are setup leftovers (a Netflix helper and a "Disclaimer Customization" screen), so the grid hides them. Clock is the exception. To show another one, add its package to `launcher/app/src/main/res/values/apps.xml` and rebuild.
