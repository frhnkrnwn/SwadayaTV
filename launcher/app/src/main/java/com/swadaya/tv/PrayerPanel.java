package com.swadaya.tv;

import android.content.Context;
import android.content.res.ColorStateList;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.YearMonth;
import java.util.Locale;
import java.util.concurrent.Executor;

/**
 * Prayer times card for the chosen Indonesian city (Kemenag's method, through Aladhan), plus the
 * Hijri date line above the clock.
 *
 * The whole month for the city is fetched once, cached in the app's files dir, and fetched again
 * only when the city or month changes (or after a failed fetch, at most once a minute when the
 * network comes back). Display updates ride on the clock's minute tick, so there's no polling.
 */
final class PrayerPanel {
    private static final String API_BASE =
            "https://api.aladhan.com/v1/calendar/%d/%d?latitude=%.5f&longitude=%.5f&method=20";
    private static final String[] KEYS = {"fajr", "dhuhr", "asr", "maghrib", "isha"};
    static final String[] NAMES = {"Subuh", "Dzuhur", "Ashar", "Maghrib", "Isya"};
    /** Dawn, midday sun, afternoon sun, sunset, night: one per prayer, in NAMES order. */
    static final int[] ICONS = {R.drawable.ic_fajr, R.drawable.ic_dhuhr, R.drawable.ic_asr,
            R.drawable.ic_maghrib, R.drawable.ic_isya};
    private static final String[] HIJRI_MONTHS = {"Muharram", "Safar", "Rabiul Awal", "Rabiul Akhir",
            "Jumadil Awal", "Jumadil Akhir", "Rajab", "Sya'ban", "Ramadan", "Syawal", "Zulkaidah", "Zulhijjah"};
    private static final int TEXT = 0xFFFFFBF7, DIM = 0xA8FFEAD6, NEXT = 0xFFFFD166;
    private static final int NEXT_BG = 0x2BFF9824, NEXT_STROKE = 0x66FFC46B;

    private final Context ctx;
    private final Executor worker;
    private final Handler main = new Handler(Looper.getMainLooper());
    private String zone; // Settings → Prayer times → Zone
    private final float dp;
    private final TextView hijriView, countdown, title;
    private final LinearLayout[] cells = new LinearLayout[KEYS.length];
    private final TextView[] times = new TextView[KEYS.length];
    private final TextView[] names = new TextView[KEYS.length];
    private final ImageView[] icons = new ImageView[KEYS.length];
    private final ImageView headerIcon; // the next prayer's icon, beside "SALAT · zone"
    private final LinearLayout prayerRow;
    private boolean compact = false;

    private JSONArray month;
    private YearMonth monthKey;
    private boolean fetching;
    private long lastAttempt;

