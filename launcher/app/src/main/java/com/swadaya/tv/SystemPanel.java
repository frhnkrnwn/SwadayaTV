package com.swadaya.tv;

import android.content.Context;
import android.content.res.ColorStateList;
import android.database.ContentObserver;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.net.Network;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.FileReader;
import java.util.Locale;
import java.util.concurrent.Executor;

/**
 * The techie card under the pills: CPU clock, RAM, storage, uptime, IP, Wi-Fi signal,
 * Private DNS and USB debugging.
 *
 * What an app can read on this firmware decides what is shown: SELinux blocks /proc/stat,
 * /proc/loadavg and the thermal zone, and the TV has no thermal HAL, so there is no true CPU %
 * or temperature. The per-core clock (ondemand governor) is shown instead.
 *
 * Only CPU/RAM/uptime are sampled (every 2 s, and only while the home screen is on screen).
 * Network and USB-debugging values are event driven.
 */
final class SystemPanel {
    private static final int TEXT = 0xFFFFFBF7, DIM = 0xA8FFEAD6, ICON = 0xD9FFD4AE;
    private static final int ACCENT = 0xFFFF9F43, ACCENT_BG = 0x2EFF8A1E;
    private static final int GOOD = 0xFF5CE6AA, WARN = 0xFFFFB84D, BAD = 0xFFFF6B5E;
    private static final long TICK_MS = 5000;

