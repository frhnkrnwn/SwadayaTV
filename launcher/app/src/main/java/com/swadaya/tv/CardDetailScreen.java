package com.swadaya.tv;

import android.app.Activity;
import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The full-screen detail behind a short OK on a home card (weather, soccer, prayer): all the
 * data the card only summarises, with the settings that belong to it right there — the weather
 * place, the soccer league and favourite team, the prayer zone — written through the same
 * LauncherSettings keys the Settings screen uses, so card, detail and Settings never disagree.
 * Left/right changes the focused row's value; on the standings table up/down scrolls it.
 * MainActivity owns the page's fade and routes the keys here, exactly like SettingsScreen.
 */
final class CardDetailScreen {
    interface Host {
        /** The card's own refresh (short OK as it used to be), for the "Perbarui" row. */
        void refreshCard(int card);
    }

    // Card ids mirror MainActivity's CARD_* constants.
    static final int PRAYER = 0, WEATHER = 1, SOCCER = 2;

    private static final int TEXT = 0xFFFFFBF7, DIM = 0xA8FFEAD6, FAINT = 0x73FFEAD6,
            ACCENT = 0xFFFF9F1C, RED = 0xFFFF6B5E, GREEN = 0xFF5CE6AA, ROW_BG = 0x1AFFF3E4,
            ROW_BG_ON = 0x2EFF8C1A;
    private static final int KIND_SWITCH = 0, KIND_TABLE = 1, KIND_ACTION = 2;
    private static final int TABLE_WIN = 13;

    private final Context ctx;
    private final FrameLayout root;
    private final Host host;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final float dp;

    private int card = -1;
    private boolean open;
    private LinearLayout page;
    private final List<View> focusViews = new ArrayList<>();
    private final List<Integer> focusKinds = new ArrayList<>();
    private int focusIdx;
    private int tableOffset;
    private boolean autoScrollFav;
    private List<View> tableRows = new ArrayList<>();
    private int tableFavIdx = -1;
    private TextView tablePos;

    // Weather state + parsed forecast memoization (avoids re-reading/parsing JSON on UI thread)
    private List<Weather.Place> wOptions = new ArrayList<>(); // index 0 = Auto (null)
    private int wIdx;
    private boolean wWaiting;
    private String wParsedKey = "";
    private Weather.Day wCachedDay;
    private Weather.Now wCachedNow;
    private Weather.Air wCachedAir;
    private String wAirKey = "";
    private final List<Slot> wCachedSlots = new ArrayList<>();
    private final List<DayF> wCachedDays = new ArrayList<>();

    // Soccer state
    private SoccerData.League league;
    private SoccerParse.Data sData;
    private String sError = "";
    private List<SoccerTeams.Team> sTeams = new ArrayList<>();
    private int leagueIdx, teamIdx;