    PrayerPanel(Context ctx, LinearLayout root, TextView hijriView, Executor worker) {
        this.ctx = ctx;
        this.worker = worker;
        this.hijriView = hijriView;
        dp = ctx.getResources().getDisplayMetrics().density;
        zone = LauncherSettings.zone(ctx);

        LinearLayout header = new LinearLayout(ctx);
        header.setGravity(Gravity.CENTER_VERTICAL);
        android.widget.FrameLayout badge = new android.widget.FrameLayout(ctx);
        android.graphics.drawable.GradientDrawable bbg = new android.graphics.drawable.GradientDrawable();
        bbg.setColor(0x2EFFB84D);
        bbg.setCornerRadius(px(7));
        badge.setBackground(bbg);
        headerIcon = new ImageView(ctx);
        headerIcon.setImageResource(R.drawable.ic_crescent);
        headerIcon.setImageTintList(ColorStateList.valueOf(NEXT));
        headerIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int ip = px(5);
        headerIcon.setPadding(ip, ip, ip, ip);
        badge.addView(headerIcon, new android.widget.FrameLayout.LayoutParams(px(22), px(22)));
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(px(22), px(22));
        mlp.setMarginEnd(px(7));
        header.addView(badge, mlp);
        title = small("SALAT · " + WeatherPanel.zoneShortLabel(ctx, zone).toUpperCase(Locale.ROOT), DIM, 10.5f);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.setMarginEnd(px(6));
        header.addView(title, tlp);
        countdown = small("", NEXT, 10f);
        countdown.setLetterSpacing(0.03f);
        android.graphics.drawable.GradientDrawable cbg = new android.graphics.drawable.GradientDrawable();
        cbg.setColor(0x26FF9824);
        cbg.setCornerRadius(px(10));
        countdown.setBackground(cbg);
        countdown.setPadding(px(8), px(3), px(8), px(3));
        countdown.setVisibility(android.view.View.GONE);
        header.addView(countdown, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(header);

        prayerRow = new LinearLayout(ctx);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = px(6);
        root.addView(prayerRow, rlp);
        for (int i = 0; i < KEYS.length; i++) {
            LinearLayout cell = new LinearLayout(ctx);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER_HORIZONTAL);
            cell.setPadding(px(4), px(4), px(4), px(4));
            cells[i] = cell;
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) clp.setMarginStart(px(3));
            prayerRow.addView(cell, clp);
            times[i] = new TextView(ctx);
            times[i].setTextSize(16.5f);
            times[i].setTypeface(Fonts.outfit(ctx, 600));
            times[i].setFontFeatureSettings("tnum");
            times[i].setTextColor(TEXT);
            times[i].setIncludeFontPadding(false);
            times[i].setText("--:--");
            cell.addView(times[i], new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            // [icon] NAME under the time
            LinearLayout label = new LinearLayout(ctx);
            label.setGravity(Gravity.CENTER_VERTICAL);
            icons[i] = new ImageView(ctx);
            icons[i].setImageResource(ICONS[i]);
            icons[i].setImageTintList(ColorStateList.valueOf(DIM));
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(px(10), px(10));
            ilp.setMarginEnd(px(3));
            label.addView(icons[i], ilp);
            names[i] = small(NAMES[i].toUpperCase(Locale.ROOT), DIM, 8.5f);
            label.addView(names[i]);
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            nlp.topMargin = px(3);
            cell.addView(label, nlp);
        }
    }

    /** Ringkas metrik vertikal saat dock berisi aplikasi agar tidak pernah mendekati label dock. */
    void setCompact(boolean c) {
        if (compact == c) return;
        compact = c;
        LinearLayout.LayoutParams rlp = (LinearLayout.LayoutParams) prayerRow.getLayoutParams();
        rlp.topMargin = px(compact ? 4 : 6);
        prayerRow.setLayoutParams(rlp);
        int vpad = px(compact ? 2.5f : 4f);
        for (LinearLayout cell : cells) cell.setPadding(px(4), vpad, px(4), vpad);
    }

    /** Called every minute (clock tick) and on resume. */
    void refresh() {
        hijriView.setVisibility(LauncherSettings.flag(ctx, LauncherSettings.SHOW_PRAYER)
                ? android.view.View.VISIBLE : android.view.View.GONE);
        if (!needsTimes()) return;
        LocalDate today = LocalDate.now();
        YearMonth ym = YearMonth.from(today);
        if (month == null || !ym.equals(monthKey)) {
            month = readCache(ym);
            monthKey = month == null ? null : ym;
            if (month == null) fetch(ym);
        }
        render(today, LocalTime.now());
    }

    /** Zone changed in Settings: show that zone's times (from cache, else fetched). */
    void setZone(String z) {
        if (z.equals(zone)) return;
        zone = z;
        title.setText("SALAT · " + WeatherPanel.zoneShortLabel(ctx, zone).toUpperCase(Locale.ROOT));
        month = null;
        monthKey = null;
        fetching = false; // a fetch for the old zone is dropped when it lands
        refresh();
    }

    /** Network came back: retry a failed fetch (at most once a minute). */
    void onNetworkAvailable() {
        if (!needsTimes()) return;
        if (month == null && !fetching && System.currentTimeMillis() - lastAttempt > 60_000) {
            fetch(YearMonth.now());
        }
    }

    /** The hidden card still supplies the month cache when azan/reminders are enabled. */
    private boolean needsTimes() {
        return LauncherSettings.flag(ctx, LauncherSettings.SHOW_PRAYER)
                || LauncherSettings.flag(ctx, LauncherSettings.AZAN)
                || LauncherSettings.choice(ctx, LauncherSettings.PRAYER_REMINDER) > 0;
    }

