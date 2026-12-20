package com.swadaya.tv;

import android.os.SystemClock;
import java.util.Collections;
import java.util.List;

/** Small snapshots shared by the VPN, settings and Globe. Empty until capture is explicitly started. */
final class TrafficMonitor {
    static final TrafficHistory HISTORY = new TrafficHistory();
    static volatile String status = ""; // nothing to report yet; Settings shows what the monitor is
    static volatile boolean running, preparing;
    /** Stop pressed, until the VPN is really down (Settings shows "Stopping…" with a spinner). */
    static volatile boolean stopping;
    static volatile List<Destination> destinations = Collections.emptyList();
    static volatile int unknown;

    /** Starts capture (Android's VPN approval already given). Settings and Button Mapper. */
    static void start(android.content.Context ctx) {
        // The Pro gate (Aktivasi): the Settings row explains with a dialog before it gets here;
        // this is the backstop for the Button Mapper action, which has no screen of its own, so
        // the refusal lands in the status line Settings shows.
        if (Aktivasi.cekStatus(ctx) != Aktivasi.Status.AKTIF) {
            status = "Pantau jaringan adalah fitur Pro — aktifkan di Pengaturan → Tentang → Aktivasi";
            return;
        }
        preparing = true; // the spinner shows now, not when the service gets going
        status = "Memulai…";
        try {
            ctx.startForegroundService(new android.content.Intent(ctx, TrafficVpnService.class));
        } catch (RuntimeException e) {
            preparing = false;
            status = "Monitor tidak bisa dimulai: " + e.getClass().getSimpleName();
        }
    }

    /**
     * Settings → Net traffic → "Selalu aktif": when the launcher's foreground service is
     * created — at boot, since this app is the home screen — capture resumes on its own, so
     * nobody has to press "Mulai pantau" again. Quiet on purpose: without Pro, or with the
     * VPN approval withdrawn meanwhile, {@link #start} and the service refuse exactly as a
     * manual start would; Android's approval itself is still asked once, the first time.
     */
    static void maybeAutoStart(android.content.Context ctx) {
        if (running || preparing) return;
        if (!LauncherSettings.flag(ctx, LauncherSettings.TRAFFIC_ALWAYS_ON)) return;
        if (Aktivasi.cekStatus(ctx) != Aktivasi.Status.AKTIF) return;
        // Another VPN (e.g. an always-on one) holding the slot makes prepare() ask for approval
        // again: do not even start the service then — auto-start stays silent and tries next time.
        if (android.net.VpnService.prepare(ctx) != null) return;
        start(ctx);
    }

    /** Stops capture: the STOP command, not stopService() (Android keeps a running VPN's service bound). */
    static void stop(android.content.Context ctx) {
        if (stopping) return; // already on its way
        stopping = true;
        try {
            ctx.startService(new android.content.Intent(ctx, TrafficVpnService.class).setAction(TrafficVpnService.STOP));
        } catch (RuntimeException e) {
            stopping = false;
            status = "Tidak bisa dihentikan dari sini: gunakan pengaturan VPN Android";
        }
    }

    static final class Destination {
        final TrafficHistory.Entry entry;
        final Countries.Country country;
        final double[] vector;
        Destination(TrafficHistory.Entry entry, Countries.Country country) {
            this.entry = entry; this.country = country;
            vector = country == null ? null : Globe.vector(country.lat, country.lon);
        }
    }

    /** "820 B", "12.4 KB", "3.1 MB". */
    static String bytes(long n) {
        return n < 1024 ? n + " B" : n < 1024 * 1024 ? String.format(java.util.Locale.ROOT, "%.1f KB", n / 1024.0)
                : String.format(java.util.Locale.ROOT, "%.1f MB", n / 1048576.0);
    }

    static void clear() {
        HISTORY.clear();
        destinations = Collections.emptyList();
        unknown = 0;
    }

    static List<Destination> recent() {
        long now = SystemClock.elapsedRealtime();
        // The bounded snapshot is filtered at consumption too when capture has stopped.
        List<Destination> snapshot = destinations;
        int count = snapshot.size();
        while (count > 0 && now - snapshot.get(count - 1).entry.lastSeen >= TrafficHistory.WINDOW_MS) count--;
        return count == snapshot.size() ? snapshot : count == 0 ? Collections.emptyList() : snapshot.subList(0, count);
    }
}
