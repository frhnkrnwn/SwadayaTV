package com.swadaya.tv;

import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.text.TextPaint;
import android.text.TextUtils;

/**
 * Renders each app once into a tile-sized bitmap (TV banner, or a rich jewel-tinted card with
 * centered icon + label when the app has no banner) and samples a vivid colour from it for the
 * dock glow. RGB_565 halves the memory footprint on 1 GB TVs.
 */
final class TileRenderer {
    static final int NEUTRAL_GLOW = 0xFFFF9A3E;
    private static final int CARD_TOP = 0xFF2B2135;
    private static final int CARD_BOTTOM = 0xFF1A1522;

    private TileRenderer() {}

    static Bitmap render(Context context, AppEntry e, int w, int h) {
        PackageManager pm = context.getPackageManager();
        Drawable banner = null;
        try {
            banner = pm.getActivityBanner(e.component);
            if (banner == null) banner = pm.getApplicationBanner(e.pkg);
        } catch (PackageManager.NameNotFoundException ignored) {
        }
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565);
        Canvas canvas = new Canvas(bmp);
        if (banner != null) {
            canvas.drawColor(CARD_BOTTOM);
            banner.setBounds(0, 0, w, h);
            banner.draw(canvas);
        } else {
            Drawable icon;
            try {
                icon = pm.getActivityIcon(e.component);
            } catch (PackageManager.NameNotFoundException ex) {
                icon = pm.getDefaultActivityIcon();
            }
            int accent = sampleDrawableAccent(icon);
            float[] hsv = new float[3];
            Color.colorToHSV(accent, hsv);
            int topBg = accent == NEUTRAL_GLOW ? CARD_TOP
                    : Color.HSVToColor(new float[] {hsv[0], Math.min(0.50f, hsv[1] * 0.65f), 0.27f});
            int botBg = accent == NEUTRAL_GLOW ? CARD_BOTTOM
                    : Color.HSVToColor(new float[] {(hsv[0] + 18f) % 360f, Math.min(0.58f, hsv[1] * 0.75f), 0.15f});

            Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            bgPaint.setShader(new LinearGradient(0, 0, w, h, topBg, botBg, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, w, h, bgPaint);

            // Soft radial spotlight behind the app icon so non-banner tiles look lively and modern.
            int glowCol = (accent & 0x00FFFFFF) | 0x33000000;
            Paint spot = new Paint(Paint.ANTI_ALIAS_FLAG);
            spot.setShader(new RadialGradient(w / 2f, h * 0.36f, Math.max(1f, h * 0.56f),
                    glowCol, 0x00000000, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, w, h, spot);

            int size = Math.round(h * 0.46f);
            int left = (w - size) / 2, top = Math.round(h * 0.12f);
            icon.setBounds(left, top, left + size, top + size);
            icon.draw(canvas);

            TextPaint paint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
            paint.setColor(0xFFF5ECE4);
            paint.setTypeface(Fonts.outfit(context, 600));
            paint.setTextSize(h * 0.135f);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setShadowLayer(3f, 0f, 1.2f, 0x80000000);
            CharSequence label = TextUtils.ellipsize(e.label, paint, w * 0.86f, TextUtils.TruncateAt.END);
            canvas.drawText(label, 0, label.length(), w / 2f, top + size + h * 0.21f, paint);
        }
        return bmp;
    }

    private static int sampleDrawableAccent(Drawable icon) {
        Bitmap probe = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(probe);
        icon.setBounds(0, 0, 24, 24);
        icon.draw(c);
        int glow = sampleGlow(probe);
        probe.recycle();
        return glow;
    }

    /** Hue weighted towards saturated, bright pixels; full brightness so it reads as light. */
    static int sampleGlow(Bitmap bmp) {
        Bitmap small = bmp.getWidth() == 24 && bmp.getHeight() <= 24
                ? bmp : Bitmap.createScaledBitmap(bmp, 24, 14, true);
        int sw = small.getWidth(), sh = small.getHeight();
        int[] px = new int[sw * sh];
        small.getPixels(px, 0, sw, 0, 0, sw, sh);
        if (small != bmp) small.recycle();
        float[] hsv = new float[3];
        double sx = 0, sy = 0, wsum = 0, ssum = 0;
        for (int p : px) {
            if (Color.alpha(p) < 48) continue;
            Color.colorToHSV(p, hsv);
            if (hsv[2] < 0.12f) continue;
            double weight = hsv[1] * hsv[2];
            weight *= weight;
            double angle = Math.toRadians(hsv[0]);
            sx += Math.cos(angle) * weight;
            sy += Math.sin(angle) * weight;
            ssum += hsv[1] * weight;
            wsum += weight;
        }
        if (wsum < 2.2) return NEUTRAL_GLOW;
        float hue = (float) Math.toDegrees(Math.atan2(sy, sx));
        if (hue < 0) hue += 360f;
        float sat = (float) Math.max(0.5, Math.min(0.9, ssum / wsum));
        return Color.HSVToColor(new float[] {hue, sat, 1f});
    }
}