    // Prayer state + parsed month memoization
    private final List<String[]> zOptions = new ArrayList<>(); // {value, label}; index 0 = Auto
    private int zIdx;
    private String pParsedKey = "";
    private LocalTime[] pCachedTimes;
    private String pCachedHijri;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!open) return;
            if (card == SOCCER) fetchSoccer(false);
            else build();
            main.postDelayed(this, 30_000);
        }
    };

    CardDetailScreen(Context ctx, FrameLayout root, Host host) {
        this.ctx = ctx;
        this.root = root;
        this.host = host;
        dp = ctx.getResources().getDisplayMetrics().density;
        root.setBackgroundColor(0xFA17121F);
    }

    private int px(float v) {
        return Math.round(v * dp);
    }

    // ------------------------------------------------------------------ lifecycle

    void open(int card) {
        this.card = card;
        open = true;
        focusIdx = 0;
        tableOffset = 0;
        autoScrollFav = true;
        if (card == WEATHER) initWeather();
        else if (card == SOCCER) initSoccer();
        else if (card == PRAYER) initPrayer();
        build();
        if (card == SOCCER) fetchSoccer(false);
        main.removeCallbacks(tick);
        main.postDelayed(tick, 30_000);
    }

    void hidden() {
        open = false;
        main.removeCallbacksAndMessages(null);
    }

    /** A setting changed elsewhere (Settings, the phone remote): re-read and repaint. */
    void settingsChanged(String key) {
        if (!open) return;
        switch (key) {
            case LauncherSettings.WEATHER_PLACE:
                if (card == WEATHER) initWeather();
                break;
            case LauncherSettings.ZONE:
                if (card == PRAYER) initPrayer();
                if (card == WEATHER) build();
                break;
            case LauncherSettings.SOCCER_LEAGUE:
            case LauncherSettings.SOCCER_TEAM:
                if (card == SOCCER) {
                    autoScrollFav = true;
                    initSoccer();
                }
                break;
            default:
                return;
        }
        build();
    }

    View focused() {
        return focusIdx >= 0 && focusIdx < focusViews.size() ? focusViews.get(focusIdx) : null;
    }

    // ------------------------------------------------------------------ keys

    void up() {
        if (isTableFocused() && tableOffset > 0) {
            tableOffset--;
            applyTableWindow();
        } else if (focusIdx > 0) {
            focusIdx--;
            applyFocus();
        }
    }

    void down() {
        if (isTableFocused() && tableOffset < maxTableOffset()) {
            tableOffset++;
            applyTableWindow();
        } else if (focusIdx < focusViews.size() - 1) {
            focusIdx++;
            applyFocus();
        }
    }

    void left() {
        side(-1);
    }

    void right() {
        side(1);
    }

    private void side(int dir) {
        if (focusIdx < 0 || focusIdx >= focusViews.size()) return;
        int kind = focusKinds.get(focusIdx);
        if (kind == KIND_SWITCH) cycle(dir);
        else if (kind == KIND_TABLE) {
            tableOffset = dir < 0 ? 0
                    : tableFavIdx >= 0 ? clamp(tableFavIdx - TABLE_WIN / 2, maxTableOffset()) : tableOffset;
            applyTableWindow();
        }
    }

    void select() {
        if (focusIdx < 0 || focusIdx >= focusViews.size()) return;
        if (focusKinds.get(focusIdx) == KIND_ACTION) {
            host.refreshCard(card);
            if (card == SOCCER) fetchSoccer(true);
            main.postDelayed(this::build, 1200);
        }
    }

    boolean back() {
        return true; // MainActivity closes the page and returns focus to the card
    }

    private boolean isTableFocused() {
        return focusIdx >= 0 && focusIdx < focusKinds.size() && focusKinds.get(focusIdx) == KIND_TABLE;
    }

    private int maxTableOffset() {
        return Math.max(0, tableRows.size() - TABLE_WIN);
    }

    private static int clamp(int v, int max) {
        return Math.max(0, Math.min(max, v));
    }

    // ------------------------------------------------------------------ scaffold

    private TextView text(String s, float sp, int color, int weight) {
        TextView t = new TextView(ctx);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(Fonts.outfit(ctx, weight));
        t.setIncludeFontPadding(false);
        return t;
    }

    private void header(String title, String sub, String badge, int badgeColor) {
        LinearLayout row = new LinearLayout(ctx);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout left = new LinearLayout(ctx);
        left.setOrientation(LinearLayout.VERTICAL);
        left.addView(text(title, 24, TEXT, 700));
        if (!sub.isEmpty()) {
            TextView s = text(sub, 13, DIM, 400);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = px(4);
            left.addView(s, lp);
        }
        row.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (!badge.isEmpty()) {
            TextView b = text(badge, 13, badgeColor, 700);
            row.addView(b);
        }
        TextView hint = text("Tombol Kembali: tutup · Tahan OK di kartu: Pengaturan", 11, FAINT, 500);
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hp.setMarginStart(px(18));
        row.addView(hint, hp);
        page.addView(row);
    }

    private LinearLayout focusRow(int kind, String label, String value) {
        LinearLayout row = new LinearLayout(ctx);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(px(14), px(9), px(14), px(9));
        if (!label.isEmpty()) {
            TextView l = text(label, 13, DIM, 600);
            row.addView(l, new LinearLayout.LayoutParams(px(150), ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        if (kind == KIND_SWITCH) {
            TextView a = text("◀", 14, ACCENT, 700);
            row.addView(a);
            TextView v = text(value, 15, TEXT, 600);
            LinearLayout.LayoutParams vp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            vp.setMarginStart(px(10));
            vp.setMarginEnd(px(10));
            row.addView(v, vp);
            row.addView(text("▶", 14, ACCENT, 700));
        } else {
            row.addView(text(value, 15, TEXT, 600));
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = px(6);
        page.addView(row, lp);
        focusViews.add(row);
        focusKinds.add(kind);
        return row;
    }

    private void beginPage() {
        root.removeAllViews();
        focusViews.clear();
        focusKinds.clear();
        tableRows = new ArrayList<>();
        tableFavIdx = -1;
        page = new LinearLayout(ctx);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(px(56), px(38), px(56), px(30));
        root.addView(page, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        if (focusIdx >= focusViews.size()) focusIdx = 0;
    }

    private void applyFocus() {
        for (int i = 0; i < focusViews.size(); i++) {
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(px(14));
            bg.setColor(i == focusIdx ? ROW_BG_ON : ROW_BG);
            bg.setStroke(px(1), i == focusIdx ? 0x73FFB84D : 0x1FFFE4C8);
            focusViews.get(i).setBackground(bg);
        }
    }

    private void build() {
        if (!open) return;
        int keepFocus = focusIdx, keepOffset = tableOffset;
        if (card == WEATHER) buildWeather();
        else if (card == SOCCER) buildSoccer();
        else if (card == PRAYER) buildPrayer();
        focusIdx = clamp(keepFocus, Math.max(0, focusViews.size() - 1));
        if (card == SOCCER && autoScrollFav && !tableRows.isEmpty()) {
            tableOffset = clamp(tableOffset, maxTableOffset());
            autoScrollFav = false;
        } else {
            tableOffset = clamp(keepOffset, maxTableOffset());
        }
        applyTableWindow();
        applyFocus();
    }

    // ------------------------------------------------------------------ weather

    private void initWeather() {
        wOptions = new ArrayList<>();
        wOptions.add(null); // Auto
        wOptions.addAll(WeatherPanel.cityPlaces(ctx));
        String cur = LauncherSettings.weatherPlace(ctx);
        wIdx = 0;
        for (int i = 1; i < wOptions.size(); i++) {
            if (wOptions.get(i).id.equals(cur)) {
                wIdx = i;
                break;
            }
        }
        if (!cur.isEmpty() && wIdx == 0) {
            Weather.Place custom = Weather.place(WeatherPanel.places(ctx), cur);
            if (custom != null) {
                wOptions.add(1, custom);
                wIdx = 1;
            }
        }
        wWaiting = false;
    }

    /** One BMKG slot of the kept forecast, for the hourly strip. */
    private static final class Slot {
        LocalDateTime at;
        int temp;
        String desc;
        int hu;
        double ws;
    }

    private static final class DayF {
        LocalDate date;
        int min = Integer.MAX_VALUE, max = Integer.MIN_VALUE;
        String desc = "";
    }

    private void buildWeather() {
        beginPage();
        Weather.Place place = WeatherPanel.place(ctx, WeatherPanel.places(ctx));
        long age = WeatherPanel.forecastAge(ctx);
        LocalDate today = LocalDate.now();
        LocalDateTime nowHour = LocalDateTime.now().truncatedTo(java.time.temporal.ChronoUnit.HOURS);
        String fKey = (place != null ? place.id : "") + "@" + age + "@" + today;
        if (!fKey.equals(wParsedKey)) {
            wParsedKey = fKey;
            String raw = WeatherPanel.forecastJson(ctx);
            wCachedDay = place == null ? null : Weather.parseForecast(raw, place.id, today);
            wCachedNow = place == null ? null : Weather.parseNow(raw, LocalDateTime.now());
            wCachedSlots.clear();
            wCachedDays.clear();
            parseForecast(raw, wCachedSlots, wCachedDays);
        } else if (place != null && (wCachedNow == null || !wCachedNow.time.truncatedTo(java.time.temporal.ChronoUnit.HOURS).equals(nowHour))) {
            wCachedNow = WeatherPanel.nowFor(ctx);
        }
        String aKey = (place != null ? place.id : "") + "@" + nowHour;
        if (!aKey.equals(wAirKey) || wCachedAir == null) {
            wAirKey = aKey;
            wCachedAir = WeatherPanel.airFor(ctx);
        }
        Weather.Day day = wCachedDay;
        Weather.Now now = wCachedNow;
        Weather.Air air = wCachedAir;
        String title = "Cuaca";
        if (place != null) title += " · " + place.name;
        String sub = "";
        if (day != null) sub = Weather.terjemah(day.summary);
        if (age > 0) sub += (sub.isEmpty() ? "" : " · ") + "BMKG "
                + DateTimeFormatter.ofPattern("HH:mm").format(
                        Instant.ofEpochMilli(age).atZone(ZoneId.systemDefault()));
        header(title, sub, "", 0);

        // Now: the big reading.
        LinearLayout big = new LinearLayout(ctx);
        big.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = px(18);
        page.addView(big, blp);
        if (now != null) {
            big.addView(text(Math.round(now.temp) + "°C", 44, TEXT, 300));
            LinearLayout col = new LinearLayout(ctx);
            col.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.setMarginStart(px(18));
            col.addView(text("Terasa " + Math.round(now.feels) + "°C", 15, TEXT, 500));
            if (day != null) col.addView(text("Rentang hari ini " + day.min + "–" + day.max + "°C", 13, DIM, 400));
            big.addView(col, clp);
        } else {
            big.addView(text("Memuat…", 20, DIM, 400));
        }
        if (air != null) {
            LinearLayout col = new LinearLayout(ctx);
            col.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.setMarginStart(px(40));
            int ab = Weather.band(air.aqi, Weather.US_TOP);
            col.addView(text("AQI " + air.aqi + " · " + Weather.US_BANDS[ab], 15,
                    Weather.US_COLORS[ab], 600));
            if (!Double.isNaN(air.pm25)) {
                int pb = Weather.pm25Band(air.pm25);
                col.addView(text("PM2.5 " + Math.round(air.pm25) + " µg/m³ · " + Weather.US_BANDS[pb],
                        13, DIM, 400));
            }
            big.addView(col, clp);
        }

        List<Slot> slots = wCachedSlots;
        List<DayF> days = wCachedDays;
        if (day != null) {
            LinearLayout parts = new LinearLayout(ctx);
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            plp.topMargin = px(16);
            page.addView(parts, plp);
            String[][] pp = {{"PAGI", day.morning}, {"SIANG", day.afternoon}, {"MALAM", day.night}};
            for (String[] p : pp) {
                LinearLayout c = new LinearLayout(ctx);
                c.setOrientation(LinearLayout.VERTICAL);
                c.addView(text(p[0], 11, FAINT, 600));
                c.addView(text(Weather.terjemah(p[1]), 15, TEXT, 500));
                parts.addView(c, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            }
        }
        if (!slots.isEmpty()) {
            TextView cap = text("PER JAM", 11, FAINT, 600);
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cp.topMargin = px(18);
            page.addView(cap, cp);
            LinearLayout strip = new LinearLayout(ctx);
            page.addView(strip);
            LocalDateTime nowT = LocalDateTime.now();
            int shown = 0;
            for (Slot s : slots) {
                if (s.at.isBefore(nowT.minusHours(2)) || shown >= 8) continue;
                LinearLayout c = new LinearLayout(ctx);
                c.setOrientation(LinearLayout.VERTICAL);
                c.setGravity(Gravity.CENTER_HORIZONTAL);
                c.addView(text(DateTimeFormatter.ofPattern("HH:mm").format(s.at), 11, DIM, 500));
                c.addView(text(s.temp + "°", 17, TEXT, 600));
                TextView d = text(Weather.terjemah(s.desc), 10, DIM, 400);
                d.setGravity(Gravity.CENTER);
                c.addView(d);
                if (s.hu > 0) c.addView(text("Lembap " + s.hu + "%", 10, FAINT, 400));
                strip.addView(c, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                shown++;
            }
        }
        if (days.size() > 1) {
            TextView cap = text("HARI BERIKUTNYA", 11, FAINT, 600);
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cp.topMargin = px(16);
            page.addView(cap, cp);
            DateTimeFormatter df = DateTimeFormatter.ofPattern("EEE d MMM", new Locale("id"));
            for (DayF d : days) {
                if (d.date.equals(LocalDate.now())) continue;
                LinearLayout r = new LinearLayout(ctx);
                r.setGravity(Gravity.CENTER_VERTICAL);
                r.setPadding(0, px(3), 0, px(3));
                TextView dn = text(df.format(d.date), 14, TEXT, 500);
                r.addView(dn, new LinearLayout.LayoutParams(px(150), ViewGroup.LayoutParams.WRAP_CONTENT));
                r.addView(text(Weather.terjemah(d.desc), 14, DIM, 400),
                        new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                r.addView(text(d.min <= d.max ? d.min + "–" + d.max + "°C" : "–", 14, TEXT, 600));
                page.addView(r);
            }
        }
        if (wWaiting) {
            TextView w = text("Memuat lokasi baru…", 13, ACCENT, 500);
            LinearLayout.LayoutParams wp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            wp.topMargin = px(12);
            page.addView(w, wp);
        }

        String wVal = wIdx == 0
                ? "Otomatis" + (place != null ? " (" + place.name + ")" : "")
                : wOptions.get(wIdx).label();
        focusRow(KIND_SWITCH, "Lokasi", wVal);
        focusRow(KIND_ACTION, "", "Perbarui data cuaca");
    }

    /** Splits the kept BMKG JSON into its slots (from now on) and per-day summaries. */
    private static void parseForecast(String json, List<Slot> slotsOut, List<DayF> daysOut) {
        if (json == null || json.isEmpty()) return;
        try {
            JSONArray data = new JSONObject(json).optJSONArray("data");
            if (data == null || data.length() == 0) return;
            JSONObject first = data.optJSONObject(0);
            JSONArray days = first == null ? null : first.optJSONArray("cuaca");
            if (days == null) return;
            DateTimeFormatter f = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
            for (int d = 0; d < days.length(); d++) {
                JSONArray arr = days.optJSONArray(d);
                if (arr == null) continue;
                for (int s = 0; s < arr.length(); s++) {
                    JSONObject sl = arr.optJSONObject(s);
                    if (sl == null) continue;
                    LocalDateTime at;
                    try {
                        at = LocalDateTime.parse(sl.optString("local_datetime"), f);
                    } catch (RuntimeException e) {
                        continue;
                    }
                    Slot slot = new Slot();
                    slot.at = at;
                    slot.temp = sl.optInt("t");
                    String idDesc = sl.optString("weather_desc").trim();
                    slot.desc = !idDesc.isEmpty() ? idDesc : sl.optString("weather_desc_en").trim();
                    slot.hu = sl.optInt("hu");
                    slot.ws = sl.optDouble("ws", Double.NaN);
                    slotsOut.add(slot);
                    DayF df = null;
                    for (DayF x : daysOut) if (x.date.equals(at.toLocalDate())) { df = x; break; }
                    if (df == null) {
                        df = new DayF();
                        df.date = at.toLocalDate();
                        daysOut.add(df);
                    }
                    if (!sl.isNull("t")) {
                        df.min = Math.min(df.min, slot.temp);
                        df.max = Math.max(df.max, slot.temp);
                    }
                    if (!slot.desc.isEmpty()) df.desc = Weather.worse(df.desc, slot.desc);
                }
            }
        } catch (Exception ignored) {
        }
    }

    // ------------------------------------------------------------------ soccer

    private void initSoccer() {
        league = SoccerData.byId(LauncherSettings.choice(ctx, LauncherSettings.SOCCER_LEAGUE));
        leagueIdx = 0;
        for (int i = 0; i < SoccerData.LEAGUES.length; i++) {
            if (SoccerData.LEAGUES[i].id == league.id) leagueIdx = i;
        }
        sData = SoccerData.loadCached(ctx, league);
        sTeams = SoccerTeams.daftar(sData);
        syncTeamIdx();
    }

    private void syncTeamIdx() {
        String fav = LauncherSettings.soccerTeam(ctx);
        teamIdx = 0;
        for (int i = 0; i < sTeams.size(); i++) {
            if (sTeams.get(i).name.equals(fav)) {
                teamIdx = i + 1;
                break;
            }
        }
    }

    private void fetchSoccer(boolean force) {
        if (!open || league == null) return;
        final int want = league.id;
        SoccerData.fetchAsync((Activity) ctx, league, (l, r) -> {
            if (!open || league == null || league.id != want) return;
            if (r.data != null && !r.data.isEmpty()) {
                sData = r.data;
                sError = "";
                sTeams = SoccerTeams.daftar(sData);
                syncTeamIdx();
            } else if (r.error != null) {
                sError = r.error;
            }
            build();
        }, force);
    }

    private static boolean sameTeam(String a, String b) {
        return SoccerParse.samaTim(a, b);
    }

    private void buildSoccer() {
        beginPage();
        String fav = LauncherSettings.soccerTeam(ctx);
        boolean anyLive = false;
        if (sData != null) {
            for (SoccerParse.Match m : sData.matches) if (m.state == SoccerParse.ST_LIVE) anyLive = true;
        }
        String sub = league.name + (sData != null && !sData.season.isEmpty() ? " · " + sData.season : "");
        header("Sepak Bola", sub, anyLive ? "● LANGSUNG" : "", RED);

        LinearLayout cols = new LinearLayout(ctx);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.topMargin = px(14);
        page.addView(cols, clp);

        // Left: the controls and the favourite's matches. The focus rows must register in
        // visual order, so the table block (right) registers after them — see below.
        LinearLayout left = new LinearLayout(ctx);
        left.setOrientation(LinearLayout.VERTICAL);
        cols.addView(left, new LinearLayout.LayoutParams(px(360), ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout savePage = page;
        page = left; // switcher/action rows land in the left column
        focusRow(KIND_SWITCH, "Liga", league.name);
        focusRow(KIND_SWITCH, "Tim favorit", teamIdx == 0 ? "Tidak ada" : sTeams.get(teamIdx - 1).name);
        page = savePage;

        if (sData != null && !fav.isEmpty()) {
            SoccerParse.Match next = null, last = null;
            List<String> form = new ArrayList<>();
            List<Integer> formColor = new ArrayList<>();
            long nowMs = System.currentTimeMillis();
            List<SoccerParse.Match> done = new ArrayList<>();
            for (SoccerParse.Match m : sData.matches) {
                boolean mine = sameTeam(m.home, fav) || sameTeam(m.away, fav);
                if (!mine) continue;
                if (m.state == SoccerParse.ST_SCHEDULED && m.utcTime > nowMs - 3_600_000L
                        && (next == null || m.utcTime < next.utcTime)) next = m;
                if (m.state == SoccerParse.ST_FINISHED) done.add(m);
            }
            done.sort((a, b) -> Long.compare(b.utcTime, a.utcTime));
            if (!done.isEmpty()) last = done.get(0);
            for (int i = done.size() - 1; i >= 0 && form.size() < 5; i--) {
                SoccerParse.Match m = done.get(i);
                boolean home = sameTeam(m.home, fav);
                int us, them;
                try {
                    us = Integer.parseInt(home ? m.homeScore : m.awayScore);
                    them = Integer.parseInt(home ? m.awayScore : m.homeScore);
                } catch (RuntimeException e) {
                    continue;
                }
                if (us > them) { form.add(0, "M"); formColor.add(0, GREEN); }
                else if (us < them) { form.add(0, "K"); formColor.add(0, RED); }
                else { form.add(0, "S"); formColor.add(0, DIM); }
            }
            LinearLayout info = new LinearLayout(ctx);
            info.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            ilp.topMargin = px(16);
            left.addView(info, ilp);
            DateTimeFormatter mf = DateTimeFormatter.ofPattern("EEE d MMM · HH:mm", new Locale("id"));
            if (next != null) {
                boolean home = sameTeam(next.home, fav);
                info.addView(text("BERIKUTNYA", 11, FAINT, 600));
                info.addView(text((home ? "vs " + next.away : "ke kandang " + next.home), 16, TEXT, 600));
                info.addView(text(mf.format(Instant.ofEpochMilli(next.utcTime)
                        .atZone(ZoneId.systemDefault())) + (home ? " · Kandang" : " · Tandang"), 13, DIM, 400));
            }
            if (last != null) {
                TextView cap = text("TERAKHIR", 11, FAINT, 600);
                LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                cp.topMargin = px(12);
                info.addView(cap, cp);
                info.addView(text(last.home + " " + last.homeScore + " – " + last.awayScore + " "
                        + last.away, 14, TEXT, 500));
            }
            if (!form.isEmpty()) {
                LinearLayout fr = new LinearLayout(ctx);
                fr.setGravity(Gravity.CENTER_VERTICAL);
                LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                fp.topMargin = px(10);
                TextView cap = text("PERFORMA  ", 11, FAINT, 600);
                fr.addView(cap);
                for (int i = 0; i < form.size(); i++) {
                    TextView b = text(" " + form.get(i) + " ", 12, formColor.get(i), 700);
                    fr.addView(b);
                }
                info.addView(fr, fp);
            }
        }

        // Right: the full standings, windowed; up/down on its row scrolls the window.
        LinearLayout right = new LinearLayout(ctx);
        right.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        rlp.setMarginStart(px(28));
        cols.addView(right, rlp);
        page = right;
        LinearLayout tableHead = focusRow(KIND_TABLE, "",
                "Klasemen" + (sData != null ? " · " + sData.source : ""));
        tableHead.setPadding(px(14), px(7), px(14), px(7));
        page = savePage;

        if (sData == null || sData.table.isEmpty()) {
            TextView e = text(sError.isEmpty() ? "Memuat…" : sError, 14, DIM, 400);
            LinearLayout.LayoutParams ep = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            ep.topMargin = px(12);
            right.addView(e, ep);
        } else {
            right.addView(tableHeaderRow());
            LinearLayout box = new LinearLayout(ctx);
            box.setOrientation(LinearLayout.VERTICAL);
            right.addView(box);
            List<SoccerParse.Row> rows = SoccerParse.urutPeringkat(sData);
            SoccerParse.Row favRow = SoccerParse.barisFavorit(sData, fav);
            for (SoccerParse.Row r : rows) {
                boolean isFav = favRow != null && r == favRow;
                View v = tableRow(r, isFav);
                if (isFav) tableFavIdx = tableRows.size();
                tableRows.add(v);
                box.addView(v);
            }
            tablePos = text("", 11, FAINT, 400);
            tablePos.setGravity(Gravity.END);
            right.addView(tablePos);
            if (tableFavIdx > TABLE_WIN - 2) {
                tableOffset = clamp(tableFavIdx - TABLE_WIN / 2, maxTableOffset());
            }
        }

        page = left;
        focusRow(KIND_ACTION, "", "Perbarui data bola");
        page = savePage;
    }

    private LinearLayout tableHeaderRow() {
        LinearLayout r = new LinearLayout(ctx);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(px(10), px(4), px(10), px(4));
        String[] cols = {"#", "TIM", "MN", "M", "S", "K", "+/-", "POIN"};
        int[] w = {30, 0, 34, 34, 34, 34, 48, 44};
        for (int i = 0; i < cols.length; i++) {
            TextView t = text(cols[i], 11, FAINT, 600);
            if (i > 1) t.setGravity(Gravity.END);
            if (w[i] == 0) r.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            else r.addView(t, new LinearLayout.LayoutParams(px(w[i]), ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        return r;
    }

    private LinearLayout tableRow(SoccerParse.Row r, boolean isFav) {
        LinearLayout row = new LinearLayout(ctx);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(px(10), px(5), px(10), px(5));
        if (isFav) {
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(px(6));
            bg.setColor(0x22FF9E00);
            row.setBackground(bg);
        }
        int tc = isFav ? ACCENT : TEXT;
        TextView rank = text(String.valueOf(r.rank), 13, DIM, 600);
        row.addView(rank, new LinearLayout.LayoutParams(px(30), ViewGroup.LayoutParams.WRAP_CONTENT));
        View bar = new View(ctx);
        bar.setBackgroundColor(r.qualColor != 0 ? r.qualColor : 0x00000000);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(px(4), px(16));
        bp.setMarginEnd(px(8));
        row.addView(bar, bp);
        TextView name = text(r.name, 14, tc, isFav ? 700 : 500);
        row.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        String[] vals = {String.valueOf(r.played), String.valueOf(r.won), String.valueOf(r.drawn),
                String.valueOf(r.lost), (r.goalDiff > 0 ? "+" : "") + r.goalDiff,
                String.valueOf(r.points)};
        int[] w = {34, 34, 34, 34, 48, 44};
        for (int i = 0; i < vals.length; i++) {
            TextView t = text(vals[i], 13, i == 5 ? tc : DIM, i == 5 ? 700 : 400);
            t.setGravity(Gravity.END);
            row.addView(t, new LinearLayout.LayoutParams(px(w[i]), ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        return row;
    }

    private void applyTableWindow() {
        for (int i = 0; i < tableRows.size(); i++) {
            boolean vis = i >= tableOffset && i < tableOffset + TABLE_WIN;
            tableRows.get(i).setVisibility(vis ? View.VISIBLE : View.GONE);
        }
        if (tablePos != null && !tableRows.isEmpty()) {
            tablePos.setText("Baris " + (tableOffset + 1) + "–"
                    + Math.min(tableOffset + TABLE_WIN, tableRows.size())
                    + " dari " + tableRows.size() + " · ▲▼ gulir di baris Klasemen");
        }
    }

    // ------------------------------------------------------------------ prayer

    private void initPrayer() {
        zOptions.clear();
        zOptions.add(new String[]{LauncherSettings.ZONE_AUTO, "Otomatis"});
        for (String e : ctx.getResources().getStringArray(R.array.prayer_zones)) {
            String[] z = e.split("\\|", 3);
            if (z.length >= 3) zOptions.add(new String[]{z[1].trim(), z[2].trim()});
        }
        String zone = LauncherSettings.zone(ctx);
        boolean auto = LauncherSettings.zoneAuto(ctx);
        zIdx = 0;
        if (!auto) {
            for (int i = 1; i < zOptions.size(); i++) {
                if (zOptions.get(i)[0].equals(zone)) {
                    zIdx = i;
                    break;
                }
            }
            if (zIdx == 0 && !zone.isEmpty()) {
                zOptions.add(1, new String[]{zone, WeatherPanel.zoneLabel(ctx, zone)});
                zIdx = 1;
            }
        }
    }

    private void buildPrayer() {
        beginPage();
        String zone = LauncherSettings.zone(ctx);
        LocalDate today = LocalDate.now();
        boolean subuhOffset = LauncherSettings.flag(ctx, LauncherSettings.PRAYER_SUBUH_OFFSET);
        String pKey = zone + "@" + today + "@" + subuhOffset;
        if (!pKey.equals(pParsedKey) || pCachedTimes == null) {
            pParsedKey = pKey;
            pCachedTimes = PrayerPanel.cachedTimes(ctx, zone, today);
            pCachedHijri = PrayerPanel.cachedHijri(ctx, zone, today);
        }
        LocalTime[] t = pCachedTimes;
        String hijri = pCachedHijri;
        DateTimeFormatter df = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", new Locale("id"));
        header("Jadwal Salat · " + WeatherPanel.zoneLabel(ctx, zone),
                df.format(today) + (hijri != null && !hijri.isEmpty() ? " · " + hijri : ""), "", 0);

        if (t == null) {
            TextView e = text("Jadwal belum tersedia — tekan Perbarui, atau periksa koneksi TV.",
                    15, DIM, 400);
            LinearLayout.LayoutParams ep = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            ep.topMargin = px(20);
            page.addView(e, ep);
        } else {
            boolean h24 = LauncherSettings.use24h(ctx);
            DateTimeFormatter tf = DateTimeFormatter.ofPattern(h24 ? "HH:mm" : "h:mm");
            LocalTime now = LocalTime.now();
            int next = -1;
            for (int i = 0; i < t.length; i++) {
                if (t[i] != null && t[i].isAfter(now)) {
                    next = i;
                    break;
                }
            }
            LinearLayout list = new LinearLayout(ctx);
            list.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            llp.topMargin = px(14);
            page.addView(list, llp);
            for (int i = 0; i < PrayerPanel.NAMES.length; i++) {
                LinearLayout r = new LinearLayout(ctx);
                r.setGravity(Gravity.CENTER_VERTICAL);
                r.setPadding(px(14), px(8), px(14), px(8));
                boolean isNext = i == next;
                if (isNext) {
                    GradientDrawable bg = new GradientDrawable();
                    bg.setCornerRadius(px(10));
                    bg.setColor(0x22FF9E00);
                    r.setBackground(bg);
                }
                TextView n = text(PrayerPanel.NAMES[i], 17, isNext ? ACCENT : TEXT, 600);
                r.addView(n, new LinearLayout.LayoutParams(px(160), ViewGroup.LayoutParams.WRAP_CONTENT));
                r.addView(text(t[i] == null ? "--:--" : tf.format(t[i]), 20,
                        isNext ? ACCENT : TEXT, 600), new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                if (isNext) {
                    Duration d = Duration.between(now, t[i]);
                    long m = Math.max(1, (long) Math.ceil(d.getSeconds() / 60.0));
                    r.addView(text(m >= 60 ? (m / 60) + "j " + (m % 60) + "m lagi" : m + "m lagi",
                            14, ACCENT, 600));
                }
                list.addView(r);
            }
            if (next < 0 && t[0] != null) {
                LocalTime[] tom = PrayerPanel.cachedTimes(ctx, zone, today.plusDays(1));
                LocalTime fajr = tom != null && tom[0] != null ? tom[0] : t[0];
                TextView note = text("Salat berikutnya: Subuh besok " + tf.format(fajr)
                        + (tom != null && tom[0] != null ? "" : " (perkiraan hari ini)"), 13, DIM, 400);
                LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                np.topMargin = px(10);
                page.addView(note, np);
            }
        }

        String zVal = zIdx == 0
                ? "Otomatis (" + WeatherPanel.zoneLabel(ctx, zone) + ")"
                : zOptions.get(zIdx)[1];
        focusRow(KIND_SWITCH, "Zona", zVal);
        focusRow(KIND_ACTION, "", "Perbarui jadwal salat");
    }

    // ------------------------------------------------------------------ switchers

    private void cycle(int dir) {
        if (card == WEATHER) {
            wIdx = (wIdx + dir + wOptions.size()) % wOptions.size();
            String id = wIdx == 0 ? "" : wOptions.get(wIdx).id;
            LauncherSettings.setWeatherPlace(ctx, id);
            wWaiting = true;
            build();
            main.postDelayed(this::build, 1800);
            main.postDelayed(() -> {
                wWaiting = false;
                build();
            }, 6000);
        } else if (card == SOCCER) {
            // Which switcher is focused? The first two focus rows are Liga then Tim favorit.
            if (focusIdx == 0) {
                leagueIdx = (leagueIdx + dir + SoccerData.LEAGUES.length) % SoccerData.LEAGUES.length;
                league = SoccerData.LEAGUES[leagueIdx];
                LauncherSettings.setChoice(ctx, LauncherSettings.SOCCER_LEAGUE, league.id);
                sData = SoccerData.loadCached(ctx, league);
                sTeams = SoccerTeams.daftar(sData);
                syncTeamIdx();
                tableOffset = 0;
                autoScrollFav = true;
                build();
                fetchSoccer(false);
            } else if (focusIdx == 1) {
                int n = sTeams.size() + 1;
                teamIdx = (teamIdx + dir + n) % n;
                LauncherSettings.setSoccerTeam(ctx, teamIdx == 0 ? "" : sTeams.get(teamIdx - 1).name);
                autoScrollFav = true;
                build();
            }
        } else if (card == PRAYER) {
            zIdx = (zIdx + dir + zOptions.size()) % zOptions.size();
            String v = zOptions.get(zIdx)[0];
            LauncherSettings.setZone(ctx, v);
            if (LauncherSettings.ZONE_AUTO.equals(v)) LauncherSettings.detectZone(ctx);
            build();
            main.postDelayed(this::build, 1500);
        }
    }
}