    private final Context ctx;
    private final float dp;
    private final Executor worker;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Cell cpu, ram, disk, uptime, ip, signal, dns, adb;
    private final LinearLayout row1, row2;
    private final int cores;
    private final long maxKhz;
    private final ContentObserver adbObserver;
    private boolean resumed, visible = true, ticking, compact = false;
    private int ticks;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            refreshFast();
            if (ticks++ % 6 == 0) refreshDisk(); // every 30 s
            main.postDelayed(this, TICK_MS);
        }
    };

    SystemPanel(Context ctx, LinearLayout root, Executor worker) {
        this.ctx = ctx;
        this.worker = worker;
        dp = ctx.getResources().getDisplayMetrics().density;
        cores = Runtime.getRuntime().availableProcessors();
        maxKhz = readLong("/sys/devices/system/cpu/cpu0/cpufreq/cpuinfo_max_freq");

        LinearLayout header = new LinearLayout(ctx);
        header.setGravity(Gravity.CENTER_VERTICAL);
        // Rounded sunset-amber badge before the title, harmonizing with Prayer/Weather/Soccer/Daily.
        FrameLayout badge = new FrameLayout(ctx);
        GradientDrawable bbg = new GradientDrawable();
        bbg.setColor(ACCENT_BG);
        bbg.setCornerRadius(px(7));
        badge.setBackground(bbg);
        ImageView mark = new ImageView(ctx);
        mark.setImageResource(R.drawable.ic_tv);
        mark.setImageTintList(ColorStateList.valueOf(ACCENT));
        badge.addView(mark, new FrameLayout.LayoutParams(px(12), px(12), Gravity.CENTER));
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(px(22), px(22));
        mlp.setMarginEnd(px(7));
        header.addView(badge, mlp);
        TextView title = small("SISTEM", 0xEBFFF4E8);
        title.setTypeface(Fonts.outfit(ctx, 600));
        header.addView(title);
        TextView device = small(Build.MODEL + " · Android " + Build.VERSION.RELEASE
                + " · " + cpuHeader(cores, maxKhz), DIM);
        device.setGravity(Gravity.END);
        device.setLetterSpacing(0.02f);
        header.addView(device, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(header);

        row1 = row(root, 8);
        row2 = row(root, 9);
        cpu = new Cell(row1, R.drawable.ic_cpu, false, 1f);
        ram = new Cell(row1, R.drawable.ic_ram, true, 1f);
        disk = new Cell(row1, R.drawable.ic_storage, true, 1f);
        uptime = new Cell(row1, R.drawable.ic_uptime, false, 1f);
        ip = new Cell(row2, R.drawable.ic_ip, false, 0f);
        signal = new Cell(row2, R.drawable.ic_signal, false, 1f);
        dns = new Cell(row2, R.drawable.ic_dns, false, 1f);
        adb = new Cell(row2, R.drawable.ic_usb, false, 1f);

        adbObserver = new ContentObserver(main) {
            @Override
            public void onChange(boolean selfChange) {
                refreshAdb();
            }
        };
    }

    void onResume() {
        resumed = true;
        ctx.getContentResolver().registerContentObserver(
                Settings.Global.getUriFor(Settings.Global.ADB_ENABLED), false, adbObserver);
        refreshAdb();
        refreshDisk();
        refreshNetwork();
        updateTicking();
    }

    void onPause() {
        resumed = false;
        ctx.getContentResolver().unregisterContentObserver(adbObserver);
        updateTicking();
    }

    /** Ringkas spasi baris sistem saat dock berisi aplikasi. */
    void setCompact(boolean c) {
        if (compact == c) return;
        compact = c;
        LinearLayout.LayoutParams lp1 = (LinearLayout.LayoutParams) row1.getLayoutParams();
        lp1.topMargin = px(compact ? 6 : 8);
        row1.setLayoutParams(lp1);
        LinearLayout.LayoutParams lp2 = (LinearLayout.LayoutParams) row2.getLayoutParams();
        lp2.topMargin = px(compact ? 6 : 9);
        row2.setLayoutParams(lp2);
    }

    /** Hidden while the app grid has the screen: stop sampling then. */
    void setVisible(boolean v) {
        visible = v;
        updateTicking();
    }

    /** Muat ulang semua bacaan sekarang (OK singkat pada kartu Sistem di beranda). */
    void refreshNow() {
        refreshFast();
        refreshDisk();
        refreshNetwork();
        refreshAdb();
    }

    private void updateTicking() {
        boolean want = resumed && visible;
        if (want == ticking) return;
        ticking = want;
        main.removeCallbacks(tick);
        if (want) main.post(tick);
    }

    // ---------------------------------------------------------------- sampled

    private void refreshFast() {
        double[] clock = SysInfo.cpu(cores);
        int online = (int) clock[1];
        String[] cpuText = formatCpuCell(clock[0], online, cores);
        cpu.set(cpuText[0], cpuText[1], TEXT, -1);

        long[] mem = SysInfo.ram(ctx); // installed RAM; the firmware's video reserve counts as used
        long used = mem[0], total = mem[1];
        float f = total > 0 ? used / (float) total : 0;
        ram.set(Math.round(f * 100) + "%", "RAM " + gb(used) + "/" + gbRound(total / 1073741824.0) + "G", TEXT, f);

        long mins = SystemClock.elapsedRealtime() / 60000;
        uptime.set(formatUptime(mins), "WAKTU AKTIF", TEXT, -1);
    }

    /** The whole storage chip, as Settings shows it (system partitions count as used); decimal GB. */
    private void refreshDisk() {
        long[] d = SysInfo.disk(ctx);
        long used = d[0], total = d[1];
        float f = total > 0 ? used / (float) total : 0;
        disk.set(Math.round(f * 100) + "%", "DISK " + fmt1(used / 1e9) + "/" + gbRound(total / 1e9) + "G", TEXT, f);
    }

    // ---------------------------------------------------------------- event driven

    void refreshNetwork() {
        SysInfo.Net n = SysInfo.network(ctx);
        // The Wi-Fi button is icon-only, so the network's name lives here.
        String where = n.ethernet ? "LAN" : n.wifi && n.name != null ? n.name : n.wifi ? "WI-FI" : "TERPUTUS";
        ip.set(n.ip != null ? n.ip : "—", (n.vpn ? "VPN · " : "IP · ") + where, n.ip != null ? TEXT : WARN, -1);
        // A VPN up (Net traffic's, or another): a "VPN" badge instead of the network icon.
        ip.icon.setImageResource(n.vpn ? R.drawable.ic_vpn : R.drawable.ic_ip);
        // On Ethernet a LAN icon, not the Wi-Fi signal one.
        signal.icon.setImageResource(n.ethernet ? R.drawable.ic_lan : R.drawable.ic_signal);
        if (n.wifi) {
            int color = n.rssi >= -65 ? TEXT : n.rssi >= -75 ? WARN : BAD;
            signal.set(n.rssi > -127 ? n.rssi + " dBm" : "—", n.linkMbps > 0 ? n.linkMbps + " MBPS" : "SINYAL", color, -1);
        } else {
            // Android gives apps no Ethernet link speed (its Ethernet "bandwidth" is a fixed 100 Mbps
            // placeholder, and /sys/class/net is closed even to the ADB shell), so: what it is.
            signal.set(n.ethernet ? "Kabel" : "—", n.ethernet ? "ETHERNET" : "KONEKSI", TEXT, -1);
        }
        if (n.dnsChoice != null) {
            // A choice was made (here or in Android Settings): name it, as it was picked.
            boolean dot = DnsProviders.MODE_HOSTNAME.equals(n.dnsMode);
            boolean tls = DnsProviders.MODE_AUTO.equals(n.dnsMode);
            boolean activeDot = dot && n.ip != null && n.dnsHost != null;
            dns.set(n.dnsChoice, dot ? "DNS · DoT" : tls ? "DNS · TLS" : "DNS",
                    activeDot ? GOOD : TEXT, -1);
        } else if (n.dnsHost != null) {
            dns.set(n.dnsHost.contains("adguard") ? "AdGuard" : n.dnsHost, "DNS · DoT", GOOD, -1);
        } else if (n.dnsAuto) {
            dns.set("Otomatis", "DNS · TLS", TEXT, -1);
        } else {
            dns.set("Sistem", "DNS", TEXT, -1);
        }
    }

    private void refreshAdb() {
        if (!SysInfo.adbOn(ctx)) {
            adb.set("NONAKTIF", "DEBUG USB", GOOD, -1);
            return;
        }
        adb.set("AKTIF", adbLabel(""), WARN, -1);
        // Network ADB port: a system property, readable through getprop. Off the main thread.
        worker.execute(() -> {
            String port = SysInfo.adbPort();
            main.post(() -> {
                if (SysInfo.adbOn(ctx)) adb.set("AKTIF", adbLabel(port), WARN, -1);
            });
        });
    }

    /** Compact Indonesian uptime that fits the 4-column System card without ellipsis. */
    static String formatUptime(long totalMinutes) {
        long s = Math.max(0, totalMinutes);
        long d = s / 1440, h = (s / 60) % 24, m = s % 60;
        if (d > 0) return h > 0 ? d + "h " + h + "j" : d + " hari";
        if (h > 0) return m > 0 ? h + "j " + m + "m" : h + " jam";
        return m + " mnt";
    }

    /** Keeps "AKTIF" whole on the value line by moving the network ADB port to the caption. */
    static String adbLabel(String port) {
        String p = port == null ? "" : port.trim();
        return p.isEmpty() ? "DEBUG USB" : "DEBUG · :" + p;
    }

    /** Header CPU summary without bogus "0.0GHz" on virtualized/unreadable cpufreq kernels. */
    static String cpuHeader(int cores, long maxKhz) {
        return maxKhz >= 100_000 ? cores + "×" + fmt1(maxKhz / 1e6) + "GHz" : cores + " inti";
    }

    /** {value, label} for the CPU cell; falls back to core count when frequency is unreadable. */
    static String[] formatCpuCell(double ghz, int online, int totalCores) {
        if (online > 0 && ghz >= 0.05) {
            return new String[] {fmt2(ghz) + " GHz", "CPU · " + online + " INTI"};
        }
        int n = online > 0 ? online : totalCores;
        return n > 0 ? new String[] {n + " Inti", "PROSESOR"} : new String[] {"—", "PROSESOR"};
    }

    // ---------------------------------------------------------------- helpers

    private static long readLong(String path) {
        try (BufferedReader r = new BufferedReader(new FileReader(path))) {
            return Long.parseLong(r.readLine().trim());
        } catch (Exception e) {
            return -1;
        }
    }

    private static String gb(long bytes) {
        return fmt1(bytes / 1073741824.0);
    }

    /** "2" / "16" for whole sizes, "1.5" otherwise. */
    private static String gbRound(double g) {
        return Math.abs(g - Math.round(g)) < 0.05 ? String.valueOf(Math.round(g)) : fmt1(g);
    }

    private static String fmt1(double v) {
        return String.format(Locale.US, "%.1f", v);
    }

    private static String fmt2(double v) {
        return String.format(Locale.US, "%.2f", v);
    }

    private int px(float dps) {
        return Math.round(dps * dp);
    }

    private TextView small(String text, int color) {
        TextView t = new TextView(ctx);
        t.setText(text);
        t.setTextSize(10.5f);
        t.setTextColor(color);
        t.setLetterSpacing(0.1f);
        t.setTypeface(Fonts.outfit(ctx, 500));
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }

    private LinearLayout row(LinearLayout root, int topMargin) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = px(topMargin);
        root.addView(row, lp);
        return row;
    }

    private final class Cell {
        final ImageView icon;
        final TextView value, label;
        final Bar bar;

        Cell(LinearLayout row, int iconRes, boolean withBar, float weight) {
            LinearLayout cell = new LinearLayout(ctx);
            cell.setOrientation(LinearLayout.HORIZONTAL);
            // weight 0: as wide as its text (the IP address), plus a fixed gap.
            LinearLayout.LayoutParams clp = weight > 0
                    ? new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight)
                    : new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (weight <= 0) clp.setMarginEnd(px(10));
            row.addView(cell, clp);

            icon = new ImageView(ctx);
            icon.setImageResource(iconRes);
            icon.setImageTintList(ColorStateList.valueOf(ICON));
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(px(16), px(16));
            ilp.topMargin = px(1);
            ilp.setMarginEnd(px(6));
            cell.addView(icon, ilp);

            LinearLayout col = new LinearLayout(ctx);
            col.setOrientation(LinearLayout.VERTICAL);
            cell.addView(col, weight > 0
                    ? new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    : new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            value = new TextView(ctx);
            value.setTextSize(13.5f);
            value.setTypeface(Fonts.outfit(ctx, 600));
            value.setFontFeatureSettings("tnum");
            value.setTextColor(TEXT);
            value.setSingleLine(true);
            value.setEllipsize(TextUtils.TruncateAt.END);
            value.setIncludeFontPadding(false);
            // Explicit WRAP_CONTENT: the vertical default (MATCH_PARENT) would squeeze it to the label's width.
            col.addView(value, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            label = small("", DIM);
            label.setTextSize(8.5f);
            label.setLetterSpacing(0.06f);
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            llp.topMargin = px(2);
            col.addView(label, llp);

            if (withBar) {
                bar = new Bar(ctx);
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(4));
                blp.setMarginEnd(px(10));
                blp.topMargin = px(4);
                col.addView(bar, blp);
            } else {
                bar = null;
            }
        }

        /** {@code fraction} < 0: no bar. Bars turn amber over 80 %, red over 92 %. */
        void set(String v, String l, int color, float fraction) {
            if (!v.contentEquals(value.getText())) value.setText(v);
            if (!l.contentEquals(label.getText())) label.setText(l);
            int c = color;
            if (fraction >= 0) c = fraction > 0.92f ? BAD : fraction > 0.8f ? WARN : TEXT;
            value.setTextColor(c);
            icon.setImageTintList(ColorStateList.valueOf(c == TEXT ? ICON : c));
            if (bar != null && fraction >= 0) bar.set(fraction, c == TEXT ? GOOD : c);
        }
    }

    private static final class Bar extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private float fraction;
        private int color = 0xB3FFFFFF;

        Bar(Context c) {
            super(c);
        }

        void set(float f, int c) {
            f = Math.max(0f, Math.min(1f, f));
            if (Math.abs(f - fraction) < 0.002f && c == color) return;
            fraction = f;
            color = c;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float h = getHeight(), rad = h / 2f;
            r.set(0, 0, getWidth(), h);
            paint.setColor(0x2BFFEAD6);
            canvas.drawRoundRect(r, rad, rad, paint);
            r.right = getWidth() * fraction;
            paint.setColor(color);
            canvas.drawRoundRect(r, rad, rad, paint);
        }
    }
}
