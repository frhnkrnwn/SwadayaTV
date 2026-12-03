package com.swadaya.tv;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

/**
 * Kartu Sepak bola: pertandingan tim favorit (crest, kandang/tandang, hitung mundur,
 * form, hasil terakhir, jadwal berikutnya) di atas klasemen mini (# / TIM / M / POIN)
 * dengan baris tim favorit ter-highlight di posisinya yang sebenarnya.
 */
final class SoccerPanel {
    private static final int TEXT = 0xFFFFFFFF, DIM = 0x8CFFFFFF, GOLD = 0xFFFFC857;
    private static final int HIJAU = 0xFF2F9E44, ABU = 0xFF868E96, MERAH = 0xFFE03131;

    private final Context ctx;
    private final LinearLayout root;
    private final float dp;
    private SoccerData.League league;
    private String crestDimuat = "";   // URL crest yang bitmap-nya sudah ada
    private Bitmap crestBitmap;

    // Skor live: polling scoreboard ESPN tiap 30 detik, hanya selama laga favorit
    // berada di jendela live (SoccerParse.lagaLive). Di luar itu tidak ada polling.
    private static final long LIVE_POLL_MS = 30_000L;
    // Penyegaran berkala: tiap 5 menit data sinkron dimuat ulang paksa dan papan
    // skor ESPN liga yang tampil digabungkan ke semua laga (lihat tickSegar).
    private static final long REFRESH_MS = 5L * 60L * 1000L;
    private boolean segarTerjadwal = false; // timer 5 menit sedang mengantre?
    private final Handler liveHandler = new Handler(Looper.getMainLooper());
    private SoccerParse.Data dataTampil;   // dataset yang sedang dirender (target gabung live)
    private String galatTampil = "";
    private int generasi = 0;              // naik tiap muat(); membatalkan siklus poll basi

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
        generasi++;
        hentikanLive();
        hentikanSegar();
        dataTampil = null;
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
        title.setPadding(0, 0, 0, px(3));
        return title;
    }

    private void render(SoccerData.Result r) {
        dataTampil = r.data;
        galatTampil = r.error == null ? "" : r.error;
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
        jadwalkanLive();
        jadwalkanSegar();
    }

    // ---------------------------------------------------------------- skor live

    /** Jadwalkan satu siklus polling 30 detik ke depan bila laga favorit sedang
     *  di jendela live dan liganya ter-cover scoreboard ESPN. Selain itu: diam. */
    private void jadwalkanLive() {
        hentikanLive();
        if (dataTampil == null || !SoccerData.bisaPollingLive(league)) return;
        String fav = LauncherSettings.soccerTeam(ctx);
        if (SoccerParse.lagaLive(dataTampil, fav, System.currentTimeMillis()) == null) return;
        liveHandler.postDelayed(tickLive, LIVE_POLL_MS);
    }

    private void hentikanLive() {
        liveHandler.removeCallbacks(tickLive);
    }

    private final Runnable tickLive = new Runnable() {
        @Override public void run() {
            final int gen = generasi;
            final SoccerParse.Data data = dataTampil;
            final SoccerData.League liga = league;
            if (data == null || liga == null) return;
            final String fav = LauncherSettings.soccerTeam(ctx);
            final SoccerParse.Match target =
                    SoccerParse.lagaLive(data, fav, System.currentTimeMillis());
            if (target == null) return; // jendela live sudah tertutup
            new Thread(() -> {
                final SoccerParse.Data papan = SoccerData.ambilPapanLive(liga, target);
                ((Activity) ctx).runOnUiThread(() -> {
                    if (gen != generasi) return; // sudah ada muat/render yang lebih baru
                    if (papan == null) { // gagal ambil (luring dsb.): diam, coba lagi nanti
                        jadwalkanLive();
                        return;
                    }
                    boolean berubah = SoccerParse.gabungSkorLive(data, papan, target);
                    boolean selesai = target.state == SoccerParse.ST_FINISHED;
                    if (berubah) {
                        SoccerData.Result r2 = new SoccerData.Result();
                        r2.data = data;
                        r2.error = galatTampil;
                        render(r2); // render() menjadwalkan siklus berikutnya bila masih live
                        if (selesai) segarkanSetelahSelesai(data, target);
                    } else if (!selesai) {
                        jadwalkanLive();
                    }
                    // selesai tanpa perubahan (FT memang sudah dari data sinkron): berhenti.
                });
            }, "soccer-live").start();
        }
    };

    /**
     * Laga baru saja berakhir: berhenti polling (render di atas sudah tidak
     * menjadwalkan lagi) dan segarkan data sinkron sekali secara paksa. Skor akhir
     * hasil polling dipertahankan bila data sinkron belum mengejar (server baru
     * sinkron tiap 5 menit), supaya kartu tidak mundur ke keadaan sebelum laga.
     */
    private void segarkanSetelahSelesai(final SoccerParse.Data dataFt, final SoccerParse.Match target) {
        final int gen = generasi;
        SoccerData.fetchAsync((Activity) ctx, league, (l, r) -> {
            if (gen != generasi) return;
            if (r.data != null && r.data != dataFt) {
                SoccerParse.Match versiBaru = SoccerParse.cariLaga(r.data, target);
                if (versiBaru != null && versiBaru.state != SoccerParse.ST_FINISHED) {
                    SoccerParse.gabungSkorLive(r.data, dataFt, versiBaru);
                }
            }
            render(r);
        }, true);
    }

    // ---------------------------------------------------------------- penyegaran 5 menit

    /**
     * Jadwalkan penyegaran 5 menit berikutnya. Tidak menumpuk dan tidak
     * menggeser jadwal yang sudah mengantre: render ulang dari polling live
     * (tiap perubahan skor/menit laga) tidak boleh mengulur siklus ini terus-
     * menerus, jadi jadwal hanya dibuat bila belum ada yang mengantre.
     */
    private void jadwalkanSegar() {
        if (segarTerjadwal || dataTampil == null) return;
        segarTerjadwal = true;
        liveHandler.postDelayed(tickSegar, REFRESH_MS);
    }

    private void hentikanSegar() {
        segarTerjadwal = false;
        liveHandler.removeCallbacks(tickSegar);
    }

    /**
     * Satu siklus penyegaran: (a) data sinkron liga yang tampil dimuat ulang
     * paksa (lewati TTL cache) dan (b) sejajar dengan itu, papan skor ESPN liga
     * yang sama diambil di thread latar. Yang selesai terakhir menutup siklus
     * di {@link #selesaiSegar}. Liga 1 tidak punya papan ESPN — siklusnya hanya
     * (a), kesegarannya datang dari sinkronisasi server ileague.id. Laga favorit
     * yang sedang live tetap ditangani polling 30 detik di atas, tidak di sini.
     */
    private final Runnable tickSegar = new Runnable() {
        @Override public void run() {
            segarTerjadwal = false;
            final int gen = generasi;
            final SoccerData.League liga = league;
            if (liga == null || dataTampil == null) return;
            final SoccerData.Result[] hasilSync = new SoccerData.Result[1];
            final SoccerParse.Data[] hasilPapan = new SoccerParse.Data[1];
            final int[] sisa = {SoccerData.bisaPollingLive(liga) ? 2 : 1};
            final Runnable penutup = () -> selesaiSegar(gen, hasilSync[0], hasilPapan[0]);
            SoccerData.fetchAsync((Activity) ctx, liga, (l, r) -> {
                hasilSync[0] = r;
                if (--sisa[0] == 0) penutup.run();
            }, true);
            if (sisa[0] == 2) {
                new Thread(() -> {
                    final SoccerParse.Data papan =
                            SoccerData.ambilPapanLiga(liga, System.currentTimeMillis());
                    ((Activity) ctx).runOnUiThread(() -> {
                        hasilPapan[0] = papan;
                        if (--sisa[0] == 0) penutup.run();
                    });
                }, "soccer-papan").start();
            }
        }
    };

    /**
     * Tutup satu siklus penyegaran (UI thread): dataset sinkron hasil muat paksa
     * menjadi dasar baru bila berhasil (gagal/luring: dataset tampil yang lama
     * dipertahankan utuh, kartu tidak pernah dikosongkan), lalu papan ESPN
     * digabungkan ke SEMUA laga di dataset itu. Render ulang hanya bila ada
     * yang benar-benar berubah atau datasetnya berganti; siklus berikutnya
     * selalu dijadwalkan lagi lewat render() atau langsung di sini.
     */
    private void selesaiSegar(int gen, SoccerData.Result r, SoccerParse.Data papan) {
        if (gen != generasi) return; // sudah ada muat/render yang lebih baru
        SoccerParse.Data dasar = dataTampil;
        String galat = galatTampil;
        if (r != null && r.data != null) {
            dasar = r.data;
            galat = r.error == null ? "" : r.error;
        }
        boolean berubah = papan != null && SoccerParse.gabungSemua(dasar, papan);
        if (dasar != dataTampil || berubah) {
            SoccerData.Result r2 = new SoccerData.Result();
            r2.data = dasar;
            r2.error = galat;
            render(r2); // render() menjadwalkan ulang siklus berikut + polling live
        } else {
            jadwalkanSegar();
        }
    }

    // ---------------------------------------------------------------- pertandingan favorit

    private void blokPertandingan(SoccerParse.Match next, SoccerParse.Match last,
                                    SoccerParse.Data data, String fav, int maksJadwal) {
        SoccerParse.Row favRow = SoccerParse.barisFavorit(data, fav);
        boolean kandang = SoccerParse.samaTim(fav, next.home);

        LinearLayout blok = kolom();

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
            if (next.hasScore()) hitung += " \u00b7 " + next.homeScore + " - " + next.awayScore;
        } else if (next.state == SoccerParse.ST_OFF) {
            hitung = next.detail.isEmpty() ? "Ditunda" : next.detail;
        } else {
            String mundur = next.utcTime > 0 ? SoccerParse.hitungMundur(next.utcTime, System.currentTimeMillis()) : "";
            hitung = mundur.isEmpty() ? "Kick-off " + SoccerData.jam(next.utcTime)
                    : "Kick-off dalam " + mundur;
        }
        // Hitung mundur + tanggal digabung satu baris (hemat satu baris penuh demi
        // ruang klasemen; bagian tanggal diwarnai redup lewat span).
        String gabung = hitung + " \u00b7 " + SoccerData.tanggalJam(next.utcTime);
        TextView hitungV = teks(gabung, 12, GOLD, 600);
        SpannableString ss = new SpannableString(gabung);
        ss.setSpan(new ForegroundColorSpan(DIM), hitung.length(), gabung.length(),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        hitungV.setText(ss);
        hitungV.setSingleLine(true);
        hitungV.setEllipsize(TextUtils.TruncateAt.END);
        hitungV.setPadding(0, px(2), 0, 0);
        blok.addView(hitungV);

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
        t.setPadding(0, px(2), 0, 0);
        return t;
    }

    /** "FORM" + lencana M (menang, hijau) / S (seri, abu) / K (kalah, merah), kronologis. */
    private LinearLayout barisForm(List<Integer> form) {
        LinearLayout baris = baris();
        baris.setPadding(0, px(2), 0, 0);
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
        TextView inisial = teks(Crests.inisial(fav), 12, TEXT, 700);
        inisial.setGravity(Gravity.CENTER);
        inisial.setIncludeFontPadding(false);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(Crests.warna(fav));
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
            final Bitmap hasil = Crests.ambil(ctx, url); // cache disk bersama (Crests)
            if (hasil == null) return; // lencana huruf awal tetap tampil
            crestDimuat = url;
            crestBitmap = hasil;
            ((Activity) ctx).runOnUiThread(() -> {
                img.setImageBitmap(hasil);
                img.setVisibility(View.VISIBLE);
                cadangan.setVisibility(View.GONE);
            });
        }, "crest").start();
    }

    // ---------------------------------------------------------------- klasemen

    private void blokKlasemen(List<SoccerParse.Baris> baris) {
        LinearLayout blok = kolom();
        blok.setPadding(0, px(2), 0, 0);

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
                        ViewGroup.LayoutParams.MATCH_PARENT, px(8)));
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
