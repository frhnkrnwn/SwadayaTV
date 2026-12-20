package com.swadaya.tv;

import android.app.Activity;
import android.content.Context;
import android.util.Log;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Data bola SwadayaTV: klasemen, hasil, dan jadwal (termasuk skor langsung).
 * Hasil/jadwal dari snapshot yang diambil berkala oleh GitHub Action lalu disimpan sebagai JSON
 * di repo (kunci API tidak ada di aplikasi); klasemen liga ESPN diambil langsung dari ESPN
 * (lihat timpaKlasemenEspn) karena jadwal snapshot tidak selalu jalan. Hasil terakhir yang
 * berhasil disimpan sebagai cache supaya tetap tampil saat luring.
 */
final class SoccerData {
    private static final String TAG = "SoccerData";
    private static final String PREFS = "soccer_cache";
    /** Pool terbatas untuk semua unduhan data/skor/crest bola agar tidak membuat thread baru tak terbatas. */
    static final ExecutorService EXEC = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "soccer-net");
        t.setDaemon(true);
        return t;
    });
    /** Snapshot publik (tanpa kunci API) yang diperbarui otomatis oleh .github/workflows/sync-football.yml */
    private static final String DATA_BASE =
            "https://raw.githubusercontent.com/frhnkrnwn/SwadayaTV/main/data/football/";
    private static final String UA = "Mozilla/5.0 (Linux; Android TV) SwadayaTV/3.7";
    /** Cache dianggap segar selama 1 menit (sinkron dengan jadwal sinkronisasi server);
     *  setelah itu diambil ulang di latar. */
    private static final long CACHE_TTL_MS = 60L * 1000L;

    private SoccerData() {}

    static final class League {
        final int id;          // id liga (kunci pilihan tersimpan; nama berkas data = code)
        final String name;
        final String code;
        /** Slug scoreboard ESPN untuk polling skor live; "" = tidak ada (fallback data sinkron). */
        final String espn;

        League(int id, String name, String code, String espn) {
            this.id = id;
            this.name = name;
            this.code = code;
            this.espn = espn;
        }
    }

    static final class Result {
        SoccerParse.Data data;   // null bila semua sumber gagal
        String error = "";       // ringkasan galat per sumber, untuk ditampilkan
    }

    interface Callback {
        void onDone(League league, Result result);
    }

    static final League[] LEAGUES = {
        new League(47, "Premier League", "EPL", "eng.1"),
        new League(87, "LaLiga", "LL", "esp.1"),
        new League(55, "Serie A", "SA", "ita.1"),
        new League(54, "Bundesliga", "BL", "ger.1"),
        new League(53, "Ligue 1", "L1", "fra.1"),
        // Liga 1 sumber datanya ileague.id; ESPN tidak menyediakan musim berjalannya,
        // jadi liga ini tanpa polling live (tetap data sinkron 1 menit).
        new League(8983, "Liga 1 Indonesia", "IDN", ""),
        new League(42, "Champions League", "UCL", "uefa.champions")
    };

    static League[] getLeagues() { return LEAGUES; }

    /** Liga dengan id ini, atau liga pertama bila id-nya tidak dikenal. */
    static League byId(int id) {
        for (League l : LEAGUES) if (l.id == id) return l;
        return LEAGUES[0];
    }

    // ---- cache ----

    private static String kunci(League l) { return "v2_league_" + l.id; }

    /** Data ini masih dalam masa segar (TTL cache)? */
    static boolean segar(SoccerParse.Data d) {
        return d != null && d.fetchedAt > 0
                && (System.currentTimeMillis() - d.fetchedAt) < CACHE_TTL_MS;
    }

    static SoccerParse.Data loadCached(Context ctx, League l) {
        if (ctx == null) return null;
        String json = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(kunci(l), null);
        return SoccerParse.fromJson(json);
    }

    static void saveCache(Context ctx, League l, SoccerParse.Data d) {
        if (ctx == null || d == null) return;
        String json = SoccerParse.toJson(d);
        if (json == null) return;
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(kunci(l), json).apply();
    }

    // ---- jaringan ----

    /** GET sederhana. Mengembalikan isi, atau null dan mengisi err bila gagal. */
    private static String get(String url, StringBuilder err, String label) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(12000);
            conn.setReadTimeout(15000);
            conn.setRequestProperty("User-Agent", UA);
            conn.setRequestProperty("Accept", "application/json");
            int kode = conn.getResponseCode();
            if (kode != 200) {
                tambahGalat(err, label + " HTTP " + kode);
                return null;
            }
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), "UTF-8"))) {
                char[] buf = new char[8192];
                int n;
                while ((n = br.read(buf)) > 0) {
                    sb.append(buf, 0, n);
                    if (sb.length() > 8_000_000) break; // pengaman memori
                }
            }
            return sb.toString();
        } catch (Exception e) {
            Log.w(TAG, label + " gagal: " + e);
            tambahGalat(err, label + " " + e.getClass().getSimpleName());
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static void tambahGalat(StringBuilder err, String s) {
        if (err.length() > 0) err.append("; ");
        err.append(s);
    }

    // ---- skor live (polling scoreboard ESPN selama laga favorit berjalan) ----

    /** Endpoint scoreboard yang sama dengan yang dipakai scripts/sync-football.py. */
    private static final String SCOREBOARD_BASE =
            "https://site.api.espn.com/apis/site/v2/sports/soccer/";

    /** Liga ini bisa dipolling live dari scoreboard ESPN? (Liga 1 tidak: sumbernya ileague.id.) */
    static boolean bisaPollingLive(League l) {
        return l != null && l.espn != null && !l.espn.isEmpty();
    }

    private static String tanggalEspn(long ms) {
        SimpleDateFormat f = new SimpleDateFormat("yyyyMMdd", Locale.US);
        f.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
        return f.format(new Date(ms));
    }

    /** Ambil papan skor ESPN untuk tanggal-tanggal jangkar (epoch ms) lalu parse
     *  semuanya ke satu Data sementara dengan parser ESPN yang sudah ada. */
    private static SoccerParse.Data ambilPapan(League l, long... jangkar) {
        SoccerParse.Data tmp = new SoccerParse.Data();
        StringBuilder err = new StringBuilder();
        for (long h : jangkar) {
            String json = get(SCOREBOARD_BASE + l.espn + "/scoreboard?dates="
                    + tanggalEspn(h) + "&limit=200", err, l.name + " live");
            if (json == null) continue;
            try {
                SoccerParse.parseEspnScoreboard(json, tmp);
            } catch (Exception e) {
                Log.w(TAG, "parse papan live " + l.code + " gagal: " + e);
            }
        }
        return tmp.matches.isEmpty() ? null : tmp;
    }

    /**
     * Ambil papan skor ESPN untuk hari kick-off laga target (dan sehari sebelumnya,
     * karena ESPN mengelompokkan pertandingan menurut tanggal AS). Blok; panggil
     * dari thread latar. Null bila liga tidak ter-cover, gagal ambil, atau tidak
     * ada laga yang terbaca — pemanggil cukup diam dan mencoba lagi di siklus
     * berikutnya.
     */
    static SoccerParse.Data ambilPapanLive(League l, SoccerParse.Match target) {
        if (!bisaPollingLive(l) || target == null || target.utcTime <= 0) return null;
        return ambilPapan(l, target.utcTime, target.utcTime - 24L * 3600_000L);
    }

    /**
     * Papan skor ESPN satu liga untuk kemarin, hari ini, dan besok (tanggal UTC;
     * rentang tiga hari menutup laga yang baru selesai, sedang berjalan, dan yang
     * akan berjalan di dataset tampil). Dipakai penyegaran berkala 1 menit untuk
     * menggabungkan SEMUA laga di papan — bukan cuma laga tim favorit. Blok;
     * panggil dari thread latar. Null bila liga tidak ter-cover (Liga 1) atau
     * tidak ada laga yang terbaca.
     */
    static SoccerParse.Data ambilPapanLiga(League l, long sekarang) {
        if (!bisaPollingLive(l)) return null;
        long hari = 24L * 3600_000L;
        return ambilPapan(l, sekarang - hari, sekarang, sekarang + hari);
    }

    /** Endpoint klasemen ESPN: sumber yang sama dengan papan skor live. */
    private static final String STANDINGS_BASE =
            "https://site.api.espn.com/apis/v2/sports/soccer/";

    /** Total laga yang sudah dimainkan satu tabel (penjaga kesegaran klasemen). */
    private static int totalMain(java.util.List<SoccerParse.Row> tabel) {
        int total = 0;
        if (tabel != null) for (SoccerParse.Row r : tabel) total += r.played;
        return total;
    }

    /**
     * Timpa klasemen snapshot server dengan klasemen langsung dari ESPN.
     * Jadwal sync GitHub Actions sering bolong berjam-jam, jadi file server bisa
     * membeku di tabel sebelum laga terakhir (kejadian 5 Des 2026: klasemen EPL
     * basi ±31 jam padahal skor live benar). Klasemen ESPN tanpa kunci dan
     * mutakhir, jadi untuk liga yang ter-cover ESPN tabelnya selalu diambil
     * langsung; snapshot server tetap jadi cadangan bila ESPN gagal/diragukan.
     * Penjaga: tabel langsung hanya dipakai bila tidak kosong DAN total laga
     * yang dimainkan tidak lebih sedikit dari snapshot (melindungi dari ESPN
     * yang sesekali menyajikan musim lama/kosong). Blok; thread latar.
     */
    private static void timpaKlasemenEspn(League l, SoccerParse.Data d) {
        if (!bisaPollingLive(l) || d == null) return;
        StringBuilder err = new StringBuilder();
        String json = get(STANDINGS_BASE + l.espn + "/standings", err, l.name + " klasemen");
        if (json == null) {
            Log.w(TAG, "klasemen ESPN " + l.code + " gagal, pakai snapshot: " + err);
            return;
        }
        try {
            SoccerParse.Data langsung = new SoccerParse.Data();
            SoccerParse.parseEspnStandings(json, langsung);
            if (langsung.table.isEmpty()) {
                Log.w(TAG, "klasemen ESPN " + l.code + " kosong, pakai snapshot");
                return;
            }
            if (totalMain(langsung.table) < totalMain(d.table)) {
                Log.w(TAG, "klasemen ESPN " + l.code + " lebih basi dari snapshot, pakai snapshot");
                return;
            }
            d.table = langsung.table;
            if (!langsung.season.isEmpty()) d.season = langsung.season;
        } catch (Exception e) {
            Log.w(TAG, "parse klasemen ESPN " + l.code + " gagal, pakai snapshot: " + e);
        }
    }

    /** Ambil data (blok; panggil dari thread latar). Dibaca dari snapshot yang dibuat GitHub Action. */
    static Result fetch(Context ctx, League l) {
        Result r = new Result();
        StringBuilder err = new StringBuilder();
        String json = get(DATA_BASE + l.code + ".json", err, l.name);
        SoccerParse.Data d = SoccerParse.fromJson(json);
        if (d == null || d.isEmpty()) {
            boolean tidakAda = err.indexOf("HTTP 404") >= 0;
            r.error = tidakAda ? "Data " + l.name + " belum tersedia dari server."
                    : (err.length() > 0 ? err.toString() : "data kosong");
            return r;
        }
        // Klasemen: utamakan ESPN langsung, snapshot server hanya cadangan
        // (jadwal sync server tidak bisa diandalkan — lihat timpaKlasemenEspn).
        timpaKlasemenEspn(l, d);
        // Stempel waktu unduh di perangkat ini, bukan waktu snapshot dibuat di server:
        // TTL cache dan label "data terakhir" harus mengacu ke kapan TV terakhir berhasil
        // mengambil data, kalau tidak cache selalu dianggap basi dan labelnya menyesatkan.
        d.fetchedAt = System.currentTimeMillis();
        if (ctx != null) {
            saveCache(ctx, l, d);
        }
        r.data = d;
        return r;
    }

    /** Ambil di thread latar, hasil dikirim ke UI thread Activity.
     *  Strategi: tampilkan cache (jika ada) segera; fetch jaringan hanya jika cache
     *  kosong atau lebih tua dari CACHE_TTL_MS. Saat offline, pakai cache terakhir. */
    static void fetchAsync(final Activity act, final League l, final Callback cb) {
        fetchAsync(act, l, cb, false);
    }

    /** Seperti {@link #fetchAsync(Activity, League, Callback)}; {@code paksa} melewati TTL
     *  cache (muat ulang manual dari kartu di beranda). */
    static void fetchAsync(final Activity act, final League l, final Callback cb, final boolean paksa) {
        if (act == null || l == null || cb == null || act.isFinishing() || act.isDestroyed()) return;
        final Context appCtx = act.getApplicationContext();
        EXEC.execute(() -> {
            SoccerParse.Data cached = loadCached(appCtx, l);
            boolean cacheFresh = segar(cached);

            if (cacheFresh && !paksa) {
                Result r = new Result();
                r.data = cached;
                if (act.isFinishing() || act.isDestroyed()) return;
                act.runOnUiThread(() -> { if (!act.isFinishing() && !act.isDestroyed()) cb.onDone(l, r); });
                return;
            }

            // Cache kosong/stale (atau diminta paksa): coba jaringan.
            final Result r = fetch(appCtx, l);
            if (r.data == null && cached != null) {
                // Offline / gagal: pakai cache terakhir, tandai offline. Galat aslinya
                // (kode HTTP / pengecualian) dicatat di log supaya bisa didiagnosis;
                // label di kartu tetap ringkas seperti sebelumnya.
                Log.w(TAG, "fetch " + l.code + " gagal, pakai cache: " + r.error);
                Result fallback = new Result();
                fallback.data = cached;
                fallback.error = "Offline \u2014 data terakhir";
                if (act.isFinishing() || act.isDestroyed()) return;
                act.runOnUiThread(() -> { if (!act.isFinishing() && !act.isDestroyed()) cb.onDone(l, fallback); });
                return;
            }
            if (act.isFinishing() || act.isDestroyed()) return;
            act.runOnUiThread(() -> { if (!act.isFinishing() && !act.isDestroyed()) cb.onDone(l, r); });
        });
    }

    // ---- format tampilan ----

    private static final Locale ID = new Locale("id", "ID");

    static String jam(long utcMs) {
        if (utcMs <= 0) return "--:--";
        return new SimpleDateFormat("HH:mm", ID).format(new Date(utcMs));
    }

    static String tanggalSingkat(long utcMs) {
        if (utcMs <= 0) return "Tanggal belum pasti";
        return new SimpleDateFormat("EEEE, d MMMM", ID).format(new Date(utcMs));
    }

    /** Kunci hari lokal untuk mengelompokkan laga per tanggal. */
    static String kunciHari(long utcMs) {
        if (utcMs <= 0) return "?";
        return new SimpleDateFormat("yyyyMMdd", Locale.US).format(new Date(utcMs));
    }

    static String jamPerbarui(long ms) {
        if (ms <= 0) return "-";
        return new SimpleDateFormat("HH:mm", ID).format(new Date(ms));
    }

    /** "Minggu, 1 Nov · 01:00 WIB" — hari, tanggal, dan jam kick-off di zona waktu perangkat. */
    static String tanggalJam(long utcMs) {
        if (utcMs <= 0) return "Tanggal belum pasti";
        String s = new SimpleDateFormat("EEEE, d MMM · HH:mm", ID).format(new Date(utcMs));
        TimeZone tz = TimeZone.getDefault();
        String id = tz.getID();
        String zona;
        if ("Asia/Jakarta".equals(id) || "Asia/Pontianak".equals(id)) zona = "WIB";
        else if ("Asia/Makassar".equals(id) || "Asia/Ujung_Pandang".equals(id)) zona = "WITA";
        else if ("Asia/Jayapura".equals(id)) zona = "WIT";
        else zona = tz.getDisplayName(false, TimeZone.SHORT, ID);
        return zona == null || zona.isEmpty() ? s : s + " " + zona;
    }

    /** "Min 8 Nov 03:45" — ringkas untuk baris jadwal berikutnya. */
    static String hariJamSingkat(long utcMs) {
        if (utcMs <= 0) return "Tanggal belum pasti";
        return new SimpleDateFormat("EEE d MMM HH:mm", ID).format(new Date(utcMs));
    }
}
