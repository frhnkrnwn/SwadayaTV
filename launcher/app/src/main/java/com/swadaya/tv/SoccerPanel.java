package com.swadaya.tv;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.List;

/**
 * Kartu Sepak bola: pertandingan tim favorit (crest, kandang/tandang, hitung mundur,
 * form, hasil terakhir, jadwal berikutnya) di atas klasemen mini (# / TIM / M / POIN)
 * dengan baris tim favorit ter-highlight di posisinya yang sebenarnya.
 */
final class SoccerPanel {
    private static final int TEXT = 0xFFFFFFFF, DIM = 0x8CFFFFFF, GOLD = 0xFFFFC857;
    private static final int HIJAU = 0xFF2F9E44, ABU = 0xFF868E96, MERAH = 0xFFE03131;
    private static final int[] WARNA_LENCANA = {0xFF7A1F1F, 0xFF1F4D7A, 0xFF1F7A4D, 0xFF6B4E12, 0xFF4A2A6B, 0xFF14586B};

    private final Context ctx;
    private final LinearLayout root;
    private final float dp;
    private SoccerData.League league;
    private String crestDimuat = "";   // URL crest yang bitmap-nya sudah ada
    private Bitmap crestBitmap;

    SoccerPanel(Context ctx, LinearLayout root) {
        this.ctx = ctx;
        this.root = root;
        dp = ctx.getResources().getDisplayMetrics().density;
        load();
    }

    /** Muat seperti biasa (cache segar dipakai apa adanya). */
    void load() {
        muat(false);
    }

    /** Muat ulang paksa dari jaringan (OK singkat pada kartu). */
    void refresh() {
        muat(true);
    }

    private int px(float v) {
        return Math.round(v * dp);
    }

    private void muat(boolean paksa) {
        root.removeAllViews();
        int id = LauncherSettings.choice(ctx, LauncherSettings.SOCCER_LEAGUE);
        league = SoccerData.LEAGUES[0];
        for (SoccerData.League l : SoccerData.LEAGUES) if (l.id == id) { league = l; break; }
        root.addView(judulKartu());

        TextView body = teks("Memuat\u2026", 13, TEXT, 400);
        root.addView(body);

        SoccerData.fetchAsync((Activity) ctx, league, (l, r) -> render(r), paksa);
    }

    private TextView judulKartu() {
        TextView title = teks("Sepak bola \u00b7 " + league.name, 12, DIM, 400);
        title.setPadding(0, 0, 0, px(6));
        return title;
    }

    private void render(SoccerData.Result r) {
        root.removeAllViews();
        root.addView(judulKartu());
        if (r.data == null || r.data.isEmpty()) {
            root.addView(teks(r.error == null || r.error.isEmpty() ? "Tidak ada data" : r.error, 13, TEXT, 400));
            return;
        }
        SoccerParse.Data data = r.data;
        String fav = LauncherSettings.soccerTeam(ctx);
        boolean hasFav = !fav.isEmpty() && SoccerParse.barisFavorit(data, fav) != null;

        List<SoccerParse.Baris> baris = SoccerParse.barisKlasemen(data, hasFav ? fav : "");
        boolean favDiLuar = false; // ada pemisah + baris favorit terpisah
        for (SoccerParse.Baris b : baris) if (b.pemisah) { favDiLuar = true; break; }

        if (hasFav) {
            SoccerParse.Match next = SoccerParse.lagaBerikutnya(data, fav);
            SoccerParse.Match last = SoccerParse.lagaTerakhir(data, fav);
            if (next != null) blokPertandingan(next, last, data, fav, favDiLuar ? 1 : 2);
            else if (last != null) blokTerakhir(last, data, fav);
        }
        blokKlasemen(baris);
        if (fav.isEmpty()) {
            TextView hint = teks("Atur tim favorit di Pengaturan \u2192 Beranda untuk sorotan & jadwalnya",
                    10.5f, DIM, 400);
            hint.setPadding(0, px(5), 0, 0);
            root.addView(hint);
        }
        if (r.error != null && !r.error.isEmpty()) {
            StringBuilder sb = new StringBuilder(r.error);
            if (data.fetchedAt > 0) sb.append(" \u00b7 ").append(SoccerData.jamPerbarui(data.fetchedAt));
            TextView err = teks(sb.toString(), 10.5f, DIM, 400);
            err.setPadding(0, px(5), 0, 0);
            root.addView(err);
        }
    }

