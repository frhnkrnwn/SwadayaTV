package com.swadaya.tv;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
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
import java.util.Locale;

/**
 * Kartu Sepak bola: pertandingan tim favorit (crest, kandang/tandang, hitung mundur,
 * performa, hasil terakhir, jadwal berikutnya) di atas klasemen mini (# / TIM / MN / POIN)
 * dengan baris tim favorit ter-highlight di posisinya yang sebenarnya.
 *
 * <p>Hanya melakukan polling selama layar beranda sedang tampil & aktif ({@link #setVisible}),
 * sehingga tidak memakan CPU/jaringan saat menonton aplikasi lain atau saat screen saver jalan.
 */
final class SoccerPanel {
    private static final int TEXT = 0xFFFFFBF7, DIM = 0xA8FFEAD6, GOLD = 0xFFFFD166;
    private static final int MINT = 0xFF5CE6AA, MINT_BG = 0x2E38D996;
    private static final int HIJAU = 0xFF2ECC71, ABU = 0xFF748294, MERAH = 0xFFFF6B6B;

    private final Context ctx;
    private final Context appCtx;
    private final LinearLayout root;
    private final float dp;
    private SoccerData.League league;
    private String crestDimuat = "";
    private Bitmap crestBitmap;

    // Skor live: polling scoreboard ESPN tiap 30 detik, hanya selama laga favorit
    // berada di jendela live DAN beranda sedang tampil.
    private static final long LIVE_POLL_MS = 30_000L;
    // Penyegaran berkala klasemen/jadwal saat beranda aktif: tiap 5 menit.
    private static final long REFRESH_MS = 5 * 60_000L;
    private boolean segarTerjadwal = false;
    private boolean visible = true;
    private boolean compact = false;
    private final Handler liveHandler = new Handler(Looper.getMainLooper());
    private SoccerParse.Data dataTampil;
    private String galatTampil = "";
    private int generasi = 0;

    SoccerPanel(Context ctx, LinearLayout root) {
        this.ctx = ctx;
        this.appCtx = ctx.getApplicationContext();
        this.root = root;
        dp = ctx.getResources().getDisplayMetrics().density;
        this.visible = LauncherSettings.flag(ctx, LauncherSettings.SHOW_SOCCER);
        if (this.visible) load();
    }

    /** Muat seperti biasa (cache segar dipakai apa adanya). */
    void load() {
        muat(false);
    }

    /** Muat ulang paksa dari jaringan (OK singkat pada kartu). */
    void refresh() {
        muat(true);
    }

    /** Ringkas tinggi kartu saat dock berisi aplikasi agar tidak bertumpukan dengan dock. */
    void setCompact(boolean c) {
        if (compact == c) return;
        compact = c;
        if (dataTampil != null) {
            SoccerData.Result r = new SoccerData.Result();
            r.data = dataTampil;
            r.error = galatTampil;
            render(r);
        }
    }

    /** Dipanggil MainActivity saat beranda tampil/tertutup (grid, pengaturan, screen saver, aplikasi lain). */
    void setVisible(boolean v) {
        if (visible == v) return;
        visible = v;
        if (!v) {
            hentikanLive();
            hentikanSegar();
        } else if (dataTampil == null || !SoccerData.segar(dataTampil)) {
            muat(false);
        } else {
            jadwalkanLive();
            jadwalkanSegar();
        }
    }

    /** Hentikan semua timer dan abaikan callback latar saat Activity dihancurkan. */
    void stop() {
        generasi++;
        visible = false;
        hentikanLive();
        hentikanSegar();
    }

    private int px(float v) {
        return Math.round(v * dp);
    }

    private void muat(boolean paksa) {
        final int gen = ++generasi;
        hentikanLive();
        hentikanSegar();
        dataTampil = null;
        root.removeAllViews();
        int id = LauncherSettings.choice(ctx, LauncherSettings.SOCCER_LEAGUE);
        league = SoccerData.LEAGUES[0];
        for (SoccerData.League l : SoccerData.LEAGUES) if (l.id == id) { league = l; break; }
        root.addView(headerKartu(null));

        TextView body = teks("Memuat jadwal & klasemen\u2026", 12.5f, DIM, 400);
        body.setPadding(0, px(6), 0, 0);
        root.addView(body);

        if (ctx instanceof Activity) {
            SoccerData.fetchAsync((Activity) ctx, league, (l, r) -> {
                if (gen == generasi) render(r);
            }, paksa);
        }
    }