    // ---------------------------------------------------------------- display

    private void render(LocalDate today, LocalTime now) {
        JSONObject day = entryFor(today);
        if (day == null) {
            hijriView.setText("");
            countdown.setText(fetching ? "Memuat…" : "");
            countdown.setVisibility(fetching ? android.view.View.VISIBLE : android.view.View.GONE);
            return;
        }
        hijriView.setText(hijri(day.optString("hijri")));

        LocalTime[] t = new LocalTime[KEYS.length];
        boolean h24 = LauncherSettings.use24h(ctx);
        boolean subuhOffset = LauncherSettings.flag(ctx, LauncherSettings.PRAYER_SUBUH_OFFSET);
        for (int i = 0; i < KEYS.length; i++) {
            t[i] = parse(day.optString(KEYS[i]));
            if (i == 0 && subuhOffset && t[i] != null) t[i] = t[i].plusMinutes(8);
            times[i].setText(t[i] == null ? "--:--" : t[i].format(java.time.format.DateTimeFormatter.ofPattern(h24 ? "HH:mm" : "h:mm")));
        }

        // Next prayer today, or tomorrow's Fajr after Isya.
        int next = -1;
        for (int i = 0; i < KEYS.length; i++) {
            if (t[i] != null && t[i].isAfter(now)) {
                next = i;
                break;
            }
        }
        LocalDateTime target;
        if (next >= 0) {
            target = today.atTime(t[next]);
        } else {
            next = 0;
            JSONObject tomorrow = entryFor(today.plusDays(1));
            LocalTime fajr = tomorrow != null ? parse(tomorrow.optString(KEYS[0])) : null;
            if (tomorrow != null && subuhOffset && fajr != null) fajr = fajr.plusMinutes(8);
            if (fajr == null) fajr = t[0]; // t[0] already includes subuhOffset when enabled
            target = fajr == null ? null : today.plusDays(1).atTime(fajr);
        }
        for (int i = 0; i < KEYS.length; i++) {
            boolean isNext = i == next;
            int c = isNext ? NEXT : TEXT;
            times[i].setTextColor(c);
            names[i].setTextColor(isNext ? NEXT : DIM);
            icons[i].setImageTintList(ColorStateList.valueOf(isNext ? NEXT : DIM));
            if (isNext) {
                android.graphics.drawable.GradientDrawable hl = new android.graphics.drawable.GradientDrawable();
                hl.setColor(NEXT_BG);
                hl.setStroke(Math.max(1, px(1)), NEXT_STROKE);
                hl.setCornerRadius(px(11));
                cells[i].setBackground(hl);
            } else {
                cells[i].setBackground(null);
            }
        }
        headerIcon.setImageResource(ICONS[next]);
        if (target != null) {
            long mins = (long) Math.ceil(Duration.between(LocalDateTime.of(today, now), target).getSeconds() / 60.0);
            long h = mins / 60, m = mins % 60;
            countdown.setText(NAMES[next] + " dalam " + (h > 0 ? h + " jam " + m + " mnt" : m + " mnt"));
            countdown.setVisibility(android.view.View.VISIBLE);
        } else {
            countdown.setText("");
            countdown.setVisibility(android.view.View.GONE);
        }
    }

    private JSONObject entryFor(LocalDate date) {
        if (month == null || !YearMonth.from(date).equals(monthKey)) return null;
        for (int i = 0; i < month.length(); i++) {
            JSONObject o = month.optJSONObject(i);
            String d = o == null ? "" : o.optString("date"); // e.g. "20-10-2026" or "1-10-2026"
            if (matchesDay(d, date.getDayOfMonth())) return o;
        }
        return null;
    }

    /** True when an Aladhan DD-MM-YYYY or D-M-YYYY date string starts with {@code dayOfMonth}. */
    static boolean matchesDay(String dateField, int dayOfMonth) {
        if (dateField == null || dateField.isEmpty() || dayOfMonth < 1 || dayOfMonth > 31) return false;
        int dash = dateField.indexOf('-');
        String head = dash > 0 ? dateField.substring(0, dash)
                : (dateField.length() >= 2 ? dateField.substring(0, 2) : dateField);
        if (head.isEmpty() || head.length() > 2) return false;
        for (int i = 0; i < head.length(); i++) {
            char c = head.charAt(i);
            if (c < '0' || c > '9') return false;
        }
        return Integer.parseInt(head) == dayOfMonth;
    }