    // ---------------------------------------------------------------- pertandingan favorit

    private void blokPertandingan(SoccerParse.Match next, SoccerParse.Match last,
                                    SoccerParse.Data data, String fav, int maksJadwal) {
        SoccerParse.Row favRow = SoccerParse.barisFavorit(data, fav);
        boolean kandang = SoccerParse.samaTim(fav, next.home);

        LinearLayout blok = kolom();
        blok.setPadding(0, px(1), 0, 0);

        LinearLayout barisA = baris();
        barisA.addView(lencana(fav, favRow), new LinearLayout.LayoutParams(px(32), px(32)));
        TextView judul = teks(next.home + " vs " + next.away, 14.5f, TEXT, 600);
        judul.setSingleLine(true);
        judul.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams jlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        jlp.setMarginStart(px(8));
        barisA.addView(judul, jlp);
        TextView sisi = teks(kandang ? "KANDANG" : "TANDANG", 9.5f, GOLD, 700);
        sisi.setLetterSpacing(0.06f);
        barisA.addView(sisi);
        blok.addView(barisA);

        String hitung;
        if (next.state == SoccerParse.ST_LIVE) {
            hitung = "Sedang main" + (next.detail.isEmpty() ? "" : " \u00b7 " + next.detail);
        } else if (next.state == SoccerParse.ST_OFF) {
            hitung = next.detail.isEmpty() ? "Ditunda" : next.detail;
        } else {
            String mundur = next.utcTime > 0 ? SoccerParse.hitungMundur(next.utcTime, System.currentTimeMillis()) : "";
            hitung = mundur.isEmpty() ? "Kick-off " + SoccerData.jam(next.utcTime)
                    : "Kick-off dalam " + mundur;
        }
        TextView hitungV = teks(hitung, 12, GOLD, 600);
        hitungV.setPadding(0, px(3), 0, 0);
        blok.addView(hitungV);

        TextView tanggal = teks(SoccerData.tanggalJam(next.utcTime), 11, DIM, 400);
        blok.addView(tanggal);

        List<Integer> form = SoccerParse.formTerakhir(data, fav);
        if (!form.isEmpty()) blok.addView(barisForm(form));
        if (last != null) blok.addView(barisTerakhir(last));

        for (SoccerParse.Match m : SoccerParse.lagaSetelahnya(data, fav, next, maksJadwal)) {
            boolean home = SoccerParse.samaTim(fav, m.home);
            TextView j = teks((home ? "vs " + m.away : "di " + m.home) + " \u00b7 "
                    + SoccerData.hariJamSingkat(m.utcTime), 10.5f, DIM, 400);
            j.setSingleLine(true);
            j.setEllipsize(TextUtils.TruncateAt.END);
            blok.addView(j);
        }
        root.addView(blok);
    }

    /** Musim jeda: belum ada laga berikutnya — tampilkan hasil terakhir + form saja. */
    private void blokTerakhir(SoccerParse.Match last, SoccerParse.Data data, String fav) {
        LinearLayout blok = kolom();
        blok.addView(barisTerakhir(last));
        List<Integer> form = SoccerParse.formTerakhir(data, fav);
        if (!form.isEmpty()) blok.addView(barisForm(form));
        root.addView(blok);
    }