    private View headerKartu(String chipExtra) {
        LinearLayout header = baris();
        header.setPadding(0, 0, 0, px(compact ? 3 : 5));

        FrameLayout badge = new FrameLayout(ctx);
        GradientDrawable bbg = new GradientDrawable();
        bbg.setColor(MINT_BG);
        bbg.setCornerRadius(px(7));
        badge.setBackground(bbg);
        ImageView ic = new ImageView(ctx);
        ic.setImageResource(R.drawable.ic_chart);
        ic.setImageTintList(ColorStateList.valueOf(MINT));
        ic.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int pad = px(4);
        ic.setPadding(pad, pad, pad, pad);
        badge.addView(ic, new FrameLayout.LayoutParams(px(20), px(20)));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(px(20), px(20));
        blp.setMarginEnd(px(7));
        header.addView(badge, blp);

        TextView title = teks("SEPAK BOLA", 10.5f, DIM, 600);
        title.setLetterSpacing(0.08f);
        header.addView(title);

        String chipText = chipExtra != null && !chipExtra.isEmpty()
                ? chipExtra + " \u00b7 " + league.name : league.name;
        TextView ligaChip = teks(chipText, 10.5f, MINT, 600);
        ligaChip.setGravity(Gravity.END);
        ligaChip.setSingleLine(true);
        ligaChip.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        llp.setMarginStart(px(8));
        header.addView(ligaChip, llp);
        return header;
    }

    private void render(SoccerData.Result r) {
        dataTampil = r.data;
        galatTampil = r.error == null ? "" : r.error;
        root.removeAllViews();
        if (r.data == null || r.data.isEmpty()) {
            root.addView(headerKartu(null));
            root.addView(teks(r.error == null || r.error.isEmpty() ? "Tidak ada data" : r.error, 12.5f, DIM, 400));
            return;
        }
        SoccerParse.Data data = r.data;
        String fav = LauncherSettings.soccerTeam(ctx);
        SoccerParse.Row favRow = fav.isEmpty() ? null : SoccerParse.barisFavorit(data, fav);
        boolean hasFav = favRow != null;
        String chipRank = hasFav && favRow.rank > 0
                ? "#" + favRow.rank + " (" + favRow.points + " poin)" : null;
        root.addView(headerKartu(chipRank));

        List<SoccerParse.Baris> baris = SoccerParse.barisKlasemen(data, hasFav ? fav : "");
        boolean favDiLuar = false;
        for (SoccerParse.Baris b : baris) if (b.pemisah) { favDiLuar = true; break; }

        // Never silently truncate standings rows or drop the footer hint when the dock is populated:
        // both empty-dock and populated-dock render the same complete 4-row standings + footer (or
        // favorite match spotlight + standings), using slightly tighter line rhythm in compact mode.
        if (hasFav) {
            SoccerParse.Match next = SoccerParse.lagaBerikutnya(data, fav);
            SoccerParse.Match last = SoccerParse.lagaTerakhir(data, fav);
            if (next != null) {
                blokPertandingan(next, compact ? null : last, data, fav,
                        compact ? 0 : (favDiLuar ? 0 : 1), false);
            } else if (last != null) {
                blokTerakhir(last, data, fav);
            }
            blokKlasemen(compact ? barisFavoritRingkas(baris) : baris);
        } else {
            blokKlasemen(baris);
            TextView hint = teks("Pilih tim favorit di Pengaturan \u2192 Beranda untuk jadwal & sorotan",
                    compact ? 9.5f : 10f, DIM, 400);
            hint.setSingleLine(true);
            hint.setEllipsize(TextUtils.TruncateAt.END);
            hint.setPadding(0, px(compact ? 2.5f : 4f), 0, 0);
            root.addView(hint);
        }
        if (r.error != null && !r.error.isEmpty()) {
            StringBuilder sb = new StringBuilder(r.error);
            if (data.fetchedAt > 0) sb.append(" \u00b7 ").append(SoccerData.jamPerbarui(data.fetchedAt));
            TextView err = teks(sb.toString(), 9f, DIM, 400);
            err.setSingleLine(true);
            err.setEllipsize(TextUtils.TruncateAt.END);
            err.setPadding(0, px(2), 0, 0);
            root.addView(err);
        }
        jadwalkanLive();
        jadwalkanSegar();
    }

