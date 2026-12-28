package com.swadaya.tv;

import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The phone remote's Settings tab: the same options as the TV's Settings page (minus the phone
 * remote's own switch and "Forget all paired phones", which would cut the phone off), sent as a
 * schema the page renders. A change is checked against that schema before it's saved, so the
 * phone can only set what the TV offers. Also the wallpaper list with small thumbnails.
 */
final class RemoteSettings {
    private static final int THUMB_W = 360;

    private final Context ctx;
    private final AtomicBoolean fetching = new AtomicBoolean();
    // Thumbnails by file path + modified time; a few dozen KB each.
    private final Map<String, byte[]> thumbs = new LinkedHashMap<String, byte[]>(16, .75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, byte[]> e) {
            return size() > 24;
        }
    };

    RemoteSettings(Context ctx) {
        this.ctx = ctx;
    }

    void trim() {
        synchronized (thumbs) {
            thumbs.clear();
        }
    }

    // ---------------------------------------------------------------- schema

    JSONObject schema() throws JSONException {
        JSONArray cats = new JSONArray();
        cats.put(category("Beranda", "Kartu, jam, dan wallpaper",
                toggle(LauncherSettings.LIGHT_MODE, "Mode Enteng",
                        "Buat TV RAM kecil: kartu cuaca, sepak bola, dan sistem tidak dimuat, efek cuaca dan wallpaper video mati, animasi berhenti. Musik latar tetap jalan"),
                choice(LauncherSettings.CLOCK, "Jam", "Format 24 jam standar Indonesia, atau ikuti pengaturan TV",
                        new int[] {LauncherSettings.CLOCK_24, LauncherSettings.CLOCK_AUTO, LauncherSettings.CLOCK_12},
                        new String[] {"24 jam", "Otomatis", "12 jam"}),
                choice(LauncherSettings.APPS_PER_ROW, "Aplikasi per baris", "Dock dan daftar aplikasi. Lebih banyak aplikasi, ubin lebih kecil",
                        new int[] {5, 6, 7}, new String[] {"5", "6", "7"}),
                toggle(LauncherSettings.SHOW_SYSTEM, "Kartu sistem", "CPU, RAM, penyimpanan, jaringan, dan debugging USB"),
                toggle(LauncherSettings.SHOW_NOW, "Kartu Sedang Diputar", "Sampul, judul, dan kontrol saat ada yang diputar"),
                toggle(LauncherSettings.SHOW_SOCCER, "Kartu sepak bola", "Klasemen liga pilihanmu"),
                choice(LauncherSettings.SOCCER_LEAGUE, "Liga sepak bola", "Klasemen liga mana yang ditampilkan",
                        leagueIds(), leagueNames()),
                teamRow(),
                choice(LauncherSettings.WALL_DIM, "Kegelapan wallpaper", "Seberapa gelap wallpaper di belakang kartu",
                        new int[] {0, 1, 2, 3}, new String[] {"Nonaktif", "Rendah", "Sedang", "Tinggi"}),
                row("wallpaper", LauncherSettings.WALLPAPER, "Wallpaper", "Foto harian Bing, foto bawaan, video, atau foto kamu sendiri")
                        .put("value", LauncherSettings.wallpaper(ctx))
                        .put("name", SettingsScreen.wallpaperName(ctx, LauncherSettings.wallpaper(ctx))),
                toggle(LauncherSettings.WEATHER_FX, "Efek cuaca", "Hujan, petir, dan kabut tipis, sesuai cuaca di luar")));
        String zone = LauncherSettings.zone(ctx);
        String[] z = zoneEntry(ctx, zone);
        cats.put(category("Waktu salat", "Kartu, zona, dan azan",
                toggle(LauncherSettings.SHOW_PRAYER, "Kartu salat", "Lima waktu salat hari ini di layar beranda"),
                toggle(LauncherSettings.SHOW_DAILY, "Kartu harian", "Ayat Al-Qur'an dan doa setiap hari di layar beranda"),
                row("zone", LauncherSettings.ZONE, "Kota", z != null ? z[0] + " · " + z[2] : "Waktu salat Kemenag (Aladhan)")
                        // "auto" with Auto (its text names the zone found), else the zone's label
                        .put("value", LauncherSettings.zoneAuto(ctx) ? LauncherSettings.ZONE_AUTO : zone)
                        .put("text", LauncherSettings.zoneAuto(ctx)
                                ? "Otomatis (" + (z != null ? z[2] : zone) + ")"
                                : (z != null ? z[2] : zone)),
                toggle(LauncherSettings.AZAN, "Azan", "Memutar azan dan menampilkan banner di setiap waktu salat, selama TV menyala"),
                choice(LauncherSettings.PRAYER_REMINDER, "Pengingat sebelum salat",
                        "Banner di atas aplikasi apa pun, tanpa suara, selama TV menyala",
                        new int[] {0, 5, 10, 15, 30}, new String[] {"Nonaktif", "5 mnt", "10 mnt", "15 mnt", "30 mnt"}),
                row("action", LauncherSettings.AZAN_TEST, "Putar azan sekarang", "Dengarkan di TV dan cek volumenya")
                        .put("button", "Putar").put("done", "Azan sedang diputar di TV")));
        cats.put(category("Cuaca", "Prakiraan dan kualitas udara",
                toggle(LauncherSettings.SHOW_WEATHER, "Kartu cuaca",
                        "Prakiraan dan kualitas udara hari ini di layar beranda")));
        cats.put(category("Paling sering dipakai", "Aplikasi teratas kamu minggu ini",
                choice(LauncherSettings.WEEK_START, "Minggu dimulai hari", "Dihitung sejak hari itu sampai hari ini",
                        new int[] {1, 7}, new String[] {"Senin", "Minggu"}),
                row("apps", LauncherSettings.USAGE_EXCLUDED, "Kecualikan",
                        "Tidak tampil di kartu, seperti TV Langsung (itu hanya layar HDMI dan antena)")
                        .put("value", new JSONArray(LauncherSettings.usageExcludedPresent(ctx)))));
        cats.put(category("Notifikasi", "Yang diberitahukan lonceng",
                toggle(LauncherSettings.ALERT_UPDATE, "Pembaruan SwadayaTV", "Diperiksa sekali sehari"),
                toggle(LauncherSettings.ALERT_PLAY, "Pembaruan Play Store", "Aplikasi yang menunggu pembaruan, diperiksa setiap jam"),
                toggle(LauncherSettings.ALERT_HDMI, "Perangkat HDMI baru", "Perangkat yang muncul lewat HDMI-CEC"),
                toggle(LauncherSettings.ALERT_BT, "Perangkat Bluetooth", "Terhubung atau terputus (bukan remote TV)"),
                toggle(LauncherSettings.NET_BANNER, "Status koneksi",
                        "Wi-Fi terhubung, terputus, atau tidak ada internet, di atas aplikasi apa pun"),
                toggle(LauncherSettings.ALERT_MEMORY, "Memori rendah", "Saat pemakaian RAM melewati batas di bawah ini"),
                choice(LauncherSettings.MEMORY_LEVEL, "Batas memori rendah", "Memberi tahu lagi setelah turun 5 poin di bawahnya",
                        new int[] {80, 85, 90}, new String[] {"80 %", "85 %", "90 %"})));
        cats.put(category("Overlay info", "Kecepatan, waktu aktif, dan jam di atas aplikasi",
                toggle(LauncherSettings.STATUS_BAR, "Tampilkan di atas aplikasi",
                        "Bar tipis di atas setiap aplikasi, tidak pernah di layar beranda"),
                toggle(LauncherSettings.STATUS_SPEED_SHOW, "Kecepatan jaringan",
                        "Laju unduh dan unggah saat ini"),
                choice(LauncherSettings.STATUS_SPEED_POS, "Posisi kecepatan",
                        "Ujung mana pil ini duduk — bertukar tempat dengan pil yang di sana",
                        OverlayPills.POS_VALUES, OverlayPills.POS_NAMES),
                toggle(LauncherSettings.STATUS_UPTIME_SHOW, "Waktu aktif",
                        "Sudah berapa lama TV menyala"),
                choice(LauncherSettings.STATUS_UPTIME_POS, "Posisi waktu aktif",
                        "Ujung mana pil ini duduk — bertukar tempat dengan pil yang di sana",
                        OverlayPills.POS_VALUES, OverlayPills.POS_NAMES),
                toggle(LauncherSettings.STATUS_CLOCK_SHOW, "Jam",
                        "Jam dengan detik"),
                choice(LauncherSettings.STATUS_CLOCK_POS, "Posisi jam",
                        "Ujung mana pil ini duduk — bertukar tempat dengan pil yang di sana",
                        OverlayPills.POS_VALUES, OverlayPills.POS_NAMES),
                choice(LauncherSettings.STATUS_POS, "Posisi bar", "Tepi atas atau bawah layar",
                        StatusOverlay.POS_VALUES, StatusOverlay.POS_NAMES),
                choice(LauncherSettings.STATUS_SIZE, "Ukuran teks", "Sangat kecil 10, Kecil 12, Sedang 14, Besar 18",
                        StatusOverlay.SIZE_VALUES, StatusOverlay.SIZE_NAMES),
                toggle(LauncherSettings.STATUS_BG, "Latar belakang", "Kotak gelap tembus pandang di belakang teks")));
        // Set up on the TV (press the button there); the phone can put them all back to normal,
        // in case a remapping makes the TV hard to use.
        int buttons = LauncherSettings.buttons(ctx).size();
        cats.put(category("Pemetaan tombol", "Aksi baru untuk tombol remote",
                row("action", LauncherSettings.BUTTONS, "Atur ulang semua tombol",
                        buttons == 0 ? "Belum ada yang diatur. Atur di Pengaturan SwadayaTV di TV"
                                : (buttons == 1 ? "1 tombol" : buttons + " tombol") + " dengan aksi baru: semua kembali normal")
                        .put("button", "Atur ulang").put("done", "Semua tombol kembali normal")
                        .put("ask", "Kembalikan semua tombol remote ke normal? Aksi barunya akan dihapus.")));
        cats.put(category("Lainnya", "Kompatibilitas dan aksesibilitas",
                toggle(AccessibilityKeeper.SETTING, "Jaga aksesibilitas tetap aktif",
                        "Memulihkan SwadayaTV jika TV menonaktifkannya. Matikan ini dulu untuk menonaktifkan aksesibilitas secara manual")
                        .put("value", AccessibilityKeeper.enabled(ctx)),
                dnsRow()));
        return new JSONObject().put("ok", true).put("categories", cats);
    }

    /**
     * Applies {key, value} (and "on" for the Leave out list). Returns why it was refused, or null.
     * Only keys in the schema are accepted, with a value of the row's kind.
     */
    String set(JSONObject body) throws JSONException {
        String key = body.optString("key");
        JSONObject row = find(schema(), key);
        if (row == null) return "Pengaturan tidak dikenal.";
        Object v = body.opt("value");
        switch (row.getString("type")) {
            case "toggle":
                if (!(v instanceof Boolean)) return "Harusnya aktif atau nonaktif.";
                if (AccessibilityKeeper.SETTING.equals(key)) {
                    return AccessibilityKeeper.setEnabled(ctx, (Boolean) v) ? null
                            : "Perlu WRITE_SECURE_SETTINGS dari skrip setup.";
                }
                LauncherSettings.setFlag(ctx, key, (Boolean) v);
                return null;
            case "choice": {
                if (!(v instanceof Number)) return "Harusnya angka.";
                int n = ((Number) v).intValue();
                if (DnsProviders.REMOTE_KEY.equals(key)) {
                    // Not a LauncherSettings choice: the value lives in Settings.Global.
                    if (n < 0 || n >= DnsProviders.count()) return "Bukan salah satu pilihan.";
                    // Probe before strict hostname mode (no fallback): a provider this
                    // network blocks would kill all DNS. Runs on the server thread.
                    int dnsResult = DnsProviders.applyChecked(ctx, n);
                    if (dnsResult == DnsProviders.APPLY_OK) return null;
                    if (dnsResult == DnsProviders.APPLY_PROBE_FAILED) {
                        return "DNS " + DnsProviders.NAMES[n] + " tidak bisa dijangkau dari"
                                + " jaringan TV \u2014 dibatalkan, DNS tidak berubah.";
                    }
                    return "Perlu WRITE_SECURE_SETTINGS dari skrip setup.";
                }
                JSONArray opts = row.getJSONArray("options");
                for (int i = 0; i < opts.length(); i++) {
                    if (opts.getJSONArray(i).getInt(0) == n) {
                        LauncherSettings.setChoice(ctx, key, n);
                        return null;
                    }
                }
                return "Bukan salah satu pilihan.";
            }
            case "team": {
                if (!(v instanceof String)) return "Harusnya nama tim.";
                String name = ((String) v).trim();
                if (name.isEmpty()) {
                    LauncherSettings.setSoccerTeam(ctx, "");
                    return null;
                }
                // Only a team of the league picked on the TV, stored under the snapshot's
                // exact spelling — the same rule as the TV's own team picker.
                SoccerData.League league = SoccerData.byId(
                        LauncherSettings.choice(ctx, LauncherSettings.SOCCER_LEAGUE));
                String kanonik = SoccerTeams.namaKanonik(
                        SoccerTeams.daftar(SoccerData.loadCached(ctx, league)), name);
                if (kanonik == null) return "Tim itu tidak ada di " + league.name + ".";
                LauncherSettings.setSoccerTeam(ctx, kanonik);
                return null;
            }
            case "zone":
                if (LauncherSettings.ZONE_AUTO.equals(v)) {
                    LauncherSettings.setZone(ctx, LauncherSettings.ZONE_AUTO);
                    LauncherSettings.detectZone(ctx);
                    return null;
                }
                if (!(v instanceof String) || zoneEntry(ctx, (String) v) == null) return "Zona tidak dikenal.";
                LauncherSettings.setZone(ctx, (String) v);
                return null;
            case "wallpaper": {
                JSONArray items = wallpapers().getJSONArray("items");
                for (int i = 0; i < items.length(); i++) {
                    if (items.getJSONObject(i).getString("id").equals(v)) {
                        String id = (String) v;
                        // A photo or video of your own is Pro, from the phone just as on the TV.
                        if ((Wallpapers.CUSTOM.equals(id) || id.startsWith(Wallpapers.FILE)
                                || LiveWallpapers.isOwn(id))
                                && Aktivasi.cekStatus(ctx) != Aktivasi.Status.AKTIF) {
                            return "Wallpaper " + (LiveWallpapers.isOwn(id) ? "video" : "foto")
                                    + " sendiri adalah fitur Pro: "
                                    + "aktifkan TV dulu (Pengaturan → Tentang → Aktivasi).";
                        }
                        LauncherSettings.setWallpaper(ctx, id);
                        return null;
                    }
                }
                return "Wallpaper itu tidak ada di TV.";
            }
            case "action":
                if (LauncherSettings.BUTTONS.equals(key)) LauncherSettings.resetButtons(ctx);
                else LauncherSettings.playAzanNow();
                return null;
            case "apps": {
                if (!(v instanceof String)) return "Tidak ada aplikasi yang diberikan.";
                try {
                    ctx.getPackageManager().getApplicationInfo((String) v, 0);
                } catch (PackageManager.NameNotFoundException e) {
                    return "Aplikasi tidak ada.";
                }
                LauncherSettings.setUsageExcluded(ctx, (String) v, body.optBoolean("on", true));
                return null;
            }
            default:
                return "Pengaturan tidak dikenal.";
        }
    }

    /**
     * The phone's searchable zone list: the 58 legacy cities (code = city name), then every
     * kecamatan (code = its representative adm4, "d" marks it as a district, "pos" its postal
     * codes) so the phone can find a district by name, regency/city, or postal code. "current"
     * is the zone in use, as a label.
     */
    JSONObject zones() throws JSONException {
        JSONArray out = new JSONArray();
        for (String e : ctx.getResources().getStringArray(R.array.prayer_zones)) {
            String[] z = e.split("\\|", 3);
            if (z.length == 3) out.put(new JSONObject().put("state", z[0]).put("code", z[1]).put("area", z[2]));
        }
        for (Districts.District d : WeatherPanel.districts(ctx)) {
            out.put(new JSONObject().put("state", d.province).put("code", d.id)
                    .put("area", d.name + ", " + d.regency).put("pos", d.postals).put("d", 1));
        }
        String zone = LauncherSettings.zone(ctx);
        return new JSONObject().put("ok", true)
                .put("current", WeatherPanel.zoneLabel(ctx, zone))
                .put("auto", LauncherSettings.zoneAuto(ctx)).put("zones", out);
    }

    /**
     * The phone's favorite-team list: every team of the league currently picked on the TV,
     * from the TV's cached snapshot, with the providers' crest URLs — the phone loads the
     * images themselves through the TV (RemoteApi's /api/crest), never from the providers
     * directly. No snapshot yet: a fetch starts on the TV and "pending" tells the phone to
     * ask again.
     */
    JSONObject teams() throws JSONException {
        SoccerData.League league = SoccerData.byId(LauncherSettings.choice(ctx, LauncherSettings.SOCCER_LEAGUE));
        List<SoccerTeams.Team> teams = SoccerTeams.daftar(SoccerData.loadCached(ctx, league));
        JSONArray out = new JSONArray();
        for (SoccerTeams.Team t : teams) {
            out.put(new JSONObject().put("name", t.name).put("logo", t.logo).put("rank", t.rank));
        }
        boolean pending = teams.isEmpty();
        if (pending) fetchTeams(league);
        return new JSONObject().put("ok", true).put("league", league.name)
                .put("current", LauncherSettings.soccerTeam(ctx))
                .put("pending", pending).put("teams", out);
    }

    private final AtomicBoolean teamFetching = new AtomicBoolean();

    private void fetchTeams(SoccerData.League league) {
        if (!teamFetching.compareAndSet(false, true)) return;
        new Thread(() -> {
            try {
                SoccerData.fetch(ctx, league);
            } finally {
                teamFetching.set(false);
            }
        }, "remote-teams").start();
    }

    /** {state, code, areas} for a zone code — a legacy city name or a district adm4 — or null. */
    static String[] zoneEntry(Context ctx, String code) {
        for (String e : ctx.getResources().getStringArray(R.array.prayer_zones)) {
            String[] z = e.split("\\|", 3);
            if (z.length == 3 && z[1].equals(code)) return z;
        }
        if (Districts.isAdm4(code)) {
            Districts.District d = WeatherPanel.district(ctx, code);
            if (d != null) return new String[] {d.province, d.id, d.name + ", " + d.regency};
        }
        return null;
    }

    // ---------------------------------------------------------------- wallpapers

    /**
     * Everything the TV's Wallpaper list offers, in the same order. Built-ins not downloaded yet
     * (and a Bing picture that's due) are fetched in the background; "pending" tells the phone to
     * ask again for their thumbnails.
     */
    JSONObject wallpapers() throws JSONException {
        String current = LauncherSettings.wallpaper(ctx);
        JSONArray items = new JSONArray();
        boolean pending = false;
        items.put(wallpaper(Wallpapers.NONE, "Tidak ada", "Latar gelap polos", null));
        File bing = Bing.shown(ctx);
        String cap = Bing.caption(ctx);
        items.put(wallpaper(Wallpapers.BING, "Foto harian Bing",
                bing != null && !cap.isEmpty() ? cap : "Foto baru setiap hari", bing));
        items.put(wallpaper(LiveWallpapers.AUTO, "Ikut cuaca",
                "Video berganti mengikuti cuaca dan waktu", null));
        for (Wallpapers.Photo p : Wallpapers.BUILT_IN) {
            File f = Wallpapers.file(ctx, p.id);
            if (f == null) pending = true;
            items.put(wallpaper(p.id, p.name, f != null ? p.credit : "Mengunduh…", f));
        }
        List<LiveWallpapers.Entry> katalog = LiveWallpapers.katalogCache(ctx);
        if (katalog.isEmpty()) pending = true; // fetched in the background; ask again
        for (LiveWallpapers.Entry e : katalog) {
            File tf = LiveWallpapers.thumbFile(ctx, e);
            items.put(wallpaper(LiveWallpapers.LIVE + e.id, e.title,
                    LiveWallpapers.isCached(ctx, e) ? "Video · koleksi SwadayaTV"
                            : "Video · diunduh TV saat dipilih",
                    tf != null && tf.isFile() ? tf : null));
        }
        for (File f : Wallpapers.userPictures()) {
            String name = f.getName();
            items.put(wallpaper(Wallpapers.FILE + name, SettingsScreen.baseName(name),
                    String.format(Locale.US, "Gambar kamu · %.1f MB", f.length() / 1048576.0), f));
        }
        for (File f : LiveWallpapers.userVideos()) {
            String name = f.getName();
            items.put(wallpaper(LiveWallpapers.LIVE_FILE + name, SettingsScreen.baseName(name),
                    String.format(Locale.US, "Video kamu · %.1f MB", f.length() / 1048576.0), f));
        }
        File custom = Wallpapers.custom(ctx);
        if (custom != null) items.put(wallpaper(Wallpapers.CUSTOM, "Gambar kamu", "Dikirim lewat ADB", custom));
        if (pending || Bing.due(ctx)) fetchMissing();
        String folder;
        try {
            folder = Wallpapers.folder().getCanonicalPath();
        } catch (IOException e) {
            folder = Wallpapers.folder().getPath();
        }
        return new JSONObject().put("ok", true).put("current", current).put("folder", folder)
                .put("pending", pending || fetching.get()).put("items", items);
    }

    private static JSONObject wallpaper(String id, String name, String sub, File f) throws JSONException {
        return new JSONObject().put("id", id).put("name", name).put("sub", sub)
                .put("thumb", f != null ? f.lastModified() : 0);
    }

    private void fetchMissing() {
        if (!fetching.compareAndSet(false, true)) return;
        new Thread(() -> {
            try {
                if (Bing.due(ctx)) Bing.refresh(ctx);
                for (Wallpapers.Photo p : Wallpapers.BUILT_IN) Wallpapers.fetch(ctx, p.id);
                if (LiveWallpapers.katalogCache(ctx).isEmpty()) LiveWallpapers.fetchCatalog(ctx);
                for (LiveWallpapers.Entry e : LiveWallpapers.katalogCache(ctx)) {
                    LiveWallpapers.fetchThumb(ctx, e);
                }
            } finally {
                fetching.set(false);
            }
        }, "remote-wallpapers").start();
    }

    /** A JPEG about 360 px wide, or null if that wallpaper has no picture (yet). Blocking. */
    byte[] thumb(String id) {
        File f = null;
        boolean video = false;
        if (id != null) {
            String liveId = LiveWallpapers.liveId(id);
            if (liveId != null) { // a catalogue video's picture is its hosted thumbnail
                LiveWallpapers.Entry e = LiveWallpapers.entry(LiveWallpapers.katalogCache(ctx), liveId);
                f = e != null ? LiveWallpapers.thumbFile(ctx, e) : null;
                if (f != null && !f.isFile()) f = null;
            } else if (LiveWallpapers.fileName(id) != null) { // your own video: one of its frames
                f = LiveWallpapers.file(ctx, id);
                video = f != null;
            } else {
                f = Wallpapers.file(ctx, id);
            }
        }
        if (f == null) return null;
        String key = f.getPath() + "@" + f.lastModified();
        synchronized (thumbs) {
            byte[] hit = thumbs.get(key);
            if (hit != null) return hit;
        }
        Bitmap b;
        if (video) {
            b = frameOf(f);
            if (b == null) return null;
        } else {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getPath(), o);
            if (o.outWidth <= 0) return null;
            o.inSampleSize = 1;
            while (o.outWidth / (o.inSampleSize * 2) >= THUMB_W) o.inSampleSize *= 2;
            o.inJustDecodeBounds = false;
            b = BitmapFactory.decodeFile(f.getPath(), o);
            if (b == null) return null;
        }
        if (b.getWidth() > THUMB_W) {
            Bitmap s = Bitmap.createScaledBitmap(b, THUMB_W, Math.max(1, b.getHeight() * THUMB_W / b.getWidth()), true);
            b.recycle();
            b = s;
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.JPEG, 80, out);
        b.recycle();
        byte[] jpg = out.toByteArray();
        synchronized (thumbs) {
            thumbs.put(key, jpg);
        }
        return jpg;
    }

    /** One frame from a video file, or null when it cannot be read as a video. Never throws. */
    private static Bitmap frameOf(File f) {
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(f.getPath());
            Bitmap b = r.getFrameAtTime(1_000_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
            if (b == null) b = r.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
            if (b == null) b = r.getFrameAtTime();
            return b;
        } catch (RuntimeException e) {
            return null;
        } finally {
            try {
                r.release();
            } catch (Exception ignored) { // release() declares IOException on newer platforms
            }
        }
    }

    // ---------------------------------------------------------------- helpers

    private static JSONObject find(JSONObject schema, String key) throws JSONException {
        JSONArray cats = schema.getJSONArray("categories");
        for (int c = 0; c < cats.length(); c++) {
            JSONArray rows = cats.getJSONObject(c).getJSONArray("rows");
            for (int r = 0; r < rows.length(); r++) {
                if (rows.getJSONObject(r).getString("key").equals(key)) return rows.getJSONObject(r);
            }
        }
        return null;
    }

    private static JSONObject category(String title, String sub, JSONObject... rows) throws JSONException {
        JSONArray a = new JSONArray();
        for (JSONObject r : rows) a.put(r);
        return new JSONObject().put("title", title).put("sub", sub).put("rows", a);
    }

    private static JSONObject row(String type, String key, String label, String sub) throws JSONException {
        return new JSONObject().put("type", type).put("key", key).put("label", label).put("sub", sub);
    }

    private JSONObject toggle(String key, String label, String sub) throws JSONException {
        return row("toggle", key, label, sub).put("value", LauncherSettings.flag(ctx, key));
    }

    /**
     * Private DNS as a choice row: same rendering as any choice, but the value is the
     * current Settings.Global state (DnsProviders), and {@link #set} applies it there.
     */
    private JSONObject dnsRow() throws JSONException {
        JSONArray opts = new JSONArray();
        for (int i = 0; i < DnsProviders.count(); i++) {
            opts.put(new JSONArray().put(i).put(DnsProviders.NAMES[i]));
        }
        String sub = "DNS terenkripsi (DNS-over-TLS) untuk semua aplikasi di TV";
        String spec = DnsProviders.specifier(ctx);
        if (DnsProviders.currentIndex(ctx) < 0 && spec != null && !spec.isEmpty()) {
            sub = "Sekarang memakai DNS khusus " + spec + " — memilih di sini akan menggantinya";
        }
        return row("choice", DnsProviders.REMOTE_KEY, "DNS Pribadi", sub)
                .put("value", DnsProviders.currentIndex(ctx)).put("options", opts);
    }

    private JSONObject choice(String key, String label, String sub, int[] values, String[] names) throws JSONException {
        JSONArray opts = new JSONArray();
        for (int i = 0; i < values.length; i++) opts.put(new JSONArray().put(values[i]).put(names[i]));
        return row("choice", key, label, sub).put("value", LauncherSettings.choice(ctx, key)).put("options", opts);
    }

    private static int[] leagueIds() {
        int[] ids = new int[SoccerData.LEAGUES.length];
        for (int i = 0; i < ids.length; i++) ids[i] = SoccerData.LEAGUES[i].id;
        return ids;
    }

    private static String[] leagueNames() {
        String[] names = new String[SoccerData.LEAGUES.length];
        for (int i = 0; i < names.length; i++) names[i] = SoccerData.LEAGUES[i].name;
        return names;
    }

    /** Favorite team as a "team" row: the phone opens the crest picker (see {@link #teams()}). */
    private JSONObject teamRow() throws JSONException {
        String team = LauncherSettings.soccerTeam(ctx);
        SoccerData.League league = SoccerData.byId(LauncherSettings.choice(ctx, LauncherSettings.SOCCER_LEAGUE));
        return row("team", LauncherSettings.SOCCER_TEAM, "Tim favorit",
                "Sorot tim ini di klasemen & jadwalnya")
                .put("value", team)
                .put("name", team.isEmpty() ? "Tidak ada" : team)
                .put("league", league.name);
    }
}
