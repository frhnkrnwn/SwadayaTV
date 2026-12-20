package com.swadaya.tv;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.concurrent.Executor;

/**
 * Kartu Harian: satu ayat Al-Qur'an (beserta terjemahan Kemenag dan nama surah tepat di bawahnya)
 * serta satu doa harian yang dipisahkan secara rapi. Pembacaan berkas JSON dilakukan di thread
 * latar dan di-cache per hari sehingga pergantian menit tidak membaca ulang berkas.
 */
final class DailyPanel {
    private static final int TEXT = 0xFFFFFBF7, DIM = 0xB8FFEBD8, GOLD = 0xFFFFD166;
    private static final int TEAL = 0xFF64DFDF, TEAL_BG = 0x2E2EC4B6;

    private final Context ctx;
    private final Executor worker;
    private final float dp;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final TextView arabic, translation, source;
    private final View divider;
    private final TextView duaTitle, duaArabic, duaTranslation;
    private long loadedDay = Long.MIN_VALUE;
    private boolean compact = false;

    DailyPanel(Context ctx, LinearLayout root) {
        this(ctx, root, null);
    }

    DailyPanel(Context ctx, LinearLayout root, Executor worker) {
        this.ctx = ctx;
        this.worker = worker;
        this.dp = ctx.getResources().getDisplayMetrics().density;

        LinearLayout header = new LinearLayout(ctx);
        header.setGravity(Gravity.CENTER_VERTICAL);
        FrameLayout badge = new FrameLayout(ctx);
        GradientDrawable bbg = new GradientDrawable();
        bbg.setColor(TEAL_BG);
        bbg.setCornerRadius(Math.round(7 * dp));
        badge.setBackground(bbg);
        ImageView ic = new ImageView(ctx);
        ic.setImageResource(R.drawable.ic_crescent);
        ic.setImageTintList(ColorStateList.valueOf(TEAL));
        ic.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int pad = Math.round(4 * dp);
        ic.setPadding(pad, pad, pad, pad);
        badge.addView(ic, new FrameLayout.LayoutParams(Math.round(20 * dp), Math.round(20 * dp)));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(Math.round(20 * dp), Math.round(20 * dp));
        blp.setMarginEnd(Math.round(7 * dp));
        header.addView(badge, blp);

        TextView t = new TextView(ctx);
        t.setText("HARIAN · AL-QUR'AN & DOA");
        t.setTextSize(10.5f);
        t.setTextColor(0xA8FFEAD6);
        t.setLetterSpacing(0.08f);
        t.setTypeface(Fonts.outfit(ctx, 600));
        t.setIncludeFontPadding(false);
        header.addView(t);
        root.addView(header);

        arabic = new TextView(ctx);
        arabic.setTextColor(TEXT);
        arabic.setTypeface(Fonts.outfit(ctx, 500));
        arabic.setIncludeFontPadding(false);
        arabic.setTextDirection(View.TEXT_DIRECTION_ANY_RTL);
        arabic.setGravity(Gravity.END);
        arabic.setEllipsize(TextUtils.TruncateAt.END);
        root.addView(arabic);

        translation = new TextView(ctx);
        translation.setTextColor(DIM);
        translation.setTypeface(Fonts.outfit(ctx, 400));
        translation.setIncludeFontPadding(false);
        translation.setEllipsize(TextUtils.TruncateAt.END);
        root.addView(translation);

        source = new TextView(ctx);
        source.setTextColor(GOLD);
        source.setTypeface(Fonts.outfit(ctx, 600));
        source.setIncludeFontPadding(false);
        source.setSingleLine(true);
        source.setEllipsize(TextUtils.TruncateAt.END);
        root.addView(source);

        divider = new View(ctx);
        divider.setBackgroundColor(0x22FFE4C8);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Math.round(dp)));
        root.addView(divider, dlp);

        duaTitle = new TextView(ctx);
        duaTitle.setTextColor(TEAL);
        duaTitle.setLetterSpacing(0.05f);
        duaTitle.setTypeface(Fonts.outfit(ctx, 600));
        duaTitle.setIncludeFontPadding(false);
        duaTitle.setSingleLine(true);
        duaTitle.setEllipsize(TextUtils.TruncateAt.END);
        root.addView(duaTitle);

        duaArabic = new TextView(ctx);
        duaArabic.setTextColor(TEXT);
        duaArabic.setTypeface(Fonts.outfit(ctx, 500));
        duaArabic.setIncludeFontPadding(false);
        duaArabic.setTextDirection(View.TEXT_DIRECTION_ANY_RTL);
        duaArabic.setGravity(Gravity.END);
        duaArabic.setEllipsize(TextUtils.TruncateAt.END);
        root.addView(duaArabic);

        duaTranslation = new TextView(ctx);
        duaTranslation.setTextColor(DIM);
        duaTranslation.setTypeface(Fonts.outfit(ctx, 400));
        duaTranslation.setIncludeFontPadding(false);
        duaTranslation.setEllipsize(TextUtils.TruncateAt.END);
        root.addView(duaTranslation);

        applyCompactMetrics();
        refresh();
    }

    /** Ringkas metrik kartu saat dock berisi aplikasi agar tidak pernah bertumpukan dengan dock. */
    void setCompact(boolean c) {
        if (compact == c) return;
        compact = c;
        applyCompactMetrics();
    }

    private void applyCompactMetrics() {
        arabic.setTextSize(compact ? 13.5f : 15f);
        arabic.setLineSpacing(0, compact ? 1.08f : 1.15f);
        arabic.setMaxLines(compact ? 2 : 4);
        arabic.setPadding(0, Math.round((compact ? 4 : 7) * dp), 0, 0);

        translation.setTextSize(compact ? 10.5f : 11.5f);
        translation.setLineSpacing(0, compact ? 1.08f : 1.15f);
        translation.setMaxLines(compact ? 2 : 4);
        translation.setPadding(0, Math.round((compact ? 2 : 4) * dp), 0, 0);

        source.setTextSize(compact ? 9.5f : 10f);
        source.setPadding(0, Math.round((compact ? 2 : 3) * dp), 0, 0);

        LinearLayout.LayoutParams dlp = (LinearLayout.LayoutParams) divider.getLayoutParams();
        dlp.topMargin = Math.round((compact ? 4 : 7) * dp);
        dlp.bottomMargin = Math.round((compact ? 4 : 6) * dp);
        divider.setLayoutParams(dlp);

        duaTitle.setTextSize(compact ? 8.5f : 9.5f);

        duaArabic.setTextSize(compact ? 12f : 13.5f);
        duaArabic.setLineSpacing(0, compact ? 1.05f : 1.15f);
        duaArabic.setMaxLines(compact ? 1 : 3);
        duaArabic.setPadding(0, Math.round((compact ? 2 : 3) * dp), 0, 0);

        duaTranslation.setTextSize(compact ? 10f : 11f);
        duaTranslation.setLineSpacing(0, compact ? 1.05f : 1.12f);
        duaTranslation.setMaxLines(compact ? 2 : 3);
        duaTranslation.setPadding(0, Math.round((compact ? 1 : 2) * dp), 0, 0);
    }

    /** Dipanggil saat ganti hari (tengah malam); hanya memuat bila hari benar-benar berubah. */
    void refreshIfNewDay() {
        if (LocalDate.now().toEpochDay() != loadedDay) refresh();
    }

    void refresh() {
        final long day = LocalDate.now().toEpochDay();
        Runnable task = () -> {
            String qAr = "", qTr = "", qSrc = "";
            String dTitle = "", dAr = "", dTr = "";
            try {
                JSONArray quran = load("daily_quran.json");
                if (quran.length() > 0) {
                    JSONObject v = quran.getJSONObject((int) Math.floorMod(day, quran.length()));
                    qAr = v.optString("arabic");
                    qTr = v.optString("translation");
                    qSrc = v.optString("surah");
                }
            } catch (Exception ignored) {
            }
            try {
                JSONArray dua = load("daily_dua.json");
                if (dua.length() > 0) {
                    JSONObject d = dua.getJSONObject((int) Math.floorMod(day, dua.length()));
                    dTitle = d.optString("title");
                    dAr = d.optString("arabic");
                    dTr = d.optString("translation");
                }
            } catch (Exception ignored) {
            }
            final String fqAr = qAr, fqTr = qTr, fqSrc = qSrc;
            final String fdTitle = dTitle, fdAr = dAr, fdTr = dTr;
            Runnable apply = () -> {
                loadedDay = day;
                arabic.setText(fqAr);
                translation.setText(fqTr);
                source.setText(fqSrc);
                source.setVisibility(fqSrc.isEmpty() ? View.GONE : View.VISIBLE);
                boolean hasDua = !fdAr.isEmpty() || !fdTr.isEmpty();
                divider.setVisibility(hasDua ? View.VISIBLE : View.GONE);
                duaTitle.setVisibility(hasDua && !fdTitle.isEmpty() ? View.VISIBLE : View.GONE);
                duaArabic.setVisibility(!fdAr.isEmpty() ? View.VISIBLE : View.GONE);
                duaTranslation.setVisibility(!fdTr.isEmpty() ? View.VISIBLE : View.GONE);
                duaTitle.setText(fdTitle.isEmpty() ? "" : "DOA · " + fdTitle.toUpperCase(java.util.Locale.ROOT));
                duaArabic.setText(fdAr);
                duaTranslation.setText(fdTr);
            };
            if (Looper.myLooper() == Looper.getMainLooper()) apply.run();
            else main.post(apply);
        };
        if (worker != null) worker.execute(task);
        else task.run();
    }

    private JSONArray load(String name) throws Exception {
        try (BufferedReader r = new BufferedReader(
                new InputStreamReader(ctx.getAssets().open(name), StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            for (String line; (line = r.readLine()) != null; ) sb.append(line);
            return new JSONArray(sb.toString());
        }
    }
}