    private TextView barisTerakhir(SoccerParse.Match last) {
        TextView t = teks("Terakhir: " + last.home + " " + last.homeScore + " - "
                + last.awayScore + " " + last.away, 11, 0xD9FFFFFF, 400);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setPadding(0, px(3), 0, 0);
        return t;
    }

    /** "FORM" + lencana M (menang, hijau) / S (seri, abu) / K (kalah, merah), kronologis. */
    private LinearLayout barisForm(List<Integer> form) {
        LinearLayout baris = baris();
        baris.setPadding(0, px(4), 0, 0);
        TextView label = teks("FORM", 9, DIM, 700);
        label.setLetterSpacing(0.06f);
        baris.addView(label);
        for (int f : form) {
            TextView b = teks(f > 0 ? "M" : f == 0 ? "S" : "K", 9, TEXT, 700);
            b.setGravity(Gravity.CENTER);
            b.setIncludeFontPadding(false);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(f > 0 ? HIJAU : f == 0 ? ABU : MERAH);
            bg.setCornerRadius(px(4));
            b.setBackground(bg);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(px(16), px(16));
            lp.setMarginStart(px(4));
            baris.addView(b, lp);
        }
        return baris;
    }

    /**
     * Crest tim favorit dari URL penyedia data (cache di disk). Bila belum termuat atau
     * gagal, tampil lencana huruf awal tim — tidak pernah kosong atau pecah.
     */
    private View lencana(String fav, SoccerParse.Row favRow) {
        FrameLayout f = new FrameLayout(ctx);
        TextView inisial = teks(inisialNama(fav), 12, TEXT, 700);
        inisial.setGravity(Gravity.CENTER);
        inisial.setIncludeFontPadding(false);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(WARNA_LENCANA[Math.abs(fav.hashCode()) % WARNA_LENCANA.length]);
        inisial.setBackground(bg);
        f.addView(inisial, new FrameLayout.LayoutParams(px(32), px(32)));

        if (favRow == null || favRow.logo == null || favRow.logo.isEmpty()) return f;
        ImageView img = new ImageView(ctx);
        img.setScaleType(ImageView.ScaleType.FIT_CENTER);
        img.setVisibility(View.GONE);
        f.addView(img, new FrameLayout.LayoutParams(px(32), px(32)));
        muatCrest(favRow.logo, img, inisial);
        return f;
    }

