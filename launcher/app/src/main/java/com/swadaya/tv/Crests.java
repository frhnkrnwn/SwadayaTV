package com.swadaya.tv;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;

/**
 * Logo (crest) klub dari URL penyedia data, dengan cache di disk yang dipakai bersama
 * kartu bola dan pemilih tim favorit: berkas {@code crest-<hash>.png} di cacheDir.
 * Unduhan hanya terjadi sekali per logo; sesudah itu dibaca dari disk.
 */
final class Crests {
    private Crests() {}

    private static final int[] WARNA_LENCANA = {0xFF7A1F1F, 0xFF1F4D7A, 0xFF1F7A4D, 0xFF6B4E12, 0xFF4A2A6B, 0xFF14586B};

    /** Host yang memang menyajikan logo di data bola (kolom lg/badge data/football). */
    private static final String[] HOST_LOGO = {
            "a.espncdn.com", "crests.football-data.org", "r2.thesportsdb.com",
            "images.fotmob.com", "assets.ileague.id"};

    /**
     * URL logo sah untuk diambilkan TV bagi remote HP hanya bila https dan host-nya persis
     * salah satu penyedia data bola di atas — di luar itu ditolak, supaya endpoint logo di
     * RemoteApi tidak menjadi proksi terbuka ke alamat mana pun.
     */
    static boolean urlLogoSah(String url) {
        if (url == null || url.isEmpty()) return false;
        try {
            URL u = new URL(url);
            if (!"https".equals(u.getProtocol())) return false;
            String host = u.getHost();
            if (host == null || host.isEmpty()) return false;
            host = host.toLowerCase(Locale.ROOT);
            for (String h : HOST_LOGO) if (h.equals(host)) return true;
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    /** Berkas cache untuk satu URL logo (nama sama seperti yang selalu dipakai kartu bola). */
    static File berkasCache(Context ctx, String url) {
        int h = url == null ? 0 : (url.hashCode() == Integer.MIN_VALUE ? 0 : Math.abs(url.hashCode()));
        return new File(ctx.getCacheDir(), "crest-" + h + ".png");
    }

    /**
     * Bitmap logo: dari cache disk bila ada, kalau tidak diunduh lalu disimpan ke cache.
     * Null bila gagal (pemanggil menampilkan lencana huruf awal). BLOKIR — panggil dari
     * thread latar, jangan dari UI thread.
     */
    static Bitmap ambil(Context ctx, String url) {
        if (!urlLogoSah(url)) return null;
        File cache = berkasCache(ctx, url);
        if (cache.isFile()) {
            Bitmap b = BitmapFactory.decodeFile(cache.getPath());
            if (b != null) return b;
        }
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(8000);
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android TV) SwadayaTV");
            if (conn.getResponseCode() != 200) return null;
            byte[] bytes;
            try (InputStream in = conn.getInputStream();
                 ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) {
                    bos.write(buf, 0, n);
                    if (bos.size() > 1_000_000) return null; // crest kecil; pengaman saja
                }
                bytes = bos.toByteArray();
            }
            Bitmap bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
            if (bmp != null) {
                File tmp = File.createTempFile("crest-", ".tmp", ctx.getCacheDir());
                try (FileOutputStream out = new FileOutputStream(tmp)) {
                    out.write(bytes);
                }
                if (!tmp.renameTo(cache)) {
                    //noinspection ResultOfMethodCallIgnored
                    tmp.delete();
                }
            }
            return bmp;
        } catch (Exception e) {
            return null; // lencana huruf awal tetap tampil
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** "AS Roma" → "AR", "Chelsea" → "C", "Manchester United" → "MU". */
    static String inisial(String nama) {
        if (nama == null) return "?";
        String[] kata = nama.trim().split("\\s+");
        StringBuilder sb = new StringBuilder();
        for (String k : kata) {
            if (k.isEmpty()) continue;
            sb.append(Character.toUpperCase(k.charAt(0)));
            if (sb.length() >= 2) break;
        }
        return sb.length() == 0 ? "?" : sb.toString();
    }

    /** Warna lencana huruf awal untuk satu nama tim (stabil per nama). */
    static int warna(String nama) {
        int h = (nama == null ? "" : nama).hashCode();
        int idx = (h == Integer.MIN_VALUE ? 0 : Math.abs(h)) % WARNA_LENCANA.length;
        return WARNA_LENCANA[idx];
    }

    /** Lencana lingkaran berisi huruf awal tim, sebagai bitmap (pengganti logo yang gagal). */
    static Bitmap lencana(String nama, int px) {
        Bitmap b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(warna(nama));
        c.drawCircle(px / 2f, px / 2f, px / 2f, p);
        p.setColor(0xFFFFFFFF);
        p.setTextAlign(Paint.Align.CENTER);
        p.setFakeBoldText(true);
        p.setTextSize(px * 0.42f);
        Paint.FontMetrics fm = p.getFontMetrics();
        c.drawText(inisial(nama), px / 2f, px / 2f - (fm.ascent + fm.descent) / 2f, p);
        return b;
    }
}
