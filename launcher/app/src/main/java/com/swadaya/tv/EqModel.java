package com.swadaya.tv;

/**
 * Levels for the Now Playing card's equalizer bars, kept free of Android types so the JVM tests
 * can pin the behaviour. Two feeds: real FFT frames from the audiofx Visualizer when the
 * launcher may capture the output mix, and a procedural pattern otherwise. Either way the bars
 * ease toward their targets (fast attack, slow decay) and settle at the floor while paused, so
 * the strip reads as "dancing" only while music actually plays.
 */
final class EqModel {
    static final int BARS = 12;
    /** Bar height when nothing plays: a low, flat line rather than a vanished strip. */
    static final float REST = 0.10f;

    private final float[] level = new float[BARS];
    private final float[] target = new float[BARS];
    private boolean fftSeen;

    EqModel() {
        for (int i = 0; i < BARS; i++) level[i] = REST;
    }

    /** True once a real FFT frame has arrived (the Visualizer path is live). */
    synchronized boolean hasSignal() {
        return fftSeen;
    }

    /**
     * One Visualizer FFT frame: byte 0 is the DC real part, byte 1 the Nyquist real part, then
     * one (real, imaginary) signed-byte pair per bin. Bins are grouped into log-spaced bands.
     */
    synchronized void fft(byte[] fft) {
        if (fft == null || fft.length < 16) return;
        int bins = fft.length / 2;
        int from = 1; // bin 0 is the DC term, not a frequency band
        for (int b = 0; b < BARS; b++) {
            int to = Math.max(from + 1, (int) Math.round(Math.pow(bins, (double) (b + 1) / BARS)));
            double sum = 0;
            int n = 0;
            for (int k = from; k < Math.min(bins, to); k++) {
                int re = fft[2 * k], im = fft[2 * k + 1];
                sum += Math.sqrt(re * re + im * im);
                n++;
            }
            double mag = n == 0 ? 0 : sum / n / 128.0; // signed bytes: full scale is ~128
            target[b] = clamp((float) (mag * 1.6));
            from = to;
        }
        fftSeen = true;
    }

    /** Fallback feed: layered sines per bar plus a shared beat pulse. Deterministic in time. */
    synchronized void procedural(long timeMs) {
        double t = timeMs / 1000.0;
        double beat = 0.18 * Math.max(0, Math.sin(t * 3.6));
        for (int b = 0; b < BARS; b++) {
            double v = 0.45 + 0.30 * Math.sin(t * (2.1 + b * 0.37) + b * 1.7)
                    + 0.25 * Math.sin(t * (5.3 - b * 0.21) + b * 0.6) + beat;
            target[b] = clamp((float) v);
        }
    }

    /**
     * Advances the smoothing by one frame and returns the live level array (not a copy; mutated
     * by the next frame). While paused every bar eases down to {@link #REST}.
     */
    synchronized float[] frame(boolean playing) {
        for (int b = 0; b < BARS; b++) {
            float goal = playing ? Math.max(REST, target[b]) : REST;
            float k = goal > level[b] ? 0.5f : 0.16f; // rise fast, fall gently
            level[b] += (goal - level[b]) * k;
        }
        return level;
    }

    /** True when every bar has settled at the floor, so the animator may stop posting frames. */
    synchronized boolean settled() {
        for (int b = 0; b < BARS; b++) if (level[b] > REST + 0.02f) return false;
        return true;
    }

    private static float clamp(float v) {
        return v < 0f ? 0f : Math.min(1f, v);
    }
}