    /** Keeps the leader + favorite team row (2 rows) when the match spotlight is also shown above a populated dock. */
    static List<SoccerParse.Baris> barisFavoritRingkas(List<SoccerParse.Baris> baris) {
        java.util.ArrayList<SoccerParse.Baris> out = new java.util.ArrayList<>(2);
        SoccerParse.Baris fav = null;
        for (SoccerParse.Baris b : baris) {
            if (b.favorit) { fav = b; break; }
        }
        for (SoccerParse.Baris b : baris) {
            if (b.pemisah) continue;
            if (out.isEmpty() || (fav == null && out.size() < 2) || (b == fav && !out.contains(b))) {
                out.add(b);
            }
            if (out.size() >= 2 && (fav == null || out.contains(fav))) break;
        }
        if (fav != null && !out.contains(fav)) {
            if (out.size() >= 2) out.set(1, fav);
            else out.add(fav);
        }
        return out;
    }

    // ---------------------------------------------------------------- skor live

    private void jadwalkanLive() {
        hentikanLive();
        if (!visible || dataTampil == null || !SoccerData.bisaPollingLive(league)) return;
        String fav = LauncherSettings.soccerTeam(appCtx);
        if (SoccerParse.lagaLive(dataTampil, fav, System.currentTimeMillis()) == null) return;
        liveHandler.postDelayed(tickLive, LIVE_POLL_MS);
    }

    private void hentikanLive() {
        liveHandler.removeCallbacks(tickLive);
    }

    private final Runnable tickLive = new Runnable() {
        @Override public void run() {
            if (!visible) return;
            final int gen = generasi;
            final SoccerParse.Data data = dataTampil;
            final SoccerData.League liga = league;
            if (data == null || liga == null) return;
            final String fav = LauncherSettings.soccerTeam(appCtx);
            final SoccerParse.Match target =
                    SoccerParse.lagaLive(data, fav, System.currentTimeMillis());
            if (target == null) return;
            SoccerData.EXEC.execute(() -> {
                final SoccerParse.Data papan = SoccerData.ambilPapanLive(liga, target);
                liveHandler.post(() -> {
                    if (gen != generasi || !visible) return;
                    if (papan == null) {
                        jadwalkanLive();
                        return;
                    }
                    boolean berubah = SoccerParse.gabungSkorLive(data, papan, target);
                    boolean selesai = target.state == SoccerParse.ST_FINISHED;
                    if (berubah) {
                        SoccerData.Result r2 = new SoccerData.Result();
                        r2.data = data;
                        r2.error = galatTampil;
                        render(r2);
                        if (selesai) segarkanSetelahSelesai(data, target);
                    } else if (!selesai) {
                        jadwalkanLive();
                    }
                });
            });
        }
    };

    private void segarkanSetelahSelesai(final SoccerParse.Data dataFt, final SoccerParse.Match target) {
        if (!(ctx instanceof Activity)) return;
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

    // ---------------------------------------------------------------- penyegaran berkala

    private void jadwalkanSegar() {
        if (!visible || segarTerjadwal || dataTampil == null) return;
        segarTerjadwal = true;
        liveHandler.postDelayed(tickSegar, REFRESH_MS);
    }

    private void hentikanSegar() {
        segarTerjadwal = false;
        liveHandler.removeCallbacks(tickSegar);
    }

    private final Runnable tickSegar = new Runnable() {
        @Override public void run() {
            segarTerjadwal = false;
            if (!visible || !(ctx instanceof Activity)) return;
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
                SoccerData.EXEC.execute(() -> {
                    final SoccerParse.Data papan =
                            SoccerData.ambilPapanLiga(liga, System.currentTimeMillis());
                    liveHandler.post(() -> {
                        hasilPapan[0] = papan;
                        if (--sisa[0] == 0) penutup.run();
                    });
                });
            }
        }
    };

