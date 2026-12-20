package com.swadaya.tv;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Live wallpapers: short ambient videos looping behind home. Nothing is bundled in the APK and
 * the user never downloads a separate pack: the catalogue and the video files are hosted on the
 * app's own site (the repo's GitHub Pages, folder {@code live/}), a picked video is downloaded
 * once into the app's files dir and then played locally. Your own videos go in the same
 * Wallpapers folder as your own pictures and are Pro, like your own pictures.
 *
 * <p>Choices (stored in the same preference as photo wallpapers): {@code "live:<id>"} a
 * catalogue video, {@code "livefile:<name>"} one of your own video files, and {@link #AUTO} —
 * "Ikut cuaca": the video follows the weather the card already loaded (BMKG's WMO code) and the
 * time of day, picked by the pure {@link #pilih} so it can be unit-tested.
 */
final class LiveWallpapers {
    static final String LIVE = "live:", LIVE_FILE = "livefile:", AUTO = "liveauto";
    static final String CATALOG_URL = "https://frhnkrnwn.github.io/SwadayaTV/live/catalog.json";
    private static final String BASE = "https://frhnkrnwn.github.io/SwadayaTV/live/";

    // Catalogue tags. kondisi follows BMKG's weather words (Weather.terjemah/kind), fase the day.
    static final String CERAH = "cerah", BERAWAN = "berawan", MENDUNG = "mendung",
            HUJAN = "hujan", PETIR = "petir";
    static final String PAGI = "pagi", SIANG = "siang", SORE = "sore", MALAM = "malam";

    static final class Entry {
        final String id, title, file, thumb;
        final long size;
        final List<String> kondisi, fase;

        Entry(String id, String title, String file, String thumb, long size,
              List<String> kondisi, List<String> fase) {
            this.id = id;
            this.title = title;
            this.file = file;
            this.thumb = thumb;
            this.size = size;
            this.kondisi = kondisi;
            this.fase = fase;
        }
    }

    interface Progress {
        /** Percent downloaded (0–100), or -1 when the server didn't say how big the file is. */
        void onProgress(int percent);
    }

    private LiveWallpapers() {}

    // ---------------------------------------------------------------- choices

    static boolean isVideo(String choice) {
        return choice != null && (AUTO.equals(choice) || choice.startsWith(LIVE)
                || choice.startsWith(LIVE_FILE));
    }

    /** Your own video file: Pro, like your own pictures. */
    static boolean isOwn(String choice) {
        return choice != null && choice.startsWith(LIVE_FILE);
    }

    /** The catalogue id of a "live:&lt;id&gt;" choice, or null. */
    static String liveId(String choice) {
        return choice != null && choice.startsWith(LIVE) ? choice.substring(LIVE.length()) : null;
    }

    /** The file name of a "livefile:&lt;name&gt;" choice, or null. */
    static String fileName(String choice) {
        return choice != null && choice.startsWith(LIVE_FILE)
                ? choice.substring(LIVE_FILE.length()) : null;
    }

    // ---------------------------------------------------------------- catalogue (pure)

    /**
     * Parses catalog.json. Entries missing a usable id/file are skipped, unknown fields are
     * ignored, and a broken document yields an empty list rather than an exception: the caller
     * falls back to whatever was cached before.
     */
    static List<Entry> parseCatalog(String json) {
        List<Entry> out = new ArrayList<>();
        if (json == null) return out;
        try {
            JSONArray items = new JSONObject(json).optJSONArray("video");
            if (items == null) return out;
            for (int i = 0; i < items.length(); i++) {
                JSONObject o = items.optJSONObject(i);
                if (o == null) continue;
                String id = o.optString("id").trim();
                String file = o.optString("file").trim();
                String thumb = o.optString("thumb").trim();
                if (!safeFlatName(id) || !safeFlatName(file) || (!thumb.isEmpty() && !safeFlatName(thumb))) continue;
                String title = o.optString("judul").trim();
                out.add(new Entry(id, title.isEmpty() ? id : title, file,
                        thumb, Math.max(0, o.optLong("ukuran")),
                        tags(o.optJSONArray("kondisi")), tags(o.optJSONArray("fase"))));
            }
        } catch (Exception e) {
            return new ArrayList<>();
        }
        return out;
    }

    private static List<String> tags(JSONArray a) {
        List<String> out = new ArrayList<>();
        if (a != null) for (int i = 0; i < a.length(); i++) {
            String t = a.optString(i).trim().toLowerCase(Locale.ROOT);
            if (!t.isEmpty() && !out.contains(t)) out.add(t);
        }
        return out;
    }

    static Entry entry(List<Entry> catalog, String id) {
        if (id != null) for (Entry e : catalog) if (e.id.equals(id)) return e;
        return null;
    }

    // ---------------------------------------------------------------- auto pick (pure)

    /**
     * The kondisi tag for BMKG's WMO weather code (the one Weather.Now carries), or null when
     * the code says nothing usable (-1: no reading) — the caller then picks by fase alone.
     * Mirrors Weather.rainEffect/thunder: 95–99 storm, the rain codes, fog and overcast are
     * "mendung", 2 is "berawan", 0–1 "cerah".
     */
    static String kondisiUntukKode(int wmo) {
        switch (wmo) {
            case 95: case 96: case 99:
                return PETIR;
            case 51: case 53: case 55: case 56: case 57: // drizzle
            case 61: case 63: case 65: case 66: case 67: // rain
            case 80: case 81: case 82:                   // showers
                return HUJAN;
            case 45: case 48: // fog
            case 3:           // overcast
                return MENDUNG;
            case 2:
                return BERAWAN;
            case 0: case 1:
                return CERAH;
            default:
                return null;
        }
    }

    /** The fase tag for an hour of the day (0–23). */
    static String faseUntukJam(int jam) {
        if (jam >= 5 && jam < 11) return PAGI;
        if (jam >= 11 && jam < 15) return SIANG;
        if (jam >= 15 && jam < 18) return SORE;
        return MALAM;
    }

    /** The fase that follows this one, in order (for prefetching the next video). */
    static String faseBerikut(String fase) {
        if (PAGI.equals(fase)) return SIANG;
        if (SIANG.equals(fase)) return SORE;
        if (SORE.equals(fase)) return MALAM;
        return PAGI;
    }

    /**
     * The auto mode's pick: an entry tagged with both the kondisi and the fase. With no kondisi
     * (no weather yet, or a stale reading) the fase alone decides; with no entry for the kondisi
     * either, the fase alone is tried before giving up (null: keep whatever is on screen).
     * {@code benih} (the day number) rotates fairly when several entries match.
     */
    static Entry pilih(List<Entry> katalog, String kondisi, String fase, int benih) {
        List<Entry> cocok = saring(katalog, kondisi, fase);
        if (cocok.isEmpty() && kondisi != null) cocok = saring(katalog, null, fase);
        if (cocok.isEmpty()) return null;
        return cocok.get(Math.floorMod(benih, cocok.size()));
    }

    private static List<Entry> saring(List<Entry> katalog, String kondisi, String fase) {
        List<Entry> out = new ArrayList<>();
        if (katalog != null) for (Entry e : katalog) {
            if ((kondisi == null || e.kondisi.contains(kondisi)) && e.fase.contains(fase)) out.add(e);
        }
        return out;
    }

    // ---------------------------------------------------------------- files

    static File dir(Context ctx) {
        return new File(ctx.getFilesDir(), "livewallpapers");
    }

    static File catalogFile(Context ctx) {
        return new File(dir(ctx), "catalog.json");
    }

    static File videoFile(Context ctx, Entry e) {
        return new File(dir(ctx), e.file);
    }

    static File thumbFile(Context ctx, Entry e) {
        return e.thumb.isEmpty() ? null : new File(dir(ctx), e.thumb);
    }

    /** Downloaded and complete (the .tmp download pattern means a partial file never counts). */
    static boolean isCached(Context ctx, Entry e) {
        File f = videoFile(ctx, e);
        return f.isFile() && f.length() > 0 && (e.size <= 0 || f.length() == e.size);
    }

    /** The catalogue as last downloaded (empty when never fetched). */
    static List<Entry> katalogCache(Context ctx) {
        File f = catalogFile(ctx);
        if (!f.isFile()) return new ArrayList<>();
        try (InputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            for (int n; (n = in.read(b)) > 0; ) buf.write(b, 0, n);
            return parseCatalog(buf.toString(StandardCharsets.UTF_8.name()));
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    /** A choice this class knows: a catalogue video whose id is in the cached catalogue. */
    static boolean dikenal(Context ctx, String choice) {
        String id = liveId(choice);
        return id != null && entry(katalogCache(ctx), id) != null;
    }

    /** The video file for a choice, or null (not downloaded yet, or no such file). */
    static File file(Context ctx, String choice) {
        String id = liveId(choice);
        if (id != null) {
            Entry e = entry(katalogCache(ctx), id);
            return e != null && isCached(ctx, e) ? videoFile(ctx, e) : null;
        }
        String name = fileName(choice);
        if (name != null) {
            if (!safeFlatName(name)) return null;
            File f = new File(Wallpapers.folder(), name);
            return f.isFile() ? f : null;
        }
        return null;
    }

    /** True for a single path segment with no slashes or dot-directory traversal. */
    static boolean safeFlatName(String name) {
        if (name == null || name.isEmpty()) return false;
        if (name.equals(".") || name.equals("..")) return false;
        return name.indexOf('/') < 0 && name.indexOf('\\') < 0 && name.indexOf('\0') < 0;
    }

    /** Your own videos in the Wallpapers folder, A–Z. */
    static List<File> userVideos() {
        File dir = Wallpapers.folder();
        List<File> out = new ArrayList<>();
        File[] files = dir.listFiles();
        if (files != null) for (File f : files) {
            String n = f.getName().toLowerCase(Locale.ROOT);
            if (f.isFile() && !n.startsWith(".") && (n.endsWith(".mp4") || n.endsWith(".webm"))) {
                out.add(f);
            }
        }
        out.sort((a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        return out;
    }

    static String videoUrl(Entry e) {
        return BASE + e.file;
    }

    static String thumbUrl(Entry e) {
        return BASE + e.thumb;
    }

    // ---------------------------------------------------------------- downloads (blocking)

    /** Downloads the catalogue into the cache. Returns true when a usable copy landed. */
    static synchronized boolean fetchCatalog(Context ctx) {
        File out = catalogFile(ctx);
        File dir = out.getParentFile();
        if (dir != null && !dir.isDirectory() && !dir.mkdirs()) return false;
        File tmp = new File(out.getPath() + ".tmp");
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(CATALOG_URL).openConnection();
            c.setConnectTimeout(20_000);
            c.setReadTimeout(20_000);
            c.setRequestProperty("User-Agent", Wallpapers.UA);
            if (c.getResponseCode() != 200) return false;
            try (InputStream in = c.getInputStream(); OutputStream os = new FileOutputStream(tmp)) {
                byte[] buf = new byte[8192];
                long total = 0;
                for (int n; (n = in.read(buf)) > 0; ) {
                    os.write(buf, 0, n);
                    total += n;
                    if (total > 512 * 1024) return false; // a catalogue is a few KB, never this
                }
            }
            // Only a catalogue that parses replaces the cached one.
            String json;
            try (InputStream in = new FileInputStream(tmp)) {
                ByteArrayOutputStream buf = new ByteArrayOutputStream();
                byte[] b = new byte[8192];
                for (int n; (n = in.read(b)) > 0; ) buf.write(b, 0, n);
                json = buf.toString(StandardCharsets.UTF_8.name());
            }
            if (parseCatalog(json).isEmpty()) return false;
            return tmp.renameTo(out);
        } catch (Exception e) {
            android.util.Log.w("TvHome", "catalog download failed", e);
            return false;
        } finally {
            if (c != null) c.disconnect();
            if (tmp.isFile()) tmp.delete();
        }
    }

    /** Downloads a catalogue video into the cache, reporting progress. Blocking. */
    static synchronized boolean downloadVideo(Context ctx, Entry e, Progress progress) {
        if (isCached(ctx, e)) return true;
        File out = videoFile(ctx, e);
        File dir = out.getParentFile();
        if (dir != null && !dir.isDirectory() && !dir.mkdirs()) return false;
        File tmp = new File(out.getPath() + ".tmp");
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(videoUrl(e)).openConnection();
            c.setConnectTimeout(20_000);
            c.setReadTimeout(60_000);
            c.setRequestProperty("User-Agent", Wallpapers.UA);
            if (c.getResponseCode() != 200) return false;
            long total = c.getContentLengthLong();
            try (InputStream in = c.getInputStream(); OutputStream os = new FileOutputStream(tmp)) {
                byte[] buf = new byte[32 * 1024];
                long done = 0;
                int last = -2;
                for (int n; (n = in.read(buf)) > 0; ) {
                    os.write(buf, 0, n);
                    done += n;
                    if (progress != null) {
                        int pct = total > 0 ? (int) (done * 100 / total) : -1;
                        if (pct != last) {
                            last = pct;
                            progress.onProgress(pct);
                        }
                    }
                }
            }
            if (e.size > 0 && tmp.length() != e.size) return false; // cut off: not a video yet
            return tmp.renameTo(out);
        } catch (Exception e2) {
            android.util.Log.w("TvHome", "video download failed: " + e.file, e2);
            return false;
        } finally {
            if (c != null) c.disconnect();
            if (tmp.isFile()) tmp.delete();
        }
    }

    /** Downloads an entry's thumbnail (a plain picture: Wallpapers.download checks the type). */
    static boolean fetchThumb(Context ctx, Entry e) {
        File out = thumbFile(ctx, e);
        return out != null && (out.isFile() || Wallpapers.download(thumbUrl(e), out));
    }
}