    private void muatCrest(final String url, final ImageView img, final TextView cadangan) {
        if (url.equals(crestDimuat) && crestBitmap != null) {
            img.setImageBitmap(crestBitmap);
            img.setVisibility(View.VISIBLE);
            cadangan.setVisibility(View.GONE);
            return;
        }
        new Thread(() -> {
            Bitmap bmp = null;
            File cache = new File(ctx.getCacheDir(), "crest-" + Math.abs(url.hashCode()) + ".png");
            if (cache.isFile()) bmp = BitmapFactory.decodeFile(cache.getPath());
            if (bmp == null) {
                HttpURLConnection conn = null;
                try {
                    conn = (HttpURLConnection) new URL(url).openConnection();
                    conn.setConnectTimeout(8000);
                    conn.setReadTimeout(8000);
                    conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android TV) SwadayaTV");
                    if (conn.getResponseCode() == 200) {
                        InputStream in = conn.getInputStream();
                        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                        byte[] buf = new byte[8192];
                        int n;
                        while ((n = in.read(buf)) > 0) {
                            bos.write(buf, 0, n);
                            if (bos.size() > 1_000_000) break; // crest kecil; pengaman saja
                        }
                        in.close();
                        byte[] bytes = bos.toByteArray();
                        bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                        if (bmp != null) {
                            FileOutputStream out = new FileOutputStream(cache);
                            out.write(bytes);
                            out.close();
                        }
                    }
                } catch (Exception e) {
                    bmp = null; // lencana huruf awal tetap tampil
                } finally {
                    if (conn != null) conn.disconnect();
                }
            }
            final Bitmap hasil = bmp;
            if (hasil == null) return;
            crestDimuat = url;
            crestBitmap = hasil;
            ((Activity) ctx).runOnUiThread(() -> {
                img.setImageBitmap(hasil);
                img.setVisibility(View.VISIBLE);
                cadangan.setVisibility(View.GONE);
            });
        }, "crest").start();
    }

    /** "AS Roma" \u2192 "AR", "Chelsea" \u2192 "C", "Manchester United" \u2192 "MU". */
    private static String inisialNama(String nama) {
        String[] kata = nama.trim().split("\\s+");
        StringBuilder sb = new StringBuilder();
        for (String k : kata) {
            if (k.isEmpty()) continue;
            sb.append(Character.toUpperCase(k.charAt(0)));
            if (sb.length() >= 2) break;
        }
        return sb.length() == 0 ? "?" : sb.toString();
    }

    // ---------------------------------------------------------------- klasemen

    private void blokKlasemen(List<SoccerParse.Baris> baris) {
        LinearLayout blok = kolom();
        blok.setPadding(0, px(5), 0, 0);

        LinearLayout head = baris();
        head.addView(sel("#", 22, 9, DIM, 700, Gravity.START));
        TextView tim = sel("TIM", 0, 9, DIM, 700, Gravity.START);
        head.addView(tim, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        head.addView(sel("M", 26, 9, DIM, 700, Gravity.END));
        head.addView(sel("POIN", 38, 9, DIM, 700, Gravity.END));
        blok.addView(head);

        for (SoccerParse.Baris b : baris) {
            if (b.pemisah) {
                TextView titik = teks("\u00b7 \u00b7 \u00b7", 10, DIM, 400);
                titik.setGravity(Gravity.CENTER);
                blok.addView(titik, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, px(10)));
                continue;
            }
            SoccerParse.Row r = b.row;
            LinearLayout rowV = baris();
            rowV.setPadding(px(4), 0, px(4), 0);
            if (b.favorit) {
                GradientDrawable bg = new GradientDrawable();
                bg.setColor(0x40FFB340); // aksen emas tembus pandang, seperti referensi
                bg.setCornerRadius(px(6));
                rowV.setBackground(bg);
            }
            rowV.addView(sel(String.valueOf(r.rank), 22, 11.5f, TEXT, 400, Gravity.START));
            TextView nama = sel(r.name, 0, 11.5f, b.favorit ? GOLD : TEXT, b.favorit ? 700 : 400, Gravity.START);
            nama.setSingleLine(true);
            nama.setEllipsize(TextUtils.TruncateAt.END);
            rowV.addView(nama, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            rowV.addView(sel(String.valueOf(r.played), 26, 11.5f, DIM, 400, Gravity.END));
            rowV.addView(sel(String.valueOf(r.points), 38, 11.5f, TEXT, 600, Gravity.END));
            blok.addView(rowV, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, px(15)));
        }
        root.addView(blok);
    }

    // ---------------------------------------------------------------- pembantu tampilan

    private LinearLayout kolom() {
        LinearLayout l = new LinearLayout(ctx);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private LinearLayout baris() {
        LinearLayout l = new LinearLayout(ctx);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    private TextView teks(String s, float ukuran, int warna, int bobot) {
        TextView t = new TextView(ctx);
        t.setText(s);
        t.setTextSize(ukuran);
        t.setTextColor(warna);
        t.setTypeface(Fonts.outfit(ctx, bobot));
        t.setIncludeFontPadding(false);
        return t;
    }

    private TextView sel(String s, int lebarDp, float ukuran, int warna, int bobot, int gravity) {
        TextView t = teks(s, ukuran, warna, bobot);
        t.setGravity(gravity);
        if (lebarDp > 0) t.setLayoutParams(new LinearLayout.LayoutParams(px(lebarDp), ViewGroup.LayoutParams.WRAP_CONTENT));
        return t;
    }
}