    private void selesaiSegar(int gen, SoccerData.Result r, SoccerParse.Data papan) {
        if (gen != generasi || !visible) return;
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
            render(r2);
        } else {
            jadwalkanSegar();
            jadwalkanLive();
        }
    }

    // ---------------------------------------------------------------- pertandingan favorit

    private void blokPertandingan(SoccerParse.Match next, SoccerParse.Match last,
                                    SoccerParse.Data data, String fav, int maksJadwal,
                                    boolean tanpaKlasemen) {
        SoccerParse.Row favRow = SoccerParse.barisFavorit(data, fav);
        boolean kandang = SoccerParse.samaTim(fav, next.home);

        LinearLayout blok = kolom();
        GradientDrawable spot = new GradientDrawable();
        spot.setColor(0x18FFF3E2);
        spot.setStroke(Math.max(1, px(1)), 0x26FFE2C4);
        spot.setCornerRadius(px(11));
        blok.setBackground(spot);
        int vpad = px(tanpaKlasemen ? 4 : 6);
        blok.setPadding(px(8), vpad, px(8), vpad);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.bottomMargin = tanpaKlasemen ? 0 : px(4);
        blok.setLayoutParams(blp);

        LinearLayout barisA = baris();
        int cSize = px(24);
        barisA.addView(lencana(fav, favRow, cSize), new LinearLayout.LayoutParams(cSize, cSize));
        TextView judul = teks(next.home + " vs " + next.away, 12.5f, TEXT, 600);
        judul.setSingleLine(true);
        judul.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams jlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        jlp.setMarginStart(px(7));
        jlp.setMarginEnd(px(6));
        barisA.addView(judul, jlp);

        TextView sisi = teks(kandang ? "KANDANG" : "TANDANG", 8f, GOLD, 700);
        sisi.setLetterSpacing(0.06f);
        GradientDrawable sbg = new GradientDrawable();
        sbg.setColor(0x2EFFB340);
        sbg.setCornerRadius(px(6));
        sisi.setBackground(sbg);
        sisi.setPadding(px(6), px(2), px(6), px(2));
        barisA.addView(sisi);
        blok.addView(barisA);

        String hitung;
        if (next.state == SoccerParse.ST_LIVE) {
            hitung = "● LANGSUNG" + (next.detail.isEmpty() ? "" : " \u00b7 " + next.detail);
            if (next.hasScore()) hitung += " \u00b7 " + next.homeScore + " - " + next.awayScore;
        } else if (next.state == SoccerParse.ST_OFF) {
            hitung = next.detail.isEmpty() ? "Ditunda" : next.detail;
        } else {
            String mundur = next.utcTime > 0 ? SoccerParse.hitungMundur(next.utcTime, System.currentTimeMillis()) : "";
            hitung = mundur.isEmpty() ? "Kick-off " + SoccerData.jam(next.utcTime)
                    : "Kick-off dalam " + mundur;
        }
        String gabung = hitung + " \u00b7 " + SoccerData.tanggalJam(next.utcTime);
        TextView hitungV = teks(gabung, 11f, next.state == SoccerParse.ST_LIVE ? MINT : GOLD, 600);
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
                    + SoccerData.hariJamSingkat(m.utcTime), 9.5f, DIM, 400);
            j.setSingleLine(true);
            j.setEllipsize(TextUtils.TruncateAt.END);
            blok.addView(j);
        }
        root.addView(blok);
    }

    private void blokTerakhir(SoccerParse.Match last, SoccerParse.Data data, String fav) {
        LinearLayout blok = kolom();
        blok.addView(barisTerakhir(last));
        List<Integer> form = SoccerParse.formTerakhir(data, fav);
        if (!form.isEmpty()) blok.addView(barisForm(form));
        root.addView(blok);
    }

    private TextView barisTerakhir(SoccerParse.Match last) {
        TextView t = teks("Terakhir: " + last.home + " " + last.homeScore + " - "
                + last.awayScore + " " + last.away, 10f, 0xD9FFF5EA, 400);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setPadding(0, px(2), 0, 0);
        return t;
    }

    /** "PERFORMA" + lencana M (menang, hijau) / S (seri, abu) / K (kalah, merah), kronologis. */
    private LinearLayout barisForm(List<Integer> form) {
        LinearLayout baris = baris();
        baris.setPadding(0, px(2), 0, 0);
        TextView label = teks("PERFORMA", 8f, DIM, 700);
        label.setLetterSpacing(0.06f);
        baris.addView(label);
        for (int f : form) {
            TextView b = teks(f > 0 ? "M" : f == 0 ? "S" : "K", 8f, TEXT, 700);
            b.setGravity(Gravity.CENTER);
            b.setIncludeFontPadding(false);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(f > 0 ? HIJAU : f == 0 ? ABU : MERAH);
            bg.setCornerRadius(px(4));
            b.setBackground(bg);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(px(15), px(14));
            lp.setMarginStart(px(4));
            baris.addView(b, lp);
        }
        return baris;
    }

    private View lencana(String fav, SoccerParse.Row favRow, int sizePx) {
        FrameLayout f = new FrameLayout(ctx);
        TextView inisial = teks(Crests.inisial(fav), 10, TEXT, 700);
        inisial.setGravity(Gravity.CENTER);
        inisial.setIncludeFontPadding(false);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(Crests.warna(fav));
        inisial.setBackground(bg);
        f.addView(inisial, new FrameLayout.LayoutParams(sizePx, sizePx));

        if (favRow == null || favRow.logo == null || favRow.logo.isEmpty()) return f;
        ImageView img = new ImageView(ctx);
        img.setScaleType(ImageView.ScaleType.FIT_CENTER);
        img.setVisibility(View.GONE);
        f.addView(img, new FrameLayout.LayoutParams(sizePx, sizePx));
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
        final int gen = generasi;
        SoccerData.EXEC.execute(() -> {
            final Bitmap hasil = Crests.ambil(appCtx, url);
            if (hasil == null) return;
            liveHandler.post(() -> {
                if (gen != generasi) return;
                crestDimuat = url;
                crestBitmap = hasil;
                img.setImageBitmap(hasil);
                img.setVisibility(View.VISIBLE);
                cadangan.setVisibility(View.GONE);
            });
        });
    }

    // ---------------------------------------------------------------- klasemen

    private void blokKlasemen(List<SoccerParse.Baris> baris) {
        LinearLayout blok = kolom();
        blok.setPadding(0, px(2), 0, 0);

        LinearLayout head = baris();
        head.setPadding(px(4), 0, px(4), px(2));
        head.addView(sel("#", 22, 8.5f, DIM, 700, Gravity.START));
        TextView tim = sel("TIM", 0, 8.5f, DIM, 700, Gravity.START);
        head.addView(tim, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        head.addView(sel("MN", 28, 8.5f, DIM, 700, Gravity.END));
        head.addView(sel("POIN", 38, 8.5f, DIM, 700, Gravity.END));
        blok.addView(head);

        for (SoccerParse.Baris b : baris) {
            if (b.pemisah) {
                TextView titik = teks("\u00b7 \u00b7 \u00b7", 9.5f, DIM, 600);
                titik.setGravity(Gravity.CENTER);
                blok.addView(titik, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, px(11)));
                continue;
            }
            SoccerParse.Row r = b.row;
            LinearLayout rowV = baris();
            rowV.setPadding(px(5), 0, px(5), 0);
            if (b.favorit) {
                GradientDrawable bg = new GradientDrawable();
                bg.setColor(0x36FF9824);
                bg.setStroke(Math.max(1, px(1)), 0x59FFB84D);
                bg.setCornerRadius(px(6));
                rowV.setBackground(bg);
            }
            rowV.addView(sel(String.valueOf(r.rank), 22, 11f, b.favorit ? GOLD : DIM, 600, Gravity.START));
            TextView nama = sel(r.name, 0, 11f, b.favorit ? GOLD : TEXT, b.favorit ? 700 : 500, Gravity.START);
            nama.setSingleLine(true);
            nama.setEllipsize(TextUtils.TruncateAt.END);
            rowV.addView(nama, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            rowV.addView(sel(String.valueOf(r.played), 28, 11f, DIM, 400, Gravity.END));
            rowV.addView(sel(String.valueOf(r.points), 38, 11f, b.favorit ? GOLD : TEXT, 700, Gravity.END));
            float rowH = compact ? (b.favorit ? 15f : 13.5f) : (b.favorit ? 16.5f : 15f);
            blok.addView(rowV, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, px(rowH)));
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
        t.setFontFeatureSettings("tnum");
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
