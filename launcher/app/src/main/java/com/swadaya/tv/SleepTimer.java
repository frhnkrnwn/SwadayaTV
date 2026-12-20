package com.swadaya.tv;

import android.annotation.SuppressLint;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;

/**
 * Sleep timer set from the phone remote or the home screen's quick actions: a banner a minute
 * before, then the TV goes to standby (Power.sleep: SwadayaTV's accessibility service, else ADB).
 * Kept in memory by RemoteService; a restart of the launcher cancels it.
 */
final class SleepTimer {
    private final Context ctx;
    private final NetBanner banner;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile long endsAtRealtime;

    /** The one RemoteService keeps (also for the home screen's quick actions), or null before it starts. */
    // Holds only the application context (and the service's banner), and RemoteService clears it on destroy.
    @SuppressLint("StaticFieldLeak")
    private static volatile SleepTimer current;

    SleepTimer(Context ctx, NetBanner banner) {
        this.ctx = ctx.getApplicationContext();
        this.banner = banner;
        current = this;
    }

    static SleepTimer current() {
        return current;
    }

    /** When the TV will sleep (epoch ms), or 0 when no timer is set. */
    long endsAt() {
        long target = endsAtRealtime;
        if (target <= 0) return 0;
        long left = target - android.os.SystemClock.elapsedRealtime();
        return left <= 0 ? 0 : System.currentTimeMillis() + left;
    }

    void set(int minutes) {
        main.post(() -> {
            cancelNow();
            if (minutes <= 0) {
                banner.showMessage(R.drawable.ic_uptime, 0xFFFFFFFF, "Timer tidur dibatalkan", 4000);
                return;
            }
            long ms = minutes * 60_000L;
            endsAtRealtime = android.os.SystemClock.elapsedRealtime() + ms;
            if (ms > 60_000) main.postDelayed(warn, ms - 60_000);
            main.postDelayed(fire, ms);
            banner.showMessage(R.drawable.ic_uptime, 0xFFFFFFFF, "Timer tidur: TV mati dalam " + minutes + " mnt", 4000);
        });
    }

    void stop() {
        if (current == this) current = null;
        main.post(this::cancelNow);
    }

    private void cancelNow() {
        main.removeCallbacks(warn);
        main.removeCallbacks(fire);
        endsAtRealtime = 0;
    }

    private final Runnable warn = this::warnNow;
    private final Runnable fire = this::fireNow;

    private void warnNow() {
        banner.showMessage(R.drawable.ic_uptime, 0xFFFFC857, "Timer tidur: TV mati dalam 1 menit", 8000);
    }

    private void fireNow() {
        endsAtRealtime = 0;
        new Thread(() -> {
            if (!Power.sleep(ctx)) {
                banner.showMessage(R.drawable.ic_uptime, 0xFFFF6B6B,
                        "Timer tidur tidak bisa mematikan TV: nyalakan layanan aksesibilitas SwadayaTV atau debugging USB", 8000);
            }
        }, "sleep-timer").start();
    }
}
