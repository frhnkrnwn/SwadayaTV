package com.swadaya.tv;

import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Settings → Speed test: measures download speed and latency with plain HTTP against fast.com's
 * servers (Netflix), which on an Indonesian line often sit inside the ISP (a Netflix cache), so it
 * reflects streaming speed. There is no source choice.
 *
 * <p>It downloads over a few connections for ~10 s, reporting the running speed; latency is the
 * quickest of a few tiny requests. Only byte counts leave the TV. Callbacks come on the main thread.
 */
final class SpeedTest {
    /** Shown in Settings and saved with each history entry. */
    static final String SOURCE = "fast.com";

    interface Listener {
        /** Latency measured (ms), before the download phase begins. */
        void onLatency(int ms);

        /** The download speed so far, Mbps, a few times a second. */
        void onProgress(double mbps);

        /** The run finished: its download speed (Mbps) and latency (ms). */
        void onResult(double downMbps, int pingMs);

        /** The run couldn't finish. */
        void onError(String message);
    }

    private static final String FAST = "https://api.fast.com/netflix/speedtest/v2?https=true&urlCount=5"
            + "&token=YXNkZmFzZGxmbnNkYWZoYXNkZmhrYWxm"; // fast.com's long-standing public token
    private static final int STREAMS = 3, TIMEOUT_MS = 15_000;
    private static final long DOWN_MS = 10_000, WARMUP_MS = 1_500;

    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean cancelled;
    private volatile Thread runner;

    void cancel() {
        cancelled = true;
        main.removeCallbacksAndMessages(null);
        Thread t = runner;
        if (t != null) t.interrupt();
    }

    void start(Listener l) {
        Thread t = new Thread(() -> runAll(l), "speedtest");
        t.setDaemon(true);
        runner = t;
        t.start();
    }

    private void runAll(Listener l) {
        try {
            String[] down = netflixTargets();
            int ping = measurePing(down[0]);
            if (cancelled) return;
            main.post(() -> {
                if (!cancelled) l.onLatency(ping);
            });
            double mbps = measureDown(down, l);
            if (cancelled) return;
            if (mbps <= 0) {
                error(l, "Tidak ada data dari server tes");
                return;
            }
            main.post(() -> {
                if (!cancelled) l.onResult(mbps, ping);
            });
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            error(l, "Server tes tidak terjangkau");
        }
    }

    private void error(Listener l, String msg) {
        if (!cancelled) main.post(() -> {
            if (!cancelled) l.onError(msg);
        });
    }

    /** fast.com's measurement URLs (Netflix servers, often inside the ISP on an Indonesian line). */
    private String[] netflixTargets() throws Exception {
        JSONArray t = new JSONObject(readBody(open(FAST))).getJSONArray("targets");
        List<String> urls = new ArrayList<>();
        for (int i = 0; i < t.length(); i++) {
            String u = t.getJSONObject(i).optString("url", "").trim();
            if (u.startsWith("https://")) urls.add(u);
        }
        if (urls.isEmpty()) throw new java.io.IOException("no targets");
        return urls.toArray(new String[0]);
    }

    /** Reads a small response body (capped at 1 MB) as a UTF-8 string, then disconnects. */
    private String readBody(HttpURLConnection c) throws Exception {
        try (InputStream in = c.getInputStream()) {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            for (int n; (n = in.read(buf)) > 0 && b.size() < 1_000_000; ) b.write(buf, 0, n);
            return b.toString("UTF-8");
        } finally {
            c.disconnect();
        }
    }

    /** The quickest of a few tiny round-trips, in ms (the first, cold, one is dropped). */
    private int measurePing(String url) throws Exception {
        long best = Long.MAX_VALUE;
        for (int i = 0; i < 5 && !cancelled; i++) {
            long t0 = System.nanoTime();
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(TIMEOUT_MS);
            c.setReadTimeout(TIMEOUT_MS);
            c.setUseCaches(false);
            c.setRequestProperty("Range", "bytes=0-1"); // keep the body tiny on a big target
            try {
                int code = c.getResponseCode();
                if (code != 200 && code != 206) throw new java.io.IOException("HTTP " + code);
                try (InputStream in = c.getInputStream()) {
                    byte[] b = new byte[64];
                    while (in.read(b) > 0) { /* drain the little there is */ }
                }
            } finally {
                c.disconnect();
            }
            long ms = (System.nanoTime() - t0) / 1_000_000;
            if (i > 0) best = Math.min(best, ms);
        }
        return best == Long.MAX_VALUE ? 0 : (int) best;
    }

    /** Downloads over several connections for DOWN_MS; returns Mbps measured after a short warm-up. */
    private double measureDown(String[] urls, Listener l) throws Exception {
        AtomicLong bytes = new AtomicLong();
        AtomicBoolean stop = new AtomicBoolean();
        List<Thread> threads = new ArrayList<>();
        for (int i = 0; i < STREAMS; i++) {
            String url = urls[i % urls.length];
            Thread t = new Thread(() -> stream(url, bytes, stop), "speedtest-" + i);
            t.setDaemon(true);
            t.start();
            threads.add(t);
        }
        long t0 = System.nanoTime(), markNs = 0, markBytes = 0;
        long endElapsed = 0, endBytes = 0;
        try {
            while (!cancelled) {
                Thread.sleep(250);
                long elapsed = System.nanoTime() - t0, b = bytes.get();
                endElapsed = elapsed;
                endBytes = b;
                if (markNs == 0 && elapsed >= WARMUP_MS * 1_000_000L) {
                    markNs = elapsed;
                    markBytes = b;
                }
                double mbps = (markNs > 0 && elapsed > markNs)
                        ? (b - markBytes) * 8.0 / 1e6 / ((elapsed - markNs) / 1e9)
                        : b * 8.0 / 1e6 / (elapsed / 1e9);
                main.post(() -> {
                    if (!cancelled) l.onProgress(mbps);
                });
                if (elapsed >= DOWN_MS * 1_000_000L) break;
            }
            endElapsed = System.nanoTime() - t0;
            endBytes = bytes.get();
        } finally {
            stop.set(true);
            for (Thread t : threads) t.interrupt();
        }
        for (Thread t : threads) {
            try {
                t.join(500);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        if (markNs > 0 && endElapsed > markNs) return (endBytes - markBytes) * 8.0 / 1e6 / ((endElapsed - markNs) / 1e9);
        return endElapsed > 0 ? endBytes * 8.0 / 1e6 / (endElapsed / 1e9) : 0;
    }

    /** Pulls bytes and discards them, reconnecting if a download ends before time's up. */
    private void stream(String url, AtomicLong bytes, AtomicBoolean stop) {
        while (!stop.get() && !cancelled) {
            HttpURLConnection c = null;
            try {
                c = open(url);
                try (InputStream in = c.getInputStream()) {
                    byte[] buf = new byte[32 * 1024];
                    for (int n; !stop.get() && !cancelled && (n = in.read(buf)) > 0; ) bytes.addAndGet(n);
                }
            } catch (Exception ignored) {
                return; // a broken stream: the others carry the measurement
            } finally {
                if (c != null) c.disconnect();
            }
        }
    }

    private HttpURLConnection open(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(TIMEOUT_MS);
        c.setReadTimeout(TIMEOUT_MS);
        c.setUseCaches(false);
        int code = c.getResponseCode();
        if (code != 200 && code != 206) {
            c.disconnect();
            throw new java.io.IOException("HTTP " + code);
        }
        return c;
    }
}
