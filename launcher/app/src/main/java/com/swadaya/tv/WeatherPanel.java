package com.swadaya.tv;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The Weather card, under the prayer card: today's BMKG forecast for the city set in
 * Settings → Weather, a feels-like reading from BMKG's nearest forecast slot, then air quality
 * for the same city: Copernicus's US AQI and PM2.5 (Open-Meteo, no key). Weather (Weather.java)
 * does the parsing; BMKG is credited on the card, as its terms ask.
 *
 * Everything is kept in files/weather/ and shown from there straight away (offline too), and
 * fetched again as its source changes: BMKG's forecast hourly, Copernicus's values each new
 * hour. It's checked on the clock's minute tick, so there's no polling; the fetches run on their
 * own thread so a slow server never holds up the app list.
 */
final class WeatherPanel {
    private static final String BMKG = "https://api.bmkg.go.id/publik/prakiraan-cuaca";
    private static final String AIR = "https://air-quality-api.open-meteo.com/v1/air-quality"
            + "?current=us_aqi,pm2_5,aerosol_optical_depth&timezone=Asia%2FJakarta";
    private static final long FORECAST_EVERY_MS = 3_600_000L, HOURLY_RETRY_MS = 10 * 60_000L,
            RETRY_MS = 5 * 60_000L, OLD_MS = 3 * 3_600_000L;
    /** Minutes past the hour Copernicus has its new reading out. */
    private static final int AIR_MINUTE = 1;
    private static final int MAX_BYTES = 2 << 20;
    private static final int TEXT = 0xFFFFFBF7, DIM = 0xA8FFEAD6, ICON = 0xD9FFEAD6;
    private static final int SKY_ACCENT = 0xFF68D6FF, SKY_BG = 0x2E38BDF8, GOLD = 0xFFFFD166;
    private static final String NONE = "–";
    private static final Locale LOCALE_ID = new Locale("id", "ID");
    private static final java.time.ZoneId JAKARTA_ZONE = java.time.ZoneId.of("Asia/Jakarta");
    /** One thread for all weather fetches (the card's and Settings'), apart from the app's worker. */
    private static final ExecutorService NET = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "weather");
        t.setDaemon(true);
        return t;
    });

    private final Context ctx;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final float dp;
    private final ImageView titleIcon, skyIcon;
    private final TextView title, outlook, temp, feelsLabel, feelsTemp, skyTime;
    private final ImageView[] partIcons = new ImageView[3]; // morning, afternoon, night
    private final TextView[] partLabels = new TextView[3];
    private static final String[] PART_NAMES = {"PAGI", "SIANG", "MALAM"};
    private final LinearLayout skyCol, pm25Col, aqiCol;
    private final Gauge pm25, aqi;
    private final WeatherEffects effects; // the home screen's rain, lightning and haze, or null
    private final LinearLayout contentRow, partsRow;
    private boolean compact = false;
    private boolean fetching;
    private long lastAttempt;
    private int kodeCuaca = -1; // WMO code of the reading on the card (the live wallpaper reads it)
    private final WeatherFileCache<Weather.Day> forecastCache = new WeatherFileCache<>();
    private final WeatherFileCache<Weather.Now> nowCache = new WeatherFileCache<>();
    private final WeatherFileCache<Weather.Air> airCache = new WeatherFileCache<>();

    WeatherPanel(Context ctx, LinearLayout root, WeatherEffects effects) {
        this.ctx = ctx;
        this.effects = effects;
        dp = ctx.getResources().getDisplayMetrics().density;
        // Title: CUACA · BANDUNG with rounded sky-blue icon badge, and today's outlook on the right.
        LinearLayout header = new LinearLayout(ctx);
        header.setGravity(Gravity.CENTER_VERTICAL);
        FrameLayout badge = new FrameLayout(ctx);
        GradientDrawable bbg = new GradientDrawable();
        bbg.setColor(SKY_BG);
        bbg.setCornerRadius(px(7));
        badge.setBackground(bbg);
        titleIcon = icon(R.drawable.ic_sun_ring, SKY_ACCENT);
        badge.addView(titleIcon, new FrameLayout.LayoutParams(px(12), px(12), Gravity.CENTER));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(px(22), px(22));
        tlp.setMarginEnd(px(7));
        header.addView(badge, tlp);
        title = small("CUACA", 0xEBFFF4E8, 10.5f, 0.08f);
        title.setTypeface(Fonts.outfit(ctx, 600));
        header.addView(title);
        outlook = small("", GOLD, 10.5f, 0.02f);
        outlook.setTypeface(Fonts.outfit(ctx, 600));
        outlook.setGravity(Gravity.END);
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        olp.setMarginStart(px(10));
        header.addView(outlook, olp);
        root.addView(header);

        contentRow = new LinearLayout(ctx);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = px(7);
        root.addView(contentRow, rlp);

        // Weather: the day's range, then morning / afternoon / night, then when BMKG's forecast came in.
        skyCol = column(contentRow, 1.38f, false, true);
        LinearLayout top = new LinearLayout(ctx);
        top.setGravity(Gravity.CENTER_VERTICAL);
        skyIcon = icon(R.drawable.ic_cloud, SKY_ACCENT);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(px(17), px(17));
        slp.setMarginEnd(px(6));
        top.addView(skyIcon, slp);
        // The range, then how hot it feels now (BMKG), with a small word before it: "TERASA 35°C".
        LinearLayout temps = new LinearLayout(ctx);
        temp = value();
        temp.setTextSize(15.5f);
        temps.addView(temp);
        feelsLabel = small("TERASA", DIM, 8.5f, 0.06f);
        temps.addView(feelsLabel, start(8));
        feelsTemp = value();
        feelsTemp.setTextSize(14f);
        temps.addView(feelsTemp, start(4));
        top.addView(temps);
        skyCol.addView(top);
        partsRow = new LinearLayout(ctx);
        partsRow.setGravity(Gravity.CENTER_VERTICAL);
        for (int i = 0; i < 3; i++) {
            partIcons[i] = icon(R.drawable.ic_cloud, ICON);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(px(12), px(12));
            ilp.setMarginEnd(px(3));
            if (i > 0) ilp.setMarginStart(px(6));
            partsRow.addView(partIcons[i], ilp);
            partLabels[i] = small(PART_NAMES[i], DIM, 7.5f, 0.03f);
            partsRow.addView(partLabels[i]);
        }
        skyCol.addView(partsRow, top(6));
        skyTime = small("BMKG", DIM, 8.5f, 0.05f);
        skyCol.addView(skyTime, top(5));

        pm25Col = column(contentRow, 1f, true, true);
        aqiCol = column(contentRow, 1f, true, false);
        pm25 = new Gauge(pm25Col);
        aqi = new Gauge(aqiCol);
        render();
    }

    /** Ringkas spasi vertikal kartu cuaca saat dock berisi aplikasi. */
    void setCompact(boolean c) {
        if (compact == c) return;
        compact = c;
        LinearLayout.LayoutParams rlp = (LinearLayout.LayoutParams) contentRow.getLayoutParams();
        rlp.topMargin = px(compact ? 4 : 7);
        contentRow.setLayoutParams(rlp);
        LinearLayout.LayoutParams plp = (LinearLayout.LayoutParams) partsRow.getLayoutParams();
        plp.topMargin = px(compact ? 4 : 6);
        partsRow.setLayoutParams(plp);
        LinearLayout.LayoutParams tlp = (LinearLayout.LayoutParams) skyTime.getLayoutParams();
        tlp.topMargin = px(compact ? 3 : 5);
        skyTime.setLayoutParams(tlp);
    }

    /** Called every minute (clock tick) and on resume: shows what's kept, fetches what's old. */
    void refresh() {
        // Mode Enteng: no fetch, no render, no effects — the card is not loaded at all.
        if (LauncherSettings.lightMode(ctx)) {
            if (effects != null) effects.setWeather(Weather.FX_NONE, false, false);
            return;
        }
        // Fetched for the card or the effects (the effects work with the card hidden); both off: nothing.
        if (!LauncherSettings.flag(ctx, LauncherSettings.SHOW_WEATHER)
                && !LauncherSettings.flag(ctx, LauncherSettings.WEATHER_FX)) {
            if (effects != null) effects.setWeather(Weather.FX_NONE, false, false);
            return;
        }
        render();
        if (fetching || System.currentTimeMillis() - lastAttempt < RETRY_MS) return;
        if (stale(ctx)) fetch();
    }

    /** City changed: show and fetch for the new one now. */
    void settingsChanged() {
        lastAttempt = 0;
        refresh();
    }

    /**
     * BMKG's WMO weather code of the reading the card shows now, or -1 when there is none or it
     * is too old to trust. Read by the live wallpaper's "Ikut cuaca" mode: no fetch of its own.
     */
    int kodeCuaca() {
        return kodeCuaca;
    }

    /** Network came back: retry soon after a failure. */
    void onNetworkAvailable() {
        if (!fetching && System.currentTimeMillis() - lastAttempt > 60_000) {
            lastAttempt = 0;
            refresh();
        }
    }

    private void fetch() {
        fetching = true;
        lastAttempt = System.currentTimeMillis();
        Context app = ctx.getApplicationContext();
        NET.execute(() -> {
            update(app);
            main.post(() -> {
                fetching = false;
                render();
            });
        });
    }

    // ---------------------------------------------------------------- display

    private void render() {
        List<Weather.Place> places = places(ctx);
        Weather.Place place = place(ctx, places);
        File ff = place == null ? null : file(ctx, forecastName(place.id));
        LocalDate today = LocalDate.now();
        Weather.Day day = ff == null ? null : forecastCache.get(ff, today.toString(),
                json -> Weather.parseForecast(json, place.id, today));
        setText(title, place != null ? "CUACA · " + place.name.toUpperCase(Locale.ROOT) : "CUACA");
        setText(outlook, day != null ? Weather.outlook(day) : "");
        if (day != null) {
            int kind = Weather.kind(day.summary);
            setIcon(skyIcon, kindIcon(kind));
            setText(temp, day.min + "–" + day.max + "°C");
            temp.setTextColor(TEXT);
            String[] p = {day.morning, day.afternoon, day.night};
            for (int i = 0; i < 3; i++) setIcon(partIcons[i], kindIcon(Weather.kind(p[i])));
            setText(skyTime, "BMKG · " + clock(ff.lastModified()));
        } else {
            setIcon(skyIcon, R.drawable.ic_cloud);
            setText(temp, NONE);
            temp.setTextColor(DIM);
            for (ImageView v : partIcons) setIcon(v, R.drawable.ic_cloud);
            setText(skyTime, "BMKG");
        }

        LocalDateTime now = LocalDateTime.now();
        Weather.Now cur = ff == null ? null : nowCache.get(ff, today + " " + now.truncatedTo(java.time.temporal.ChronoUnit.HOURS),
                json -> Weather.parseNow(json, LocalDateTime.now()));
        boolean nowOld = cur != null && now.isAfter(cur.time.plusHours(6));
        degrees(feelsTemp, feelsLabel, cur == null ? Double.NaN : cur.feels, nowOld);

        File af = place == null ? null : file(ctx, airName(place.id));
        Weather.Air air = af == null ? null : airCache.get(af, "", Weather::parseAir);
        boolean pmKnown = air != null && !Double.isNaN(air.pm25) && air.pm25 >= 0;
        boolean aqiKnown = air != null && air.aqi > 0;
        boolean anyAir = pmKnown || aqiKnown;

        // When Copernicus air quality is absent/empty, hide the two gauge boxes completely instead
        // of wasting 59% of the card on "PM2.5 –" / "AQI –", and enrich the BMKG part-of-day row.
        if (day != null) {
            String[] p = {day.morning, day.afternoon, day.night};
            for (int i = 0; i < 3; i++) {
                String w = !anyAir ? Weather.word(p[i]) : "";
                setText(partLabels[i], w.isEmpty() ? PART_NAMES[i] : PART_NAMES[i] + " · " + w);
            }
        } else {
            for (int i = 0; i < 3; i++) setText(partLabels[i], PART_NAMES[i]);
        }

        pm25Col.setVisibility(pmKnown ? android.view.View.VISIBLE : android.view.View.GONE);
        aqiCol.setVisibility(aqiKnown ? android.view.View.VISIBLE : android.view.View.GONE);
        setMarginEnd(skyCol, anyAir ? px(6) : 0);
        setMarginEnd(pm25Col, aqiKnown ? px(6) : 0);

        if (air != null && anyAir) {
            boolean old = System.currentTimeMillis() - af.lastModified() > OLD_MS;
            LocalDateTime airLocal = airLocalTime(air);
            String src = "COPERNICUS" + (airLocal != null ? " · " + clock(airLocal) : "");
            if (pmKnown) {
                int pb = Weather.pm25Band(air.pm25);
                String haze = Double.isNaN(air.haze) ? "" : String.format(Locale.ROOT, "Kabut %.2f", air.haze);
                pm25.set("PM2.5 " + Math.round(air.pm25), Weather.US_SHORT[pb],
                        Weather.US_COLORS[pb], haze, DIM, src, old);
            }
            if (aqiKnown) {
                int ab = Weather.band(air.aqi, Weather.US_TOP);
                aqi.set("AQI " + air.aqi, Weather.US_SHORT[ab], Weather.US_COLORS[ab],
                        pmKnown ? "PM2.5 " + Math.round(air.pm25) : "", DIM, src, old);
            }
        }

        kodeCuaca = cur == null || nowOld ? -1 : cur.code;
        if (effects != null) {
            // The weather now (an old reading counts as none): rain, lightning, and haze when the air is unhealthy.
            boolean on = LauncherSettings.flag(ctx, LauncherSettings.WEATHER_FX)
                    && !LauncherSettings.lightMode(ctx);
            int code = kodeCuaca;
            effects.setWeather(on ? Weather.rainEffect(code) : Weather.FX_NONE, on && Weather.thunder(code),
                    on && air != null && air.aqi > 100);
        }
    }

    /** "35°C" and its word, greyed when old; hidden when there's no value. */
    private static void degrees(TextView number, TextView word, double value, boolean old) {
        int show = Double.isNaN(value) ? android.view.View.GONE : android.view.View.VISIBLE;
        number.setVisibility(show);
        word.setVisibility(show);
        if (Double.isNaN(value)) return;
        setText(number, Math.round(value) + "°C");
        number.setTextColor(old ? DIM : GOLD);
    }

    /** "15:40" atau "3:40", searah format jam di beranda tanpa akhiran AM/PM bahasa Inggris. */
    private String clock(LocalDateTime t) {
        return t.format(java.time.format.DateTimeFormatter.ofPattern(
                LauncherSettings.use24h(ctx) ? "HH:mm" : "h:mm", LOCALE_ID));
    }

    private String clock(long epochMs) {
        return clock(LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(epochMs), java.time.ZoneId.systemDefault()));
    }

    static int kindIcon(int kind) {
        switch (kind) {
            case Weather.SUN: return R.drawable.ic_sun_ring; // the title's ring sun: not the prayer icons' solid ones
            case Weather.RAIN: return R.drawable.ic_rain;
            case Weather.STORM: return R.drawable.ic_storm;
            default: return R.drawable.ic_cloud; // cloudy, hazy
        }
    }

    // ---------------------------------------------------------------- data (also for Settings)

    private static List<Weather.Place> placesKept;
    private static List<Districts.District> districtsKept;

    /**
     * Every Indonesian kecamatan in assets/districts.txt, parsed once. Loading also teaches
     * Globe each district's point, so a prayer zone stored as a district adm4 resolves to
     * coordinates there. Empty when the file is missing or unreadable.
     */
    static synchronized List<Districts.District> districts(Context ctx) {
        if (districtsKept == null) {
            districtsKept = Districts.parse(readAsset(ctx, "districts.txt"));
            for (Districts.District d : districtsKept) Globe.registerZone(d.id, d.lat, d.lon);
        }
        return districtsKept;
    }

    /** The district with this adm4 (or the district containing this kelurahan id), or null. */
    static Districts.District district(Context ctx, String adm4) {
        return Districts.byId(districts(ctx), adm4);
    }

    /** The 58 legacy cities, as the district places that contain them (the pickers' shortlist). */
    static List<Weather.Place> cityPlaces(Context ctx) {
        List<Weather.Place> all = places(ctx);
        List<Weather.Place> out = new ArrayList<>();
        for (Weather.Place legacy : Weather.parsePlaces(readAsset(ctx, "places.json"))) {
            Weather.Place p = Weather.place(all, legacy.id);
            if (p != null && !out.contains(p)) out.add(p);
        }
        return out;
    }

    /** How a stored zone key reads: a district adm4 becomes its label; a city name stays. */
    static String zoneLabel(Context ctx, String zone) {
        if (Districts.isAdm4(zone)) {
            Districts.District d = district(ctx, zone);
            if (d != null) return d.label();
        }
        return zone;
    }

    /** Short zone name for compact card headers: a district adm4 becomes its kecamatan name. */
    static String zoneShortLabel(Context ctx, String zone) {
        if (Districts.isAdm4(zone)) {
            return Districts.shortName(district(ctx, zone), zone);
        }
        return zone;
    }

    /**
     * The places the weather card can show: every kecamatan (its representative adm4 is the
     * BMKG id), sorted by name. Falls back to the 58 cities in assets/places.json when the
     * districts file fails to load.
     */
    static synchronized List<Weather.Place> places(Context ctx) {
        if (placesKept == null) {
            List<Districts.District> ds = districts(ctx);
            if (ds.isEmpty()) {
                placesKept = Weather.parsePlaces(readAsset(ctx, "places.json"));
            } else {
                List<Weather.Place> out = new ArrayList<>(ds.size());
                for (Districts.District d : ds) {
                    out.add(new Weather.Place(d.id, d.name, d.province, d.lat, d.lon,
                            d.regency, d.postals));
                }
                out.sort((a, b) -> {
                    int c = a.name.compareToIgnoreCase(b.name);
                    if (c != 0) return c;
                    c = a.regency.compareToIgnoreCase(b.regency);
                    return c != 0 ? c : a.id.compareTo(b.id);
                });
                placesKept = out;
            }
        }
        return placesKept;
    }

    private static String readAsset(Context ctx, String name) {
        try (BufferedReader r = new BufferedReader(
                new InputStreamReader(ctx.getAssets().open(name), StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            for (String line; (line = r.readLine()) != null; ) sb.append(line).append('\n');
            return sb.toString();
        } catch (IOException e) {
            return "";
        }
    }

    /** The city set in Settings, or for Auto the nearest one. */
    static Weather.Place place(Context ctx, List<Weather.Place> places) {
        String id = LauncherSettings.weatherPlace(ctx);
        if (!id.isEmpty()) {
            Weather.Place p = Weather.place(places, id);
            if (p != null) return p;
        }
        Weather.Place a = autoPlace(ctx, places);
        if (a != null) return a;
        return places.isEmpty() ? null : places.get(0);
    }

    /** Auto: the place nearest the TV (where the prayer zone's Auto found it), else the prayer zone's. */
    static Weather.Place autoPlace(Context ctx, List<Weather.Place> places) {
        double[] here = LauncherSettings.where(ctx);
        if (here != null) {
            Weather.Place near = nearestPlace(places, here[0], here[1]);
            if (near != null) return near;
        }
        String zone = LauncherSettings.zone(ctx);
        // A zone picked as a district is itself a place.
        if (Districts.isAdm4(zone)) {
            Weather.Place p = Weather.place(places, zone);
            if (p != null) return p;
        }
        for (Weather.Place p : places) if (p.name.equalsIgnoreCase(zone)) return p;
        // A legacy city zone names no kecamatan: use the city's point, take its nearest place.
        double[] at = Globe.zonePlace(zone);
        return nearestPlace(places, at[0], at[1]);
    }

    /** The city nearest a spot, or null when every city is far away. */
    static Weather.Place nearestPlace(List<Weather.Place> places, double lat, double lon) {
        Weather.Place best = null;
        double bestD = Double.MAX_VALUE, k = Math.cos(Math.toRadians(lat));
        for (Weather.Place p : places) {
            if (Double.isNaN(p.lat) || Double.isNaN(p.lon)) continue;
            double dLat = lat - p.lat, dLon = (lon - p.lon) * k;
            double d = dLat * dLat + dLon * dLon;
            if (d < bestD) {
                bestD = d;
                best = p;
            }
        }
        return best;
    }

    // ------------------------------------------------------------ for the detail screen

    /** Today's forecast for the current place, from the kept file (null when none). */
    static Weather.Day dayFor(Context ctx) {
        Weather.Place p = place(ctx, places(ctx));
        if (p == null) return null;
        return Weather.parseForecast(read(file(ctx, forecastName(p.id))), p.id, LocalDate.now());
    }

    /** The nearest-slot reading for the current place, from the kept file (null when none). */
    static Weather.Now nowFor(Context ctx) {
        Weather.Place p = place(ctx, places(ctx));
        if (p == null) return null;
        return Weather.parseNow(read(file(ctx, forecastName(p.id))), LocalDateTime.now());
    }

    /** The air reading for the current place, from the kept file (null when none). */
    static Weather.Air airFor(Context ctx) {
        Weather.Place p = place(ctx, places(ctx));
        if (p == null) return null;
        return Weather.parseAir(read(file(ctx, airName(p.id))));
    }

    /** The raw BMKG forecast JSON kept for the current place ("" when none). */
    static String forecastJson(Context ctx) {
        Weather.Place p = place(ctx, places(ctx));
        if (p == null) return "";
        String s = read(file(ctx, forecastName(p.id)));
        return s == null ? "" : s;
    }

    /** When the current place's forecast file was written (ms), or 0. */
    static long forecastAge(Context ctx) {
        Weather.Place p = place(ctx, places(ctx));
        return p == null ? 0 : file(ctx, forecastName(p.id)).lastModified();
    }

    private boolean stale(Context ctx) {
        long now = System.currentTimeMillis();
        Weather.Place p = place(ctx, places(ctx));
        if (p == null) return false;
        File f = file(ctx, forecastName(p.id));
        LocalDate today = LocalDate.now();
        if (now - f.lastModified() > FORECAST_EVERY_MS
                || forecastCache.get(f, today.toString(),
                json -> Weather.parseForecast(json, p.id, today)) == null) return true;
        return !Double.isNaN(p.lat) && !Double.isNaN(p.lon) && airDue(ctx, p, now, airCache);
    }

    /** AIR requests Asia/Jakarta (WIB); convert to the TV's local zone so WITA/WIT clocks & hourlyDue match. */
    private static LocalDateTime airLocalTime(Weather.Air a) {
        if (a == null || a.time == null) return null;
        return a.time.atZone(JAKARTA_ZONE)
                .withZoneSameInstant(java.time.ZoneId.systemDefault())
                .toLocalDateTime();
    }

    /** Copernicus's values for the city: a new hour has begun (or there's none yet). */
    private static boolean airDue(Context ctx, Weather.Place p, long now, WeatherFileCache<Weather.Air> cache) {
        File f = file(ctx, airName(p.id));
        Weather.Air a = cache != null ? cache.get(f, "", Weather::parseAir) : Weather.parseAir(read(f));
        LocalDateTime have = a == null || Double.isNaN(a.haze) ? null : airLocalTime(a);
        return Weather.hourlyDue(have, LocalDateTime.now(), AIR_MINUTE, now - f.lastModified(), HOURLY_RETRY_MS);
    }

    /** Fetches whatever is old, in order (the city decides the rest). Blocking. */
    private static void update(Context ctx) {
        long now = System.currentTimeMillis();
        Weather.Place p = place(ctx, places(ctx));
        if (p == null) return;
        File f = file(ctx, forecastName(p.id));
        if (now - f.lastModified() > FORECAST_EVERY_MS
                || Weather.parseForecast(read(f), p.id, LocalDate.now()) == null) {
            fetchTo(ctx, BMKG + "?adm4=" + p.id, f.getName());
            if (f.isFile()) deleteOthers(ctx, "forecast-", f.getName());
        }
        if (!Double.isNaN(p.lat) && !Double.isNaN(p.lon) && airDue(ctx, p, now, null)) {
            File a = file(ctx, airName(p.id));
            fetchTo(ctx, AIR + String.format(Locale.ROOT, "&latitude=%.4f&longitude=%.4f", p.lat, p.lon),
                    a.getName());
            if (a.isFile()) deleteOthers(ctx, "air-", a.getName());
        }
    }

    private static String forecastName(String placeId) {
        return "forecast-" + placeId + ".json";
    }

    private static String airName(String placeId) {
        return "air-" + placeId + ".json";
    }

    private static File file(Context ctx, String name) {
        return new File(new File(ctx.getFilesDir(), "weather"), name);
    }

    private static String read(File f) {
        try {
            return f.isFile() ? new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8) : "";
        } catch (IOException e) {
            return "";
        }
    }

    private static void deleteOthers(Context ctx, String prefix, String keep) {
        File[] old = new File(ctx.getFilesDir(), "weather").listFiles((d, n) -> n.startsWith(prefix) && !n.equals(keep));
        if (old != null) for (File f : old) //noinspection ResultOfMethodCallIgnored
            f.delete();
    }

    /** Downloads to files/weather/{@code name}; a failure keeps the old file. */
    private static void fetchTo(Context ctx, String url, String name) {
        File dir = new File(ctx.getFilesDir(), "weather");
        if (!dir.isDirectory() && !dir.mkdirs()) return;
        File tmp = new File(dir, name + ".tmp");
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(15_000);
            c.setReadTimeout(15_000);
            c.setRequestProperty("User-Agent", Wallpapers.UA);
            c.setRequestProperty("Accept", "application/json");
            if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
            int total = 0;
            try (InputStream in = c.getInputStream(); FileOutputStream out = new FileOutputStream(tmp)) {
                byte[] b = new byte[16 * 1024];
                for (int n; (n = in.read(b)) > 0; ) {
                    if (total == 0 && b[0] != '[' && b[0] != '{') throw new IOException("not JSON");
                    total += n;
                    if (total > MAX_BYTES) throw new IOException("too big");
                    out.write(b, 0, n);
                }
            }
            if (total == 0) throw new IOException("empty reply");
            if (!tmp.renameTo(new File(dir, name))) throw new IOException("couldn't replace cache");
        } catch (Exception e) {
            android.util.Log.w("TvHome", "weather: " + name + " failed: " + e);
        } finally {
            if (c != null) c.disconnect();
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
    }

    // ---------------------------------------------------------------- views

    private static void setText(TextView view, String text) {
        if (!text.contentEquals(view.getText())) view.setText(text);
    }

    private static void setIcon(ImageView view, int resource) {
        if (Integer.valueOf(resource).equals(view.getTag())) return;
        view.setImageResource(resource);
        view.setTag(resource);
    }

    private int px(float dps) {
        return Math.round(dps * dp);
    }

    private LinearLayout.LayoutParams top(int margin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = px(margin);
        return lp;
    }

    private LinearLayout.LayoutParams start(int margin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMarginStart(px(margin));
        return lp;
    }

    private static void setMarginEnd(LinearLayout col, int endPx) {
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) col.getLayoutParams();
        if (lp.getMarginEnd() != endPx) {
            lp.setMarginEnd(endPx);
            col.setLayoutParams(lp);
        }
    }

    private LinearLayout column(LinearLayout row, float weight, boolean boxed, boolean gapAfter) {
        LinearLayout col = new LinearLayout(ctx);
        col.setOrientation(LinearLayout.VERTICAL);
        if (boxed) {
            GradientDrawable g = new GradientDrawable();
            g.setColor(0x17FFF3E4);
            g.setCornerRadius(px(11));
            g.setStroke(Math.max(1, Math.round(0.8f * dp)), 0x1FFFE4C8);
            col.setBackground(g);
            col.setPadding(px(8), px(5), px(7), px(5));
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight);
        if (gapAfter) lp.setMarginEnd(px(6));
        row.addView(col, lp);
        return col;
    }

    private ImageView icon(int res, int tint) {
        ImageView v = new ImageView(ctx);
        v.setImageResource(res);
        v.setImageTintList(ColorStateList.valueOf(tint));
        return v;
    }

    private TextView value() {
        TextView t = new TextView(ctx);
        t.setTextSize(14f);
        t.setTypeface(Fonts.outfit(ctx, 600));
        t.setFontFeatureSettings("tnum");
        t.setTextColor(TEXT);
        t.setSingleLine(true);
        t.setIncludeFontPadding(false);
        return t;
    }

    private TextView small(String text, int color, float size, float spacing) {
        TextView t = new TextView(ctx);
        t.setText(text);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setLetterSpacing(spacing);
        t.setTypeface(Fonts.outfit(ctx, 500));
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setIncludeFontPadding(false);
        return t;
    }

    /**
     * An air reading on three lines: the value ("AQI 74"), its band alone under it in the
     * band's colour, then the detail and the source joined on one line (Weather.subLine).
     * The band used to sit beside the value, where a long one ("TIDAK SEHAT") was cut off;
     * on its own line it fits whole. Still three lines, so the gauge's height is unchanged.
     */
    private final class Gauge {
        final TextView value, band, sub;

        Gauge(LinearLayout col) {
            value = value();
            col.addView(value, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            band = small("", DIM, 8.5f, 0.06f);
            band.setTypeface(Fonts.outfit(ctx, 600));
            col.addView(band, top(2));
            // A point smaller than the other captions: the joined line is the card's longest.
            sub = small("", DIM, 7.5f, 0f);
            col.addView(sub, top(2));
        }

        void set(String v, String bandName, int bandColor, String d, int detailColor, String l, boolean old) {
            setText(value, v);
            value.setTextColor(old ? DIM : TEXT);
            setText(band, bandName.toUpperCase(Locale.ROOT));
            band.setTextColor(old ? DIM : bandColor);
            setText(sub, Weather.subLine(d, l));
            sub.setTextColor(old ? DIM : detailColor);
        }

        void none(String v, String l) {
            setText(value, v);
            value.setTextColor(DIM);
            setText(band, "");
            setText(sub, Weather.subLine("", l));
        }
    }
}