    private static LocalTime parse(String hms) {
        try {
            return LocalTime.parse(hms);
        } catch (Exception e) {
            return null;
        }
    }

    /** "1448-05-19" -> "19 Jumadil Awal 1448H". */
    static String hijri(String raw) {
        if (raw == null) return "";
        String[] p = raw.split("-");
        if (p.length != 3) return raw;
        try {
            int m = Integer.parseInt(p[1]);
            String name = m >= 1 && m <= 12 ? HIJRI_MONTHS[m - 1] : p[1];
            return Integer.parseInt(p[2]) + " " + name + " " + p[0] + "H";
        } catch (NumberFormatException e) {
            return raw;
        }
    }

    // ---------------------------------------------------------------- data

    private File cacheFile(String z, YearMonth ym) {
        return new File(ctx.getFilesDir(), "prayer-" + z + "-" + ym + ".json");
    }

    /**
     * Today's five times (Fajr..Isya) for {@code zone} from the month cache this card keeps, for
     * the azan in RemoteService; null if that month isn't cached yet. Blocking (file read).
     */
    static LocalTime[] cachedTimes(Context ctx, String zone, LocalDate date) {
        File f = new File(ctx.getFilesDir(), "prayer-" + zone + "-" + YearMonth.from(date) + ".json");
        if (!f.isFile()) return null;
        try (BufferedReader r = new BufferedReader(new FileReader(f))) {
            StringBuilder sb = new StringBuilder();
            for (String line; (line = r.readLine()) != null; ) sb.append(line);
            JSONArray month = new JSONArray(sb.toString());
            for (int i = 0; i < month.length(); i++) {
                JSONObject o = month.optJSONObject(i);
                String d = o == null ? "" : o.optString("date"); // e.g. "20-10-2026"
                if (matchesDay(d, date.getDayOfMonth())) {
                    LocalTime[] t = new LocalTime[KEYS.length];
                    boolean subuhOffset = LauncherSettings.flag(ctx, LauncherSettings.PRAYER_SUBUH_OFFSET);
                    for (int k = 0; k < KEYS.length; k++) {
                        t[k] = parse(o.optString(KEYS[k]));
                        if (k == 0 && subuhOffset && t[k] != null) t[k] = t[k].plusMinutes(8);
                    }
                    return t;
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    /**
     * Today's Hijri date ("19 Jamadilawal 1448H") for {@code zone} from the month cache, for the
     * screen saver's clock; null if that month isn't cached yet. Blocking (file read).
     */
    static String cachedHijri(Context ctx, String zone, LocalDate date) {
        File f = new File(ctx.getFilesDir(), "prayer-" + zone + "-" + YearMonth.from(date) + ".json");
        if (!f.isFile()) return null;
        try (BufferedReader r = new BufferedReader(new FileReader(f))) {
            StringBuilder sb = new StringBuilder();
            for (String line; (line = r.readLine()) != null; ) sb.append(line);
            JSONArray month = new JSONArray(sb.toString());
            for (int i = 0; i < month.length(); i++) {
                JSONObject o = month.optJSONObject(i);
                String d = o == null ? "" : o.optString("date");
                if (matchesDay(d, date.getDayOfMonth())) {
                    String h = o.optString("hijri");
                    return h.isEmpty() ? null : hijri(h);
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private JSONArray readCache(YearMonth ym) {
        File f = cacheFile(zone, ym);
        if (!f.isFile()) return null;
        try (BufferedReader r = new BufferedReader(new FileReader(f))) {
            StringBuilder sb = new StringBuilder();
            for (String line; (line = r.readLine()) != null; ) sb.append(line);
            return new JSONArray(sb.toString());
        } catch (Exception e) {
            return null;
        }
    }

    private void fetch(YearMonth ym) {
        if (fetching) return;
        fetching = true;
        lastAttempt = System.currentTimeMillis();
        String z = zone;
        worker.execute(() -> {
            JSONArray result = null;
            HttpURLConnection c = null;
            try {
                WeatherPanel.districts(ctx); // a district zone's point is registered by loading
                double[] at = Globe.zonePlace(z);
                String url = String.format(java.util.Locale.ROOT, API_BASE,
                        ym.getYear(), ym.getMonthValue(), at[0], at[1]);
                c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(15_000);
                c.setReadTimeout(15_000);
                c.setRequestProperty("Accept", "application/json");
                int code = c.getResponseCode();
                if (code != 200) android.util.Log.w("TvHome", "prayer fetch HTTP " + code);
                if (code == 200) {
                    StringBuilder sb = new StringBuilder();
                    try (BufferedReader r = new BufferedReader(
                            new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8))) {
                        for (String line; (line = r.readLine()) != null; ) sb.append(line);
                    }
                    JSONArray data = new JSONObject(sb.toString()).getJSONArray("data");
                    JSONArray arr = new JSONArray();
                    for (int i = 0; i < data.length(); i++) {
                        JSONObject d = data.optJSONObject(i);
                        if (d == null) continue;
                        JSONObject timings = d.optJSONObject("timings");
                        JSONObject dateObj = d.optJSONObject("date");
                        if (timings == null || dateObj == null) continue;
                        JSONObject greg = dateObj.optJSONObject("gregorian");
                        JSONObject hijri = dateObj.optJSONObject("hijri");
                        JSONObject entry = new JSONObject();
                        String day = greg != null && !greg.optString("day").isEmpty()
                                ? greg.optString("day")
                                : String.format(java.util.Locale.ROOT, "%02d", i + 1);
                        entry.put("date", day + "-" + ym.getMonthValue() + "-" + ym.getYear());
                        String[] ks = {"Fajr", "Dhuhr", "Asr", "Maghrib", "Isha"};
                        for (int k = 0; k < KEYS.length; k++) {
                            String v = timings.optString(ks[k]);
                            int sp = v.indexOf(' ');
                            if (sp >= 0) v = v.substring(0, sp);
                            entry.put(KEYS[k], v);
                        }
                        if (hijri != null) {
                            String yh = hijri.optString("year");
                            String mh = "";
                            JSONObject mobj = hijri.optJSONObject("month");
                            if (mobj != null) mh = mobj.optString("number");
                            String dh = hijri.optString("day");
                            entry.put("hijri", yh + "-" + mh + "-" + dh);
                        }
                        arr.put(entry);
                    }
                    if (arr.length() > 0) {
                        result = arr;
                        writeCache(z, ym, arr);
                    }
                }
            } catch (Exception e) {
                android.util.Log.w("TvHome", "prayer fetch failed", e);
            } finally {
                if (c != null) c.disconnect();
            }
            JSONArray done = result;
            main.post(() -> {
                if (!z.equals(zone)) return; // the city changed meanwhile
                fetching = false;
                if (done != null) {
                    month = done;
                    monthKey = ym;
                }
                render(LocalDate.now(), LocalTime.now());
            });
        });
    }

    private void writeCache(String z, YearMonth ym, JSONArray arr) throws IOException {
        File target = cacheFile(z, ym);
        File tmp = new File(ctx.getFilesDir(), target.getName() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(arr.toString().getBytes(StandardCharsets.UTF_8));
            out.getFD().sync();
        } catch (IOException e) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            throw e;
        }
        if (!tmp.renameTo(target)) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            throw new IOException("couldn't replace prayer cache");
        }
        File[] old = ctx.getFilesDir().listFiles((d, n) -> n.startsWith("prayer-") && !n.equals(target.getName()));
        if (old != null) for (File f : old) //noinspection ResultOfMethodCallIgnored
            f.delete();
    }

    // ---------------------------------------------------------------- helpers

    /** The icon for a prayer name in NAMES; the crescent for anything else. */
    static int icon(String name) {
        for (int i = 0; i < NAMES.length; i++) if (NAMES[i].equals(name)) return ICONS[i];
        return R.drawable.ic_crescent;
    }

    private int px(float dps) {
        return Math.round(dps * dp);
    }

    private TextView small(String text, int color, float size) {
        TextView t = new TextView(ctx);
        t.setText(text);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setLetterSpacing(0.08f);
        t.setTypeface(Fonts.outfit(ctx, 600));
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }
}
