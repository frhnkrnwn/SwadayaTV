package com.swadaya.tv;

/**
 * Output size for a downscaled screenshot (RemoteApi's {@code /api/screenshot?w=…}, the
 * phone remote's live view): fit the source to the requested width, keep the aspect ratio,
 * never upscale. Pure maths, no Android, so the rules are unit-tested.
 */
final class ShotScale {
    private ShotScale() {}

    /**
     * {@code {outW, outH}} for a {@code srcW}×{@code srcH} image asked at {@code targetW}
     * wide. A target of 0 or less, or one at least the source width, keeps the source size
     * (a screenshot is never enlarged, and an absent width means the full PNG). A degenerate
     * source (either side 0 or less) also comes back unchanged. The height is rounded to the
     * nearest pixel and never drops below 1.
     */
    static int[] fit(int srcW, int srcH, int targetW) {
        if (srcW <= 0 || srcH <= 0 || targetW <= 0 || targetW >= srcW) {
            return new int[] {srcW, srcH};
        }
        int outH = Math.max(1, (int) Math.round((double) srcH * targetW / srcW));
        return new int[] {targetW, outH};
    }
}
