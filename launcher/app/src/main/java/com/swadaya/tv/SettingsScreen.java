package com.swadaya.tv;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.function.Supplier;

/**
 * The launcher's own Settings (gear pill), laid out like Matinee's: categories on the left, the
 * category's rows on the right (switches, choices that cycle on OK, pickers that open a list in
 * the right pane, actions). Every option lives in LauncherSettings; the parts of the launcher
 * that use one listen for changes. MainActivity owns the keys and the focus highlight and asks
 * this class what's focused.
 */
final class SettingsScreen {
    private static final int TEXT = 0xFFFFFBF7, DIM = 0xA8FFEAD6, GREEN = 0xFF5CE6AA, AMBER = 0xFFFF9F1C;
    private static final Locale LOCALE_ID = new Locale("id", "ID");
    private static final int TOGGLE = 0, CHOICE = 1, PICKER = 2, ACTION = 3, INFO = 4, CHECK = 5;

    static final int HOME = 0, PRAYER = 1, WEATHER = 2, USAGE = 3, SAVER = 4, NET = 5, ALERTS = 6, STATUS = 7,
            REMOTE = 8, BUTTONS = 9, HIDDEN = 10, SPEED = 11, MISC = 12, ABOUT = 13;
    private static final String[] CATS = {"Beranda", "Waktu salat", "Cuaca", "Paling sering dipakai", "Penjaga layar",
            "Pantau jaringan", "Notifikasi", "Overlay info", "Remote HP", "Pemetaan tombol", "Aplikasi berjalan",
            "Tes kecepatan", "Lainnya", "Tentang"};
    private static final String[] CAT_SUBS = {"Kartu, jam, dan wallpaper", "Zona dan kartu",
            "Prakiraan dan kualitas udara", "Aplikasi teratasmu minggu ini", "Yang ditampilkan TV saat diam",
            "Ke mana aplikasi TV terhubung", "Apa yang diberitahukan lonceng",
            "Kecepatan, waktu aktif, dan jam di atas aplikasi", "Kendali TV dari HP-mu",
            "Aksi baru untuk tombol remote", "Aplikasi yang disembunyikan dari daftar",
            "Kecepatan unduh dan latensi", "Kompatibilitas dan aksesibilitas", "Versi dan pengaturan TV"};
    private static final int[] CAT_ICONS = {R.drawable.ic_tv, R.drawable.ic_crescent, R.drawable.ic_storm,
            R.drawable.ic_chart, R.drawable.ic_screensaver, R.drawable.ic_signal, R.drawable.ic_bell,
            R.drawable.ic_status_bar, R.drawable.ic_phone, R.drawable.ic_remote_buttons, R.drawable.ic_ram,
            R.drawable.ic_speed, R.drawable.ic_settings, R.drawable.ic_info};
    private static final int[] CAT_TINTS = {
            0xFFFF9F43, 0xFFFFD166, 0xFF68D6FF, 0xFF5CE6AA, 0xFFC084FC, 0xFF64DFDF, 0xFFFFB84D,
            0xFFF4A261, 0xFF5CE6AA, 0xFFFF8A5B, 0xFF7BDFF2, 0xFFFFD166, 0xFFE5C3A6, 0xFFFF9F43
    };
    /** Net traffic's connection list updates this often while it's on screen. */
    private static final long NET_REFRESH_MS = 3_000;
    private static final String LIVE_TV = "com.mediatek.wwtv.tvcenter";

    interface Host {
        /** Focus or content changed: the highlight should follow. */
        void onFocusMoved();

        void openTvSettings();

        /** The TV's own screen-saver settings, where "Prayer time" or "Live log" can be chosen. */
        void openScreenSaverSettings();

        /** Starts the screen saver now, as a preview. */
        void startScreenSaver();

        /** Shows a wallpaper without saving it (focus in the Wallpaper list); null: the saved one. */
        void previewWallpaper(String id);

        /** Net traffic → Start capture: Android's VPN approval if needed, then the monitor. */
        void startNetTraffic();
    }

    private static final class Row {
        final int type;
        final String label;
        String sub, key;
        int[] values;
        String[] names;
        Supplier<String> value;
        Runnable action;
        java.util.function.BooleanSupplier on; // a switch for something other than a LauncherSettings flag
        boolean checked;
        String id;         // wallpaper list: what this row shows
        boolean thumbSlot; // wallpaper list: a small preview on the left
        Bitmap thumb;
        android.graphics.drawable.Drawable icon; // an app's icon before the label (Button Mapper's app list)
        String heading;    // a separator above the row, with this small title (never focused)
        boolean busy;      // an action under way: a small spinner before its value

        Row(int type, String label) {
            this.type = type;
            this.label = label;
        }
    }

    private final Context ctx;
    private final Executor worker;
    private final Host host;
    private final float dp;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<View> catViews = new ArrayList<>();
    private final List<View> rowViews = new ArrayList<>();
    private final LinearLayout rowList;
    private final ScrollView scroll, catScroll;
    private final TextView crumb, paneTitle, paneSub;

    private int col, cat, row;
    private List<Row> rows = new ArrayList<>();
    // A picker (zone list, app list) replaces the rows until Back. A picker opened from a picker
    // (Button Mapper: button → press → action → app) keeps the one under it here.
    private List<Row> picker;
    private String pickerTitle;
    private int pickerFrom;
    private final java.util.ArrayDeque<Object[]> pickerStack = new java.util.ArrayDeque<>(); // {rows, title, from}
    private boolean confirmForget;
    // Speed test (SpeedTest): the run in flight, its live speed/latency, the last error, the results.
    private boolean confirmSpeed; // "something's playing" two-step confirm
    private boolean confirmClear; // "clear history" two-step confirm
    private SpeedTest speedTest;
    private boolean speedRunning;
    private double speedLiveMbps;
    private int speedLivePing;    // -1 until the latency phase finishes
    private String speedError;
    private List<SpeedHistory.Result> speedResults;
    // Button Mapper: waiting for "Press a button" (RemoteAccessibilityService.capture), and why
    // the last button pressed couldn't be added.
    private boolean capturing, shown;
    private String captureNote;
    private final Runnable captureTimeout = () -> {
        RemoteAccessibilityService.capture(null);
        capturing = false;
        captureNote = "Tidak ada yang ditekan: coba lagi";
        refreshRows();
    };
    private String confirmPhone; // Phone remote: the phone whose Forget is waiting for a second OK

    SettingsScreen(Context ctx, FrameLayout root, Executor worker, Host host) {
        this.ctx = ctx;
        this.worker = worker;
        this.host = host;
        dp = ctx.getResources().getDisplayMetrics().density;
        // Warm twilight backdrop: text stays readable over bright wallpapers, which still show through
        // (dimmed) as a preview while picking one.
        root.setBackgroundColor(0xD416111D);

        // Title: [gear] Pengaturan / Category
        LinearLayout title = new LinearLayout(ctx);
        title.setGravity(Gravity.CENTER_VERTICAL);
        ImageView gear = boxedIcon(R.drawable.ic_settings, 0xFFFFB84D, 0x2EFF8A1E, 0x45FFB84D, 14, 12);
        title.addView(gear, new LinearLayout.LayoutParams(px(46), px(46)));
        TextView name = text(28, 600, TEXT);
        name.setText("Pengaturan");
        LinearLayout.LayoutParams nlp = wrap();
        nlp.setMarginStart(px(16));
        title.addView(name, nlp);
        crumb = text(15, 500, 0xFFFFD166);
        LinearLayout.LayoutParams clp = wrap();
        clp.setMarginStart(px(12));
        title.addView(crumb, clp);
        FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.setMargins(px(64), px(44), 0, 0);
        root.addView(title, tlp);

        LinearLayout body = new LinearLayout(ctx);
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT);
        blp.setMargins(px(56), px(112), px(64), px(52));
        root.addView(body, blp);

        // Left: categories.
        LinearLayout cats = new LinearLayout(ctx);
        cats.setOrientation(LinearLayout.VERTICAL);
        // Scrolls when the screen is too short for every category (720p sets at a low density).
        catScroll = new ScrollView(ctx);
        catScroll.setVerticalScrollBarEnabled(false);
        catScroll.setFocusable(false);
        catScroll.setVerticalFadingEdgeEnabled(true);
        catScroll.setFadingEdgeLength(px(24));
        catScroll.addView(cats, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        body.addView(catScroll, new LinearLayout.LayoutParams(px(290), ViewGroup.LayoutParams.MATCH_PARENT));
        for (int i = 0; i < CATS.length; i++) {
            LinearLayout c = new LinearLayout(ctx);
            c.setGravity(Gravity.CENTER_VERTICAL);
            c.setPadding(px(12), 0, px(14), 0);
            int tint = CAT_TINTS[i % CAT_TINTS.length];
            int bg = (tint & 0x00FFFFFF) | 0x26000000;
            int stroke = (tint & 0x00FFFFFF) | 0x40000000;
            ImageView ic = boxedIcon(CAT_ICONS[i], tint, bg, stroke, 10, 8);
            c.addView(ic, new LinearLayout.LayoutParams(px(34), px(34)));
            TextView t = text(15.5f, 500, TEXT);
            t.setText(CATS[i]);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.setMarginStart(px(13));
            c.addView(t, lp);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(50));
            rlp.bottomMargin = px(4);
            cats.addView(c, rlp);
            catViews.add(c);
        }

        // Right: the category's card.
        LinearLayout pane = new LinearLayout(ctx);
        pane.setOrientation(LinearLayout.VERTICAL);
        pane.setBackgroundResource(R.drawable.sys_bg);
        pane.setPadding(px(18), px(16), px(18), px(14));
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        plp.setMarginStart(px(28));
        body.addView(pane, plp);
        LinearLayout head = new LinearLayout(ctx);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(px(6), 0, px(6), 0);
        paneTitle = text(21, 600, TEXT);
        head.addView(paneTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        paneSub = text(13, 400, DIM);
        head.addView(paneSub);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.bottomMargin = px(10);
        pane.addView(head, hlp);
        scroll = new ScrollView(ctx);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setFocusable(false);
        scroll.setVerticalFadingEdgeEnabled(true);
        scroll.setFadingEdgeLength(px(40));
        rowList = new LinearLayout(ctx);
        rowList.setOrientation(LinearLayout.VERTICAL);
        rowList.setPadding(0, px(4), 0, px(16));
        scroll.addView(rowList, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        pane.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        TextView hint = text(12, 500, DIM);
        hint.setText("KEMBALI  tutup     ▲ ▼  pindah     OK  pilih");
        FrameLayout.LayoutParams hl = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.START);
        hl.setMargins(px(64), 0, 0, px(20));
        root.addView(hint, hl);
    }

    // ---------------------------------------------------------------- focus (MainActivity)

    /** Opened on Net traffic (the monitor's notification). */
    void openNetTraffic() {
        cat = NET;
        open();
    }

    /** Dibuka langsung pada satu kategori (tekan lama kartu di beranda). */
    void openAt(int c) {
        if (c >= 0 && c < CATS.length) cat = c;
        open();
    }

    /** Opened from the gear: categories, on the last category used. */
    private android.app.AlertDialog activeDialog;

    void open() {
        shown = true;
        col = 0;
        row = 0;
        picker = null;
        pickerStack.clear();
        confirmForget = false;
        confirmPhone = null;
        render();
    }

    /** Home went behind another app while Settings stayed selected: stop key capture and bandwidth tests. */
    void onPause() {
        RemoteAccessibilityService.editing = false;
        if (capturing) {
            main.removeCallbacks(captureTimeout);
            RemoteAccessibilityService.capture(null);
            capturing = false;
        }
        if (speedTest != null) {
            speedTest.cancel();
            speedTest = null;
            speedRunning = false;
        }
        main.removeCallbacks(speedTick);
        main.removeCallbacks(netTick);
    }

    void onResume() {
        if (!shown) return;
        RemoteAccessibilityService.editing = cat == BUTTONS;
        refreshRows();
    }

    /** Settings closed (or left): Button Mapper works again, and stop waiting for a button. */
    void hidden() {
        shown = false;
        onPause();
        dismissDialog();
        main.removeCallbacksAndMessages(null);
        // Drop heavyweight wallpaper preview thumbnails once Settings closes (reloaded on demand).
        thumbs.clear();
    }

    private void showDialog(android.app.AlertDialog.Builder builder) {
        dismissDialog();
        try {
            activeDialog = builder.show();
        } catch (RuntimeException ignored) {
        }
    }

    private void dismissDialog() {
        if (activeDialog != null) {
            try {
                if (activeDialog.isShowing()) activeDialog.dismiss();
            } catch (RuntimeException ignored) {
            }
            activeDialog = null;
        }
    }

    /** Memory pressure while Home is in background: release cached Settings bitmaps and detached rows. */
    void trimMemory() {
        if (shown) return;
        thumbs.clear();
        teamCrests.clear();
        synchronized (appIcons) {
            appIcons.clear();
        }
        rowList.removeAllViews();
        rowViews.clear();
    }

    /** What the highlight frames. */
    View focused() {
        if (col == 0) return catViews.get(cat);
        return row < rowViews.size() ? rowViews.get(row) : null;
    }

    /** Rows again from current state (e.g. the screen saver switch after a preview). */
    void refreshRows() {
        if (picker != null) return;
        rows = rowsFor(cat);
        render();
    }

    void up() {
        move(-1);
    }

    void down() {
        move(1);
    }

    private void move(int d) {
        confirmForget = false;
        confirmPhone = null;
        confirmSpeed = false;
        confirmClear = false;
        if (col == 0) {
            int c = cat + d;
            if (c < 0 || c >= CATS.length) return;
            cat = c;
            row = 0;
            render();
        } else {
            int r = row + d;
            if (r < 0 || r >= current().size()) return;
            row = r;
            if (picker == null) {
                render(); // rebuilt: a pending "press OK again" goes back to normal
            } else {
                scrollToFocus(); // long lists (zones) aren't rebuilt per key press
                host.onFocusMoved();
                if (inWallpaperList()) host.previewWallpaper(picker.get(row).id);
            }
        }
    }

    void left() {
        if (col == 1) back();
    }

    void right() {
        if (col == 0 && !current().isEmpty()) {
            col = 1;
            row = 0;
            render();
        }
    }

    void select() {
        if (col == 0) {
            right();
            return;
        }
        List<Row> list = current();
        if (row >= list.size()) return;
        act(list.get(row));
    }

    /** Back: picker → rows → categories → (true) close Settings. */
    boolean back() {
        confirmForget = false;
        confirmPhone = null;
        if (picker != null) {
            closePicker();
            return false;
        }
        if (col == 1) {
            col = 0;
            render();
            return false;
        }
        return true;
    }

    // ---------------------------------------------------------------- actions

    private void act(Row r) {
        switch (r.type) {
            case TOGGLE:
                if (r.on != null) r.action.run();
                else LauncherSettings.setFlag(ctx, r.key, !LauncherSettings.flag(ctx, r.key));
                break;
            case CHOICE: {
                int now = LauncherSettings.choice(ctx, r.key), i = 0;
                for (int n = 0; n < r.values.length; n++) if (r.values[n] == now) i = n;
                LauncherSettings.setChoice(ctx, r.key, r.values[(i + 1) % r.values.length]);
                break;
            }
            case PICKER:
            case ACTION:
            case CHECK:
                if (r.action != null) r.action.run();
                break;
            default:
                return; // INFO: nothing to do
        }
        if (picker == null) rows = rowsFor(cat);
        render();
    }

    private void openPicker(String title, List<Row> items, int focus) {
        if (picker != null) pickerStack.push(new Object[] {picker, pickerTitle, pickerFrom});
        pickerFrom = row;
        pickerTitle = title;
        picker = items;
        row = Math.max(0, Math.min(focus, items.size() - 1));
        render();
    }

    @SuppressWarnings("unchecked")
    private void closePicker() {
        if (inWallpaperList()) host.previewWallpaper(null); // left without OK: back to the saved one
        if (!pickerStack.isEmpty()) { // back to the picker under it, on the row it was opened from
            Object[] under = pickerStack.pop();
            row = pickerFrom;
            picker = (List<Row>) under[0];
            pickerTitle = (String) under[1];
            pickerFrom = (Integer) under[2];
            render();
            return;
        }
        picker = null;
        row = pickerFrom;
        rows = rowsFor(cat);
        render();
    }

    private List<Row> current() {
        return picker != null ? picker : rows;
    }

    // ---------------------------------------------------------------- rows per category

    /**
     * Net traffic: Start or Stop capture (with what it's doing now, and a spinner while it starts or
     * stops), Clear history (on or off), two short notes, then the latest connections, newest
     * first (TrafficMonitor). Drawing them on the Globe is the Globe's own layer switch (Screen saver).
     */
    private void netRows(List<Row> out) {
        if (TrafficMonitor.stopping && !TrafficMonitor.running && !TrafficMonitor.preparing) TrafficMonitor.stopping = false;
        boolean busy = TrafficMonitor.running || TrafficMonitor.preparing;
        Row capture = new Row(ACTION, busy ? "Hentikan pantauan" : "Mulai pantau");
        capture.busy = TrafficMonitor.preparing || TrafficMonitor.stopping;
        // What it's doing (the value on the right already says On or Off); with nothing to say, what it is.
        boolean pro = Aktivasi.cekStatus(ctx) == Aktivasi.Status.AKTIF;
        capture.sub = !TrafficMonitor.status.isEmpty() ? TrafficMonitor.status
                : pro ? "Lihat ke mana aplikasi TV terhubung" : "Fitur Pro — aktifkan di Tentang → Aktivasi";
        capture.value = () -> TrafficMonitor.stopping ? "Menghentikan…" : TrafficMonitor.preparing ? "Memulai…"
                : TrafficMonitor.running ? "Aktif" : "Nonaktif";
        capture.action = () -> {
            if (TrafficMonitor.stopping) return; // already on its way
            if (TrafficMonitor.running || TrafficMonitor.preparing) {
                TrafficMonitor.stop(ctx);
            } else if (!pro) {
                showProDialog("Pantau jaringan adalah fitur Pro",
                        "Aktifkan SwadayaTV untuk memakai fitur Pantau jaringan. "
                                + "Semua fitur lain — launcher, remote HP, Globe — tetap gratis. "
                                + "Aktivasi ini juga bentuk dukungan untuk pengembang.");
            } else {
                host.startNetTraffic();
            }
            refreshRows();
        };
        out.add(capture);

        // "Selalu aktif": capture comes back on its own when the TV starts (TrafficMonitor
        // .maybeAutoStart, called by the foreground service). Switching it on starts capture
        // now too, through the host, so a first-time VPN approval is asked here, once.
        Row always = new Row(TOGGLE, "Selalu aktif");
        always.sub = "Monitor jalan sendiri tiap TV menyala, tanpa menekan Mulai pantau lagi"
                + (pro ? "" : " · Fitur Pro");
        always.on = () -> LauncherSettings.flag(ctx, LauncherSettings.TRAFFIC_ALWAYS_ON);
        always.action = () -> {
            boolean cur = LauncherSettings.flag(ctx, LauncherSettings.TRAFFIC_ALWAYS_ON);
            if (!cur && !pro) {
                showProDialog("Pantau jaringan adalah fitur Pro",
                        "Aktifkan SwadayaTV untuk memakai fitur Pantau jaringan. "
                                + "Semua fitur lain — launcher, remote HP, Globe — tetap gratis. "
                                + "Aktivasi ini juga bentuk dukungan untuk pengembang.");
                return;
            }
            boolean on = !cur;
            LauncherSettings.setFlag(ctx, LauncherSettings.TRAFFIC_ALWAYS_ON, on);
            if (on && !TrafficMonitor.running && !TrafficMonitor.preparing) host.startNetTraffic();
            refreshRows();
        };
        out.add(always);

        List<TrafficHistory.Entry> entries = TrafficMonitor.HISTORY.snapshot(android.os.SystemClock.elapsedRealtime());
        // Always there, capture on or off: while capturing, the list starts again from now.
        Row clear = new Row(ACTION, "Hapus riwayat");
        clear.sub = entries.isEmpty() ? "Belum ada yang perlu dihapus" : "Lupakan koneksi di bawah ini";
        clear.action = () -> {
            TrafficMonitor.clear();
            if (!TrafficMonitor.running && !TrafficMonitor.preparing) TrafficMonitor.status = "Riwayat dihapus";
            refreshRows();
        };
        out.add(clear);

        Row how = new Row(INFO, "Cara kerjanya");
        how.sub = "VPN lokal di TV ini: tanpa server luar, tidak ada yang didekripsi, tidak ada konten yang disimpan. Negara bersifat perkiraan";
        how.heading = "Tentang";
        out.add(how);
        Row know = new Row(INFO, "Perlu diketahui");
        know.sub = "Memakai satu-satunya slot VPN TV. Memulai atau menghentikan bisa menyambung ulang stream sesaat. Mulai pertama mengunduh sekitar 30 KB";
        out.add(know);

        // Private DNS (DnsProviders): Android's own DNS-over-TLS, written straight into
        // Settings.Global — the same place Android Settings writes — so it applies to every
        // app, survives reboots, and the home System card reads it back from there.
        Row dns = new Row(PICKER, "DNS Pribadi");
        dns.heading = "Jaringan";
        dns.sub = "DNS terenkripsi (DNS-over-TLS) untuk semua aplikasi di TV"
                + (DnsProviders.canWrite(ctx) ? ""
                        : " · Perlu WRITE_SECURE_SETTINGS dari setup untuk mengubah");
        dns.value = () -> DnsProviders.currentLabel(ctx);
        dns.action = this::openDnsPicker;
        out.add(dns);

        Map<String, String> where = new HashMap<>();
        for (TrafficMonitor.Destination d : TrafficMonitor.destinations) {
            if (d.country != null) where.put(d.entry.ip, d.country.name);
        }
        String heading = "30 menit terakhir · " + entries.size() + " koneksi";
        if (entries.isEmpty()) {
            Row none = new Row(INFO, "Belum ada koneksi");
            none.sub = busy ? "Koneksi muncul di sini saat aplikasi TV online" : "Mulai pantau, lalu pakai TV seperti biasa";
            none.heading = heading;
            out.add(none);
            return;
        }
        long elapsed = android.os.SystemClock.elapsedRealtime();
        for (int i = 0; i < entries.size() && i < 40; i++) {
            TrafficHistory.Entry e = entries.get(i);
            String country = where.get(e.ip);
            Row r = new Row(ACTION, e.app + " → " + (country != null ? country : "tidak diketahui"));
            long at = System.currentTimeMillis() - Math.max(0, elapsed - e.lastSeen);
            // The server's name when the connection gave one, else its address.
            String server = e.hosts.isEmpty() ? e.ip + ":" + e.port : e.hosts.get(e.hosts.size() - 1);
            r.sub = waktuSingkat(at) + " · " + server
                    + " · " + e.connections + " kali";
            r.value = () -> "↓ " + TrafficMonitor.bytes(e.received) + "  ↑ " + TrafficMonitor.bytes(e.sent);
            String place = country;
            r.action = () -> openConnection(e, place);
            r.id = "net:" + e.uid + "|" + e.protocol + "|" + e.ip + "|" + e.port; // focus follows it when the list re-sorts
            if (i == 0) r.heading = heading;
            out.add(r);
        }
    }

    /** OK on a connection: everything known about it, as a list (Back returns). */
    private void openConnection(TrafficHistory.Entry e, String country) {
        List<Row> items = new ArrayList<>();
        items.add(detail("Aplikasi", e.app, null));
        String[] pkgs = e.uid < 0 ? null : ctx.getPackageManager().getPackagesForUid(e.uid);
        if (pkgs == null || pkgs.length == 0) {
            items.add(detail("Paket", "Tidak diketahui", e.uid >= 0 ? "ID pengguna Android " + e.uid : null));
        } else if (pkgs.length == 1) {
            items.add(detail("Paket", pkgs[0], null));
        } else {
            java.util.Arrays.sort(pkgs);
            StringBuilder few = new StringBuilder();
            for (int i = 0; i < pkgs.length && i < 6; i++) few.append(i > 0 ? ", " : "").append(pkgs[i]);
            if (pkgs.length > 6) few.append(", …");
            items.add(detail("Paket", "Dipakai bersama oleh " + pkgs.length + " aplikasi",
                    "Android tidak bisa tahu aplikasi mana yang terhubung: " + few));
        }
        boolean tls = "TLS".equals(e.kind), quic = "QUIC".equals(e.kind), dot = "DNS over TLS".equals(e.kind);
        String hostNote = e.hosts.isEmpty()
                ? quic ? "QUIC mengenkripsinya" : dot ? "DNS Pribadi: pencariannya sendiri terenkripsi"
                : "Aplikasi tidak mengirimkannya (mungkin terhubung lewat alamat)"
                : e.hosts.size() > 1 ? "Nama yang terlihat di alamat ini (terbaru di akhir)" : null;
        items.add(detail("Server", e.hosts.isEmpty() ? "Tidak terlihat" : TextUtils.join(", ", e.hosts), hostNote));
        items.add(detail("Alamat", e.ip + ":" + e.port + (e.protocol == 6 ? " · TCP" : e.protocol == 17 ? " · UDP" : ""),
                service(e.port)));
        String kind = e.kind == null ? (e.protocol == 17 ? "UDP" : "TCP") + ", tidak dikenali"
                : tls ? "HTTPS (TLS)" + (e.request != null ? " · meminta " + e.request : "")
                : quic ? "QUIC (HTTP/3)" : e.kind;
        items.add(detail("Protokol", kind, null));
        if ("HTTP".equals(e.kind) && e.request != null) {
            items.add(detail("Permintaan", e.request, "HTTP biasa: baris permintaannya terlihat; datanya tidak disimpan"));
        } else if ("DNS".equals(e.kind) && e.request != null) {
            items.add(detail("Dicari", e.request, "DNS biasa"));
        } else {
            items.add(detail("Permintaan", "Terenkripsi", tls || quic || dot
                    ? "HTTPS menyembunyikan jalur dan data: hanya nama server yang dikirim terbuka" : null));
        }
        items.add(detail("Negara", country != null ? country : "Tidak diketahui", "Perkiraan, dari alamat IP"));
        long now = android.os.SystemClock.elapsedRealtime(), wall = System.currentTimeMillis();
        SimpleDateFormat t = new SimpleDateFormat(LauncherSettings.use24h(ctx) ? "HH.mm.ss" : "h.mm.ss", LOCALE_ID);
        String first = e.firstSeen < 0 ? "—" : t.format(new Date(wall - Math.max(0, now - e.firstSeen)));
        items.add(detail("Terlihat", first + " – " + t.format(new Date(wall - Math.max(0, now - e.lastSeen))),
                e.connections + " koneksi dimulai" + " dalam 30 menit terakhir"));
        items.add(detail("Data", "↓ " + TrafficMonitor.bytes(e.received) + "  ↑ " + TrafficMonitor.bytes(e.sent),
                "Diterima dan dikirim, termasuk overhead protokol"));
        openPicker(e.app, items, 0);
    }

    private static Row detail(String label, String value, String sub) {
        Row r = new Row(INFO, label);
        r.value = () -> value;
        r.sub = sub;
        return r;
    }

    /** What a well-known port usually is, or null. */
    private static String service(int port) {
        switch (port) {
            case 443: return "Port 443: HTTPS";
            case 80: return "Port 80: HTTP";
            case 853: return "Port 853: DNS over TLS";
            case 53: return "Port 53: DNS";
            case 5228: case 5229: case 5230: return "Layanan Google Play (notifikasi)";
            case 8008: case 8009: return "Google Cast";
            case 123: return "Port 123: waktu (NTP)";
            default: return null;
        }
    }

    /**
     * While Net traffic is on screen, its rows follow the monitor: every half second while it starts
     * or stops, else every NET_REFRESH_MS; rebuilt only when something changed, so the spinner
     * keeps turning instead of restarting.
     */
    private final Runnable netTick = new Runnable() {
        @Override
        public void run() {
            if (cat != NET || picker != null || !rowList.isShown()) return;
            if (netState().equals(netShown)) {
                main.postDelayed(this, netBusy() ? 500 : NET_REFRESH_MS);
                return;
            }
            // Newest first means the list re-sorts: keep the focus on the same connection.
            String keep = col == 1 && row < rows.size() ? rows.get(row).id : null;
            rows = rowsFor(cat);
            if (keep != null) {
                for (int i = 0; i < rows.size(); i++) {
                    if (keep.equals(rows.get(i).id)) {
                        row = i;
                        break;
                    }
                }
            }
            render(); // posts the next tick
        }
    };
    private String netShown = "";

    /** While a speed test runs, the rows (the live number) refresh a couple of times a second. */
    private final Runnable speedTick = new Runnable() {
        @Override
        public void run() {
            if (cat != SPEED || picker != null || !rowList.isShown() || !speedRunning) return;
            refreshRows(); // render() posts the next tick while speedRunning
        }
    };

    private static boolean netBusy() {
        return TrafficMonitor.preparing || TrafficMonitor.stopping;
    }

    /** What the Net traffic rows show, in one string: a change means rebuild. */
    private static String netState() {
        long bytes = 0;
        List<TrafficHistory.Entry> e = TrafficMonitor.HISTORY.snapshot(android.os.SystemClock.elapsedRealtime());
        for (TrafficHistory.Entry x : e) bytes += x.sent + x.received;
        return TrafficMonitor.running + "|" + TrafficMonitor.preparing + "|" + TrafficMonitor.stopping + "|"
                + TrafficMonitor.status + "|" + e.size() + "|" + bytes + "|" + TrafficMonitor.destinations.size();
    }

    // ---------------------------------------------------------------- Speed test

    /**
     * Settings → Speed test (SpeedTest): a Run row with the live download speed, the last run's
     * latency, and the last 10 results (SpeedHistory) to compare. It always tests against fast.com.
     */
    private void speedRows(List<Row> out) {
        if (speedResults == null) speedResults = SpeedHistory.load(ctx);
        SpeedHistory.Result last = speedResults.isEmpty() ? null : speedResults.get(0);

        out.add(detail("Tes dari", SpeedTest.SOURCE,
                "Tes kecepatan Netflix, sering disajikan dari cache ISP-mu"));

        Row run = new Row(ACTION, speedRunning ? "Menguji…" : "Jalankan tes kecepatan");
        if (speedRunning) {
            if (speedLivePing < 0) {
                run.sub = "Mengukur latensi…";
                run.value = () -> "…";
            } else {
                run.sub = "Mengukur unduhan… tinggalkan halaman ini untuk berhenti";
                run.value = () -> speedLiveMbps <= 0 ? speedLivePing + " ms"
                        : String.format(LOCALE_ID, "%.1f Mbps", speedLiveMbps);
            }
        } else if (confirmSpeed) {
            run.sub = "Ada yang sedang diputar — tes bisa membuatnya tersendat. Tekan OK lagi untuk tetap menjalankan";
            run.value = () -> "Jalankan?";
        } else {
            run.sub = speedError != null ? speedError
                    : last == null ? "Kecepatan unduh dan latensi" : "Terakhir dijalankan " + speedAgo(last.timeMs);
            run.value = () -> last == null ? "" : String.format(LOCALE_ID, "%.0f Mbps", last.downMbps);
        }
        run.action = this::runSpeedTest;
        out.add(run);

        if (!speedRunning && last != null) {
            out.add(detail("Latensi", last.pingMs + " ms", "Jeda sebelum video mulai; makin rendah makin responsif"));
        }

        if (!speedResults.isEmpty()) {
            for (int i = 0; i < speedResults.size(); i++) {
                SpeedHistory.Result r = speedResults.get(i);
                Row h = new Row(INFO, String.format(LOCALE_ID, "%.1f Mbps · %d ms", r.downMbps, r.pingMs));
                if (i == 0) h.heading = "Riwayat";
                String net = r.ethernet ? "Ethernet" : r.netName.isEmpty() ? "Wi-Fi" : "Wi-Fi (" + r.netName + ")";
                h.sub = (r.source.isEmpty() ? "" : r.source + " · ") + net + " · " + speedAgo(r.timeMs);
                out.add(h);
            }
            Row clear = new Row(ACTION, confirmClear ? "Tekan OK lagi untuk menghapus riwayat" : "Hapus riwayat");
            clear.action = () -> {
                if (!confirmClear) {
                    confirmClear = true;
                    refreshRows();
                    return;
                }
                confirmClear = false;
                speedResults.clear();
                SpeedHistory.save(ctx, speedResults);
                refreshRows();
            };
            out.add(clear);
        }
    }

    private void runSpeedTest() {
        if (speedRunning) return;
        android.media.AudioManager am = ctx.getSystemService(android.media.AudioManager.class);
        if (!confirmSpeed && am != null && am.isMusicActive()) { // radio, a video: warn before saturating
            confirmSpeed = true;
            refreshRows();
            return;
        }
        confirmSpeed = false;
        speedError = null;
        speedRunning = true;
        speedLiveMbps = 0;
        speedLivePing = -1;
        if (speedResults == null) speedResults = SpeedHistory.load(ctx);
        refreshRows();
        speedTest = new SpeedTest();
        speedTest.start(new SpeedTest.Listener() {
            @Override
            public void onLatency(int ms) {
                speedLivePing = ms;
            }

            @Override
            public void onProgress(double m) {
                speedLiveMbps = m; // the tick shows it
            }

            @Override
            public void onResult(double down, int ping) {
                speedRunning = false;
                speedTest = null;
                speedLiveMbps = down;
                SysInfo.Net n = SysInfo.network(ctx);
                SpeedHistory.add(speedResults, new SpeedHistory.Result(System.currentTimeMillis(), SpeedTest.SOURCE, down, ping,
                        n.ethernet, n.name), SpeedHistory.MAX);
                SpeedHistory.save(ctx, speedResults);
                refreshRows();
            }

            @Override
            public void onError(String message) {
                speedRunning = false;
                speedTest = null;
                speedError = message;
                refreshRows();
            }
        });
    }

    private static String speedAgo(long timeMs) {
        return relatifId(timeMs, System.currentTimeMillis());
    }

    private String waktuSingkat(long epochMs) {
        return new SimpleDateFormat(LauncherSettings.use24h(ctx) ? "HH.mm" : "h.mm", LOCALE_ID)
                .format(new Date(epochMs));
    }

    private static String relatifId(long pastMs, long nowMs) {
        long diffMin = Math.max(0L, nowMs - pastMs) / 60_000L;
        if (diffMin < 1) return "baru saja";
        if (diffMin < 60) return diffMin + " menit lalu";
        long jam = diffMin / 60L;
        if (jam < 24) return jam + " jam lalu";
        long hari = jam / 24L;
        return hari + " hari lalu";
    }

    private List<Row> rowsFor(int c) {
        List<Row> out = new ArrayList<>();
        switch (c) {
            case HOME: homeRows(out); break;
            case PRAYER: prayerRows(out); break;
            case WEATHER: weatherRows(out); break;
            case SAVER: saverRows(out); break;
            case NET: netRows(out); break;
            case USAGE: usageRows(out); break;
            case ALERTS: alertRows(out); break;
            case STATUS: statusRows(out); break;
            case REMOTE: remoteRows(out); break;
            case BUTTONS: buttonRows(out); break;
            case HIDDEN: hiddenRows(out); break;

            case SPEED: speedRows(out); break;
            case MISC: miscRows(out); break;
            default: aboutRows(out); break;
        }
        return out;
    }

    /**
     * The TV's screen saver (ScreenSaver): on/off, which one (OK cycles Prayer time → Live log →
     * Globe → the TV's others), a preview, and with Globe chosen, a switch for each of its layers. Some TVs can't open their screen-saver page from another
     * app, so with WRITE_SECURE_SETTINGS SwadayaTV sets it itself; without, it opens the TV's Settings.
     */
    private void saverRows(List<Row> out) {
        android.content.ComponentName current = ScreenSaver.current(ctx);
        String name = ScreenSaver.label(ctx, current);
        if (ScreenSaver.canSet(ctx)) {
            Row on = new Row(TOGGLE, "Penjaga layar");
            on.sub = "Mulai saat TV sudah diam beberapa saat";
            on.on = () -> ScreenSaver.enabled(ctx);
            on.action = () -> ScreenSaver.setEnabled(ctx, !ScreenSaver.enabled(ctx));
            out.add(on);
            Row show = new Row(PICKER, "Tampilkan");
            // What the chosen one shows, so the row explains itself as OK cycles.
            String what = ScreenSaver.prayer(ctx).equals(current) ? "Jam besar, tanggal, dan waktu salat"
                    : ScreenSaver.log(ctx).equals(current) ? "Log langsung TV, bergulir di layar hitam"
                    : ScreenSaver.globe(ctx).equals(current) ? "Bumi saat ini, dengan titik-titik langsung. Panah memutarnya"
                    : "Salah satu penjaga layar bawaan TV";
            show.sub = what;
            show.value = () -> name;
            show.action = () -> ScreenSaver.next(ctx);
            out.add(show);
        } else {
            Row pick = new Row(ACTION, "Pilih penjaga layar");
            pick.sub = "Di Pengaturan TV: \"Waktu salat\" (jam dan waktu salat), \"Log langsung\" atau \"Globe\"";
            pick.value = () -> name;
            pick.action = host::openScreenSaverSettings;
            out.add(pick);
        }
        Row now = new Row(ACTION, "Mulai sekarang");
        now.sub = "Pratinjau: tombol apa pun mengakhirinya";
        now.action = host::startScreenSaver;
        out.add(now);
        if (ScreenSaver.globe(ctx).equals(current)) {
            Row turning = choice(LauncherSettings.GLOBE_SPIN, "Putaran",
                    "Satu putaran tiap 2 menit, atau kecepatan asli Bumi",
                    new int[]{LauncherSettings.SPIN_TWO_MINUTES, LauncherSettings.SPIN_REAL_TIME},
                    new String[]{"Tiap 2 menit", "Waktu nyata"});
            turning.heading = "Globe";
            out.add(turning);
            out.add(toggle(LauncherSettings.GLOBE_PRAYER_LINES, "Garis waktu salat", "Di mana sedang Maghrib dan Subuh sekarang"));
            out.add(toggle(LauncherSettings.GLOBE_MAKKAH, "Makkah dan kiblat", "Ka'bah, dan arah ke sana dari zonamu"));
            out.add(toggle(LauncherSettings.GLOBE_ZONE, "Zonamu", "Di mana zona salatmu berada"));
            out.add(toggle(LauncherSettings.GLOBE_CITY_LIGHTS, "Lampu kota", "Lampu di sisi malam"));
            out.add(toggle(LauncherSettings.GLOBE_GLINT, "Kilau matahari", "Pantulan matahari di laut"));
            out.add(toggle(LauncherSettings.GLOBE_RIM, "Tepi cahaya matahari", "Atmosfer bersinar lebih terang di sisi matahari"));
            out.add(toggle(LauncherSettings.GLOBE_SNOW, "Salju dan es laut", "Dari NASA, harian"));
            out.add(toggle(LauncherSettings.GLOBE_SKY, "Langit", "Matahari, Bulan sesuai fasenya, bintang asli, dan objek langit dalam"));
            out.add(toggle(LauncherSettings.GLOBE_CLOUDS, "Awan", "Dari satelit cuaca, tiap 3 jam"));
            out.add(toggle(LauncherSettings.GLOBE_WIND, "Angin", "Garis bergerak: angin dekat permukaan tanah, prakiraan NOAA"));
            out.add(toggle(LauncherSettings.GLOBE_AURORA, "Aurora", "Prakiraan NOAA, tiap 15 menit"));
            out.add(toggle(LauncherSettings.GLOBE_EDITS, "Editan peta", "Editan OpenStreetMap saat orang menyimpannya"));
            out.add(toggle(LauncherSettings.GLOBE_QUAKES, "Gempa bumi", "Magnitudo 2,5 ke atas, sehari terakhir"));
            out.add(toggle(LauncherSettings.GLOBE_ISS, "ISS", "Stasiun Luar Angkasa Internasional"));
            out.add(toggle(LauncherSettings.GLOBE_TIANGONG, "Tiangong", "Stasiun luar angkasa Tiongkok"));
            out.add(toggle(LauncherSettings.GLOBE_HUBBLE, "Hubble", "Teleskop Luar Angkasa Hubble"));
            out.add(toggle(LauncherSettings.GLOBE_COUNTRIES, "Negara",
                    "Bendera dan nama negara sesekali, dan saat kamu berhenti memutar"));
            out.add(toggle(LauncherSettings.GLOBE_TRAFFIC, "Koneksi internet",
                    "Rute dari Pengaturan → Pantau jaringan"));
            out.add(toggle(LauncherSettings.GLOBE_LEGEND, "Legenda", "Arti tiap warna dan ikon, dengan editan dan gempa terbaru"));
        }
    }

    private void prayerRows(List<Row> out) {
        out.add(toggle(LauncherSettings.SHOW_PRAYER, "Kartu salat", "Lima waktu salat hari ini di beranda"));
        String zone = LauncherSettings.zone(ctx);
        boolean auto = LauncherSettings.zoneAuto(ctx);
        String[] z = RemoteSettings.zoneEntry(ctx, zone);
        String label = WeatherPanel.zoneLabel(ctx, zone);
        Row r = new Row(PICKER, "Zona");
        r.sub = z != null ? z[0] + " · " + z[2] : "Waktu salat Kemenag (Aladhan)";
        r.value = () -> auto ? "Otomatis (" + label + ")" : label;
        r.action = this::openZonePicker;
        out.add(r);
        out.add(toggle(LauncherSettings.AZAN, "Azan", "Memutar azan dan menampilkan banner di tiap waktu salat, selama TV menyala"));
        out.add(toggle(LauncherSettings.PRAYER_SUBUH_OFFSET, "Subuh Muhammadiyah (+8 mnt)", "Menambah 8 menit ke waktu salat Subuh"));
        out.add(choice(LauncherSettings.PRAYER_REMINDER, "Pengingat sebelum salat",
                "Banner di atas aplikasi apa pun, tanpa suara, selama TV menyala",
                new int[] {0, 5, 10, 15, 30}, new String[] {"Nonaktif", "5 mnt", "10 mnt", "15 mnt", "30 mnt"}));
        Row test = new Row(ACTION, "Putar azan sekarang");
        test.sub = "Dengarkan dan cek volumenya";
        test.action = LauncherSettings::playAzanNow;
        out.add(test);
    }

    /** The Weather card: on/off and the BMKG city (Auto: the city nearest the TV). */
    private void weatherRows(List<Row> out) {
        out.add(toggle(LauncherSettings.SHOW_WEATHER, "Kartu cuaca",
                "Prakiraan dan kualitas udara hari ini di beranda"));
        List<Weather.Place> places = WeatherPanel.places(ctx);
        Weather.Place place = WeatherPanel.place(ctx, places);
        boolean auto = LauncherSettings.weatherPlace(ctx).isEmpty();
        Row loc = new Row(PICKER, "Lokasi");
        loc.sub = place != null ? "Prakiraan BMKG untuk kota ini · " + place.type()
                : "Prakiraan BMKG. Otomatis: kota terdekat dari TV-mu";
        loc.value = () -> place == null ? "Otomatis" : auto ? "Otomatis (" + place.name + ")" : place.name;
        loc.action = this::openPlacePicker;
        out.add(loc);
    }

    private void usageRows(List<Row> out) {
        out.add(choice(LauncherSettings.WEEK_START, "Minggu dimulai hari", "Dihitung sejak hari itu sampai hari ini",
                new int[] {1, 7}, new String[] {"Senin", "Minggu"}));
        Row ex = new Row(PICKER, "Kecualikan");
        ex.sub = "Tidak tampil di kartu, seperti TV Langsung (itu hanya layar HDMI dan antena)";
        int n = LauncherSettings.usageExcludedPresent(ctx).size();
        ex.value = () -> n == 1 ? "1 aplikasi" : n + " aplikasi";
        ex.action = this::openUsagePicker;
        out.add(ex);
    }

    private void homeRows(List<Row> out) {
        out.add(toggle(LauncherSettings.LIGHT_MODE, "Mode Enteng",
                "Buat TV RAM kecil: kartu cuaca, sepak bola, dan sistem tidak dimuat, efek cuaca dan wallpaper video mati, animasi berhenti. Musik latar tetap jalan"));
        out.add(choice(LauncherSettings.CLOCK, "Jam", "Format 24 jam standar Indonesia, atau ikuti pengaturan TV",
                new int[] {LauncherSettings.CLOCK_24, LauncherSettings.CLOCK_AUTO, LauncherSettings.CLOCK_12},
                new String[] {"24 jam", "Otomatis", "12 jam"}));
        Row un = new Row(ACTION, "Nama pengguna");
        un.sub = "Ditampilkan pada sapaan di beranda";
        un.value = () -> {
            String n = LauncherSettings.userName(ctx);
            return n.isEmpty() ? "Tidak ada" : n;
        };
        un.action = () -> {
            android.widget.EditText input = new android.widget.EditText(ctx);
            input.setText(LauncherSettings.userName(ctx));
            showDialog(new android.app.AlertDialog.Builder(ctx)
                    .setTitle("Nama pengguna")
                    .setView(input)
                    .setPositiveButton("Simpan", (d, w) -> LauncherSettings.setUserName(ctx, input.getText().toString()))
                    .setNegativeButton("Batal", null));
        };
        out.add(un);
        out.add(choice(LauncherSettings.APPS_PER_ROW, "Aplikasi per baris", "Dock dan daftar aplikasi. Makin banyak aplikasi, ubin makin kecil",
                new int[] {5, 6, 7}, new String[] {"5", "6", "7"}));
        out.add(toggle(LauncherSettings.SHOW_SYSTEM, "Kartu sistem", "CPU, RAM, penyimpanan, jaringan, dan debugging USB"));
        out.add(toggle(LauncherSettings.SHOW_NOW, "Kartu Sedang Diputar", "Sampul, judul, dan kontrol saat ada yang diputar"));
        out.add(toggle(LauncherSettings.SHOW_SOCCER, "Kartu sepak bola", "Klasemen liga pilihanmu"));
        out.add(toggle(LauncherSettings.SHOW_DAILY, "Kartu harian", "Ayat Al-Qur'an dan doa harian di beranda"));
        {
            int[] ids = new int[SoccerData.LEAGUES.length];
            String[] names = new String[SoccerData.LEAGUES.length];
            for (int i = 0; i < SoccerData.LEAGUES.length; i++) { ids[i] = SoccerData.LEAGUES[i].id; names[i] = SoccerData.LEAGUES[i].name; }
            out.add(choice(LauncherSettings.SOCCER_LEAGUE, "Liga sepak bola", "Klasemen liga mana yang ditampilkan", ids, names));
        }
        Row ft = new Row(PICKER, "Tim favorit");
        ft.sub = "Sorot tim ini di klasemen & jadwalnya — pilih dari daftar tim liganya, tidak perlu mengetik";
        ft.value = () -> {
            String t = LauncherSettings.soccerTeam(ctx);
            return t.isEmpty() ? "Tidak ada" : t;
        };
        ft.action = this::openTeamPicker;
        out.add(ft);
        out.add(choice(LauncherSettings.WALL_DIM, "Redup wallpaper", "Seberapa gelap wallpaper di belakang kartu",
                new int[] {0, 1, 2, 3}, new String[] {"Nonaktif", "Rendah", "Sedang", "Tinggi"}));
        Row w = new Row(PICKER, "Wallpaper");
        w.sub = "Foto harian Bing, foto bawaan, video, atau fotomu sendiri";
        String name = wallpaperName(ctx, LauncherSettings.wallpaper(ctx));
        w.value = () -> name;
        w.action = this::openWallpaperPicker;
        out.add(w);
        out.add(toggle(LauncherSettings.WEATHER_FX, "Efek cuaca", "Hujan, petir, dan kabut tipis, sesuai kondisi di luar"));
        Row rw = new Row(ACTION, "Wallpaper dari HP");
        boolean pro = Aktivasi.cekStatus(ctx) == Aktivasi.Status.AKTIF;
        rw.sub = pro ? "Pindai kode QR dan masukkan kode yang tampil di TV"
                : "Fitur Pro — aktifkan di Tentang → Aktivasi";
        rw.action = () -> {
            if (!pro) {
                showProDialog("Foto sendiri adalah fitur Pro",
                        "Aktifkan SwadayaTV untuk memakai foto sendiri sebagai wallpaper. "
                                + "Foto harian Bing dan foto bawaan tetap gratis.");
            } else {
                ctx.startActivity(new android.content.Intent(ctx, RemoteWallpaperActivity.class)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
            }
        };
        out.add(rw);
    }

    /** The name the wallpaper row shows (also the phone remote's). */
    static String wallpaperName(Context ctx, String choice) {
        if (Wallpapers.CUSTOM.equals(choice)) return "Fotomu sendiri";
        if (Wallpapers.BING.equals(choice)) return "Bing harian";
        if (LiveWallpapers.AUTO.equals(choice)) return "Ikut cuaca";
        String liveId = LiveWallpapers.liveId(choice);
        if (liveId != null) {
            LiveWallpapers.Entry e = LiveWallpapers.entry(LiveWallpapers.katalogCache(ctx), liveId);
            return e != null ? e.title : "Video";
        }
        String videoFile = LiveWallpapers.fileName(choice);
        if (videoFile != null) return baseName(videoFile);
        if (choice.startsWith(Wallpapers.FILE)) return baseName(choice.substring(Wallpapers.FILE.length()));
        Wallpapers.Photo p = Wallpapers.photo(choice);
        return p != null ? p.name : "Tidak ada";
    }

    private void alertRows(List<Row> out) {
        out.add(toggle(LauncherSettings.ALERT_UPDATE, "Pembaruan SwadayaTV", "Diperiksa sekali sehari"));
        out.add(toggle(LauncherSettings.ALERT_PLAY, "Pembaruan Play Store", "Aplikasi yang menunggu pembaruan, diperiksa tiap jam"));
        out.add(toggle(LauncherSettings.ALERT_HDMI, "Perangkat HDMI baru", "Perangkat yang muncul lewat HDMI-CEC"));
        out.add(toggle(LauncherSettings.ALERT_BT, "Perangkat Bluetooth", "Terhubung atau terputus (bukan remote TV)"));
        out.add(toggle(LauncherSettings.NET_BANNER, "Status koneksi",
                "Wi-Fi terhubung, terputus, atau tanpa internet, di atas aplikasi apa pun"));
        out.add(toggle(LauncherSettings.ALERT_MEMORY, "Memori rendah", "Saat pemakaian RAM melewati batas di bawah ini"));
        out.add(choice(LauncherSettings.MEMORY_LEVEL, "Batas memori rendah", "Memberi tahu lagi setelah turun 5 poin di bawahnya",
                new int[] {80, 85, 90}, new String[] {"80 %", "85 %", "90 %"}));
    }

    private void statusRows(List<Row> out) {
        out.add(toggle(LauncherSettings.STATUS_BAR, "Tampilkan di atas aplikasi",
                "Bar tipis di atas semua aplikasi, tidak pernah di beranda"));
        // Each pill its own switch and its own slot; moving one onto another's slot swaps them.
        out.add(toggle(LauncherSettings.STATUS_SPEED_SHOW, "Kecepatan jaringan",
                "Laju unduh dan unggah saat ini"));
        out.add(choice(LauncherSettings.STATUS_SPEED_POS, "Posisi kecepatan",
                "Ujung mana pil ini duduk — bertukar tempat dengan pil yang di sana",
                OverlayPills.POS_VALUES, OverlayPills.POS_NAMES));
        out.add(toggle(LauncherSettings.STATUS_UPTIME_SHOW, "Waktu aktif",
                "Sudah berapa lama TV menyala"));
        out.add(choice(LauncherSettings.STATUS_UPTIME_POS, "Posisi waktu aktif",
                "Ujung mana pil ini duduk — bertukar tempat dengan pil yang di sana",
                OverlayPills.POS_VALUES, OverlayPills.POS_NAMES));
        out.add(toggle(LauncherSettings.STATUS_CLOCK_SHOW, "Jam",
                "Jam dengan detik"));
        out.add(choice(LauncherSettings.STATUS_CLOCK_POS, "Posisi jam",
                "Ujung mana pil ini duduk — bertukar tempat dengan pil yang di sana",
                OverlayPills.POS_VALUES, OverlayPills.POS_NAMES));
        out.add(choice(LauncherSettings.STATUS_POS, "Posisi bar", "Tepi atas atau bawah layar",
                StatusOverlay.POS_VALUES, StatusOverlay.POS_NAMES));
        out.add(choice(LauncherSettings.STATUS_SIZE, "Ukuran teks", "Sangat kecil 10, Kecil 12, Sedang 14, Besar 18",
                StatusOverlay.SIZE_VALUES, StatusOverlay.SIZE_NAMES));
        out.add(toggle(LauncherSettings.STATUS_BG, "Latar belakang", "Kotak gelap tembus pandang di belakang teks"));
    }

    private void remoteRows(List<Row> out) {
        out.add(toggle(LauncherSettings.REMOTE, "Remote HP",
                "Buka alamat di bawah ini di browser HP-mu dan sandingkan dengan PIN yang tampil di TV"));
        Row addr = new Row(INFO, "Alamat");
        String url = RemoteServer.lanUrl(ctx);
        addr.value = () -> url.replace("http://", "");
        out.add(addr);
        int paired = new RemoteDevices(ctx).count();
        Row f = new Row(paired > 0 ? ACTION : INFO, confirmForget ? "Tekan OK lagi untuk melupakan semuanya" : "Lupakan semua HP tersanding");
        f.sub = paired == 0 ? "Belum ada HP tersanding" : paired == 1 ? "1 HP tersanding" : paired + " HP tersanding";
        f.value = () -> confirmForget ? "Konfirmasi" : "";
        f.action = () -> {
            if (!confirmForget) {
                confirmForget = true;
                return;
            }
            confirmForget = false;
        confirmPhone = null;
            RemoteServer.forgetAll(ctx);
        };
        out.add(f);
        // Each paired phone, newest first: its name (typed when pairing, or Rename on the phone)
        // and when it was last used. OK twice forgets that one; it has to pair again.
        try {
            org.json.JSONArray phones = new RemoteDevices(ctx).json(null);
            for (int i = 0; i < phones.length(); i++) {
                org.json.JSONObject d = phones.getJSONObject(i);
                String id = d.optString("id"), name = d.optString("name", "HP");
                boolean asking = id.equals(confirmPhone);
                Row r = new Row(ACTION, asking ? "Tekan OK lagi untuk melupakan " + name : name);
                r.id = id;
                r.value = () -> asking ? "Konfirmasi" : "Lupakan";
                r.action = () -> {
                    if (!id.equals(confirmPhone)) {
                        confirmPhone = id;
                        return;
                    }
                    confirmPhone = null;
                    new RemoteDevices(ctx).remove(id);
                };
                long seen = d.optLong("lastSeen"), now = System.currentTimeMillis();
                r.sub = seen <= 0 ? "Tersanding"
                        : "Terakhir dipakai " + relatifId(seen, now);
                out.add(r);
            }
        } catch (org.json.JSONException ignored) {
        }
    }

    // ---------------------------------------------------------------- Button Mapper

    /**
     * Settings → Button Mapper: the buttons given new actions (ButtonMap; done by
     * RemoteAccessibilityService and ButtonActions), "Add a button" (press it), Back (which
     * cancels adding, so it has its own row), and the long- and double-press times.
     */
    private void buttonRows(List<Row> out) {
        boolean on = RemoteAccessibilityService.isOn();
        if (!on) {
            Row r = new Row(ACTION, "Nyalakan layanan aksesibilitas SwadayaTV");
            r.sub = "Pemetaan tombol memerlukan \"Remote HP SwadayaTV\" dinyalakan di Pengaturan TV → Aksesibilitas";
            r.action = this::openAccessibilitySettings;
            out.add(r);
        }
        List<Integer> buttons = LauncherSettings.buttons(ctx);
        for (int code : buttons) {
            Row r = new Row(ACTION, buttonTitle(code));
            r.sub = buttonSummary(code);
            r.action = () -> openButton(code, 0);
            out.add(r);
        }
        Row add = new Row(on ? ACTION : INFO, capturing ? "Tekan tombol di remote…" : "Tambah tombol");
        add.sub = capturing ? "Kembali membatalkan" : captureNote != null ? captureNote
                : "Tekan tombolnya di remote. Tombol yang disimpan TV untuk dirinya, seperti Power, tidak bisa ditambahkan";
        add.value = () -> capturing ? "Menunggu" : "";
        add.action = this::startCapture;
        out.add(add);
        if (on && !buttons.contains(KeyEvent.KEYCODE_BACK)) {
            Row back = new Row(ACTION, "Tambahkan tombol Kembali");
            back.sub = "Tombol Kembali membatalkan \"Tambah tombol\", jadi ditambahkan di sini";
            back.action = () -> {
                LauncherSettings.addButton(ctx, KeyEvent.KEYCODE_BACK);
                openButton(KeyEvent.KEYCODE_BACK, 0);
            };
            out.add(back);
        }
        Row hold = choice(LauncherSettings.BUTTON_LONG_MS, "Tekan lama", "Berapa lama tombol ditahan",
                new int[] {400, 600, 900}, new String[] {"Singkat", "Sedang", "Lama"});
        hold.heading = "Waktu";
        out.add(hold);
        out.add(choice(LauncherSettings.BUTTON_DOUBLE_MS, "Tekan dua kali",
                "Seberapa cepat menekan dua kali. Tombol dengan tekan dua kali menunggu selama ini setelah sekali tekan",
                new int[] {250, 350, 500}, new String[] {"Cepat", "Sedang", "Lambat"}));
        Row note = new Row(INFO, "Di halaman ini semua tombol bekerja normal");
        note.sub = "Jadi perubahan selalu bisa dibatalkan di sini. Panah dan OK tidak bisa dipetakan ulang. Bekerja dengan debugging USB mati";
        out.add(note);
    }

    /** "Red (183)": the button's name and its Android key code. */
    private static String buttonTitle(int code) {
        return ButtonMap.keyName(code) + " (" + code + ")";
    }

    /** "Single: Open Netflix · Long: Sleep", or "Normal". */
    private String buttonSummary(int code) {
        StringBuilder sb = new StringBuilder();
        String[] word = {"Sekali", "Dua kali", "Lama"};
        for (int p = 0; p < ButtonMap.PRESS.length; p++) {
            String a = LauncherSettings.buttonAction(ctx, code, p);
            if (ButtonMap.DEFAULT.equals(a)) continue;
            if (sb.length() > 0) sb.append("  ·  ");
            sb.append(word[p]).append(": ").append(ButtonMap.name(a, this::appName));
        }
        return sb.length() > 0 ? sb.toString() : "Bekerja normal";
    }

    private String appName(String pkg) {
        return label(ctx.getPackageManager(), pkg);
    }

    private final java.util.Map<String, android.graphics.drawable.Drawable> appIcons = new java.util.HashMap<>();

    /** An app's icon (kept for the next rebuild), or null if it isn't on the TV. Any thread. */
    private android.graphics.drawable.Drawable appIcon(String pkg) {
        synchronized (appIcons) {
            android.graphics.drawable.Drawable d = appIcons.get(pkg);
            if (d != null) return d;
            try {
                d = ctx.getPackageManager().getApplicationIcon(pkg);
            } catch (PackageManager.NameNotFoundException e) {
                return null;
            }
            appIcons.put(pkg, d);
            return d;
        }
    }

    private void openAccessibilitySettings() {
        try {
            ctx.startActivity(new android.content.Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (RuntimeException e) {
            host.openTvSettings();
        }
    }

    /** Explicit opt-in; switch this off here before disabling the service in Android Settings. */
    private void miscRows(List<Row> out) {
        Row keep = new Row(TOGGLE, "Jaga aksesibilitas tetap aktif");
        keep.sub = "Pulihkan SwadayaTV jika TV mematikannya. Matikan ini dulu untuk menonaktifkan aksesibilitas secara manual";
        keep.on = () -> AccessibilityKeeper.enabled(ctx);
        keep.action = () -> {
            if (!AccessibilityKeeper.setEnabled(ctx, !AccessibilityKeeper.enabled(ctx))) {
                android.widget.Toast.makeText(ctx, "Memerlukan WRITE_SECURE_SETTINGS dari skrip setup",
                        android.widget.Toast.LENGTH_LONG).show();
            }
            main.postDelayed(() -> {
                if (shown && picker == null && cat == MISC) refreshRows();
            }, 2_000);
        };
        out.add(keep);
        Row state = new Row(INFO, "Layanan aksesibilitas");
        state.value = () -> AccessibilityKeeper.status(ctx);
        out.add(state);
    }

    /** A Pro feature (Aktivasi) without a licence: the action explains instead of running, and
     *  offers the trip to About → Activation, where the code is entered. */
    private void showProDialog(String title, String message) {
        showDialog(new android.app.AlertDialog.Builder(ctx)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton("Buka Aktivasi", (d, w) -> {
                    if (inWallpaperList()) host.previewWallpaper(null);
                    picker = null;
                    pickerStack.clear();
                    col = 1;
                    cat = ABOUT;
                    row = 3;
                    render();
                })
                .setNegativeButton("Batal", null));
    }

    /** "Add a button": the next key pressed (RemoteAccessibilityService) is the one, for 10 s. */
    private void startCapture() {
        if (capturing || !RemoteAccessibilityService.isOn()) return;
        capturing = true;
        captureNote = null;
        RemoteAccessibilityService.capture(code -> {
            main.removeCallbacks(captureTimeout);
            capturing = false;
            captured(code);
        });
        main.postDelayed(captureTimeout, 10_000);
    }

    private void captured(int code) {
        if (code == KeyEvent.KEYCODE_BACK) { // cancelled
            refreshRows();
            return;
        }
        if (!ButtonMap.remappable(code)) {
            captureNote = ButtonMap.navigation(code) ? "Panah dan OK tidak bisa dipetakan ulang: keduanya untuk bergerak di TV"
                    : "Android tidak memberi nama tombol itu, jadi tidak bisa dipetakan ulang";
            refreshRows();
            return;
        }
        LauncherSettings.addButton(ctx, code);
        if (col != 1 || cat != BUTTONS || picker != null) return; // left meanwhile: it's in the list
        rows = rowsFor(cat);
        row = rows.size() - 1;
        for (int i = 0; i < rows.size(); i++) if (rows.get(i).label.equals(buttonTitle(code))) row = i;
        openButton(code, 0);
    }

    /** A button's page: its single, double and long press, and Remove. */
    private void openButton(int code, int focus) {
        String single = LauncherSettings.buttonAction(ctx, code, ButtonMap.SINGLE);
        String[] how = {"Tekan lalu lepas", "Tekan dua kali dengan cepat", "Tahan"};
        List<Row> items = new ArrayList<>();
        for (int p = 0; p < ButtonMap.PRESS.length; p++) {
            int press = p;
            if (p != ButtonMap.SINGLE && !ButtonMap.extraPressAllowed(code, single)) {
                Row r = new Row(INFO, ButtonMap.PRESS_NAMES[p]);
                r.sub = "Beri aksi untuk tekan sekali dulu: SwadayaTV tidak bisa memutar ulang tekanan tombol itu sendiri";
                r.value = () -> "Normal";
                items.add(r);
                continue;
            }
            Row r = new Row(PICKER, ButtonMap.PRESS_NAMES[p]);
            r.sub = how[p];
            r.value = () -> ButtonMap.name(LauncherSettings.buttonAction(ctx, code, press), this::appName);
            r.action = () -> openActions(code, press);
            items.add(r);
        }
        Row remove = new Row(ACTION, "Hapus tombol ini");
        remove.sub = "Tombol bekerja normal lagi";
        remove.action = () -> {
            LauncherSettings.removeButton(ctx, code);
            closePicker();
        };
        items.add(remove);
        openPicker(buttonTitle(code), items, focus);
    }

    /** What a press can do: CHECK rows, with "Open an app…" for a list of apps. */
    private void openActions(int code, int press) {
        String now = LauncherSettings.buttonAction(ctx, code, press);
        String single = LauncherSettings.buttonAction(ctx, code, ButtonMap.SINGLE);
        boolean extras = !ButtonMap.DEFAULT.equals(LauncherSettings.buttonAction(ctx, code, ButtonMap.DOUBLE))
                || !ButtonMap.DEFAULT.equals(LauncherSettings.buttonAction(ctx, code, ButtonMap.LONG));
        List<Row> items = new ArrayList<>();
        int focus = 0;
        for (String a : ButtonMap.ACTIONS) {
            if (!ButtonMap.allowed(code, press, a, single)) continue;
            if (!ButtonActions.available(ctx, a)) continue; // this TV can't (no such Settings page, Android 8)
            Row r = new Row(CHECK, ButtonMap.name(a, this::appName));
            if (ButtonMap.DEFAULT.equals(a)) {
                r.sub = press == ButtonMap.SINGLE && extras && !ButtonMap.normalWithoutAdb(code)
                        ? "Apa yang dilakukan tombol ini. Juga menghapus tekan dua kali dan tekan lamanya" : "Apa yang dilakukan tombol ini";
            }
            r.checked = a.equals(now);
            if (r.checked) focus = items.size();
            r.action = () -> chooseAction(code, press, a);
            items.add(r);
            if (ButtonMap.NONE.equals(a) || (ButtonMap.DEFAULT.equals(a) && !ButtonMap.allowed(code, press, ButtonMap.NONE, single))) {
                boolean isApp = now.startsWith(ButtonMap.APP);
                Row app = new Row(isApp ? PICKER : ACTION, "Buka aplikasi…");
                app.value = () -> isApp ? appName(now.substring(ButtonMap.APP.length())) : "";
                if (isApp) focus = items.size();
                app.action = () -> openAppChoice(code, press, now);
                items.add(app);
            }
        }
        openPicker(ButtonMap.PRESS_NAMES[press], items, focus);
    }

    private void openAppChoice(int code, int press, String now) {
        String title = "Buka aplikasi";
        Row wait = new Row(INFO, "Memuat…");
        List<Row> loading = new ArrayList<>();
        loading.add(wait);
        openPicker(title, loading, 0);
        worker.execute(() -> {
            List<AppEntry> apps = AppRepository.load(ctx);
            for (AppEntry a : apps) appIcon(a.pkg); // loaded here, off the screen's thread
            main.post(() -> {
                if (picker == null || !title.equals(pickerTitle)) return; // left meanwhile
                List<Row> items = new ArrayList<>();
                List<String> seen = new ArrayList<>();
                for (AppEntry a : apps) {
                    if (seen.contains(a.pkg) || a.pkg.equals(ctx.getPackageName())) continue;
                    seen.add(a.pkg);
                    Row r = new Row(CHECK, a.label);
                    r.icon = appIcon(a.pkg);
                    r.checked = now.equals(ButtonMap.APP + a.pkg);
                    r.action = () -> chooseAction(code, press, ButtonMap.APP + a.pkg);
                    items.add(r);
                }
                items.sort((x, y) -> x.label.compareToIgnoreCase(y.label));
                int focus = 0;
                for (int i = 0; i < items.size(); i++) if (items.get(i).checked) focus = i;
                picker = items;
                row = focus;
                render();
            });
        });
    }

    /** Saves a press's action and goes back to the button's page, rebuilt. */
    private void chooseAction(int code, int press, String action) {
        LauncherSettings.setButtonAction(ctx, code, press, action);
        if (press == ButtonMap.SINGLE && !ButtonMap.extraPressAllowed(code, action)) {
            // Its own press can't be played back: no double or long press without a single-press action.
            LauncherSettings.setButtonAction(ctx, code, ButtonMap.DOUBLE, ButtonMap.DEFAULT);
            LauncherSettings.setButtonAction(ctx, code, ButtonMap.LONG, ButtonMap.DEFAULT);
        }
        while (picker != null) closePicker();
        openButton(code, press);
    }

    private void hiddenRows(List<Row> out) {
        PackageManager pm = ctx.getPackageManager();
        List<String> pkgs = new ArrayList<>(RunningApps.hidden(ctx));
        pkgs.sort(String::compareTo);
        for (String pkg : pkgs) {
            Row r = new Row(ACTION, label(pm, pkg));
            r.sub = "Disembunyikan dari daftar aplikasi berjalan";
            r.value = () -> "Tampilkan lagi";
            r.action = () -> RunningApps.setHidden(ctx, pkg, false);
            out.add(r);
        }
        if (out.isEmpty()) {
            Row r = new Row(INFO, "Tidak ada aplikasi tersembunyi");
            r.sub = "Tahan OK pada aplikasi di layar aplikasi berjalan (Atas dari bar atas) untuk menyembunyikannya";
            out.add(r);
        }
    }

    private void aboutRows(List<Row> out) {
        String version = "?", installed = "?";
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            long code = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P ? pi.getLongVersionCode() : pi.versionCode;
            version = pi.versionName + " (" + code + ")";
            installed = new SimpleDateFormat("d MMM yyyy, HH.mm", LOCALE_ID).format(new Date(pi.lastUpdateTime));
        } catch (PackageManager.NameNotFoundException ignored) {
        }
        out.add(info("Versi", version));
        out.add(info("Terpasang", installed));
        out.add(info("Ukuran APK", (new File(ctx.getPackageCodePath()).length() / 1024) + " KB"));
        // Activation: this TV's device code, its status, and where a bought code is entered.
        // The check itself (Aktivasi) is offline and holds only the developer's public key.
        Row dev = info("Kode perangkat", Aktivasi.getKodePerangkat(ctx));
        dev.heading = "Aktivasi";
        out.add(dev);
        out.add(info("Aktivasi", Aktivasi.teksStatus(ctx)));
        Row enter = new Row(ACTION, "Masukkan kode aktivasi");
        enter.sub = "Kode yang kamu terima setelah membayar. Paling gampang ditempel lewat remote HP";
        enter.action = this::enterActivationCode;
        out.add(enter);
        if (Aktivasi.cekStatus(ctx) != Aktivasi.Status.AKTIF) {
            Row price = info("Harga aktivasi", Aktivasi.teksHarga(ctx));
            price.sub = "Sekali bayar per TV lewat QRIS, sebagai dukungan untuk pengembang. Jumlahnya unik untuk TV ini, jadi pembayaranmu bisa dikenali";
            out.add(price);
            Row pay = new Row(ACTION, "Cara bayar (QRIS)");
            pay.sub = "Pindai kodenya, bayar jumlah yang tepat, kirim kode perangkat, terima kodemu";
            pay.action = this::showQrisDialog;
            out.add(pay);
        }
        if (Aktivasi.punyaToken(ctx)) {
            Row remove = new Row(ACTION, "Hapus kode aktivasi");
            remove.sub = "TV ini kembali ke belum aktivasi";
            remove.action = () -> {
                Aktivasi.hapusToken(ctx);
                Toast.makeText(ctx, "Kode aktivasi dihapus", Toast.LENGTH_SHORT).show();
                refreshRows();
            };
            out.add(remove);
        }
        out.add(updateRow());
        Row tv = new Row(ACTION, "Pengaturan TV");
        tv.sub = "Pengaturan Android: jaringan, tampilan, suara, aplikasi";
        tv.action = host::openTvSettings;
        out.add(tv);
        // The two permissions the launcher can't ask for with a dialog: a shortcut to Android's own
        // toggle, so nobody has to hunt for it (or run appops over ADB) to turn them on.
        Row usage = new Row(ACTION, "Akses penggunaan");
        usage.heading = "Izin";
        usage.sub = UsageScores.granted(ctx)
                ? "Aktif: kartu Paling sering dipakai dan urutan aplikasi"
                : "Nonaktif: nyalakan untuk kartu Paling sering dipakai dan urutan aplikasi";
        usage.action = this::openUsageAccess;
        out.add(usage);
        Row files = new Row(ACTION, "Akses semua file");
        files.sub = FileApi.hasAllFilesAccess()
                ? "Aktif: tab File dan folder Wallpaper"
                : "Nonaktif: nyalakan untuk tab File dan folder Wallpaper";
        files.action = this::openAllFilesAccess;
        out.add(files);
    }

    /** Settings → About → Activation → Enter activation code: the same EditText dialog as
     *  Home → User name. The result is Aktivasi's verdict, shown as a toast, and the About
     *  rows are rebuilt so the status line is current. */
    private void enterActivationCode() {
        android.widget.EditText input = new android.widget.EditText(ctx);
        input.setHint("Ketik atau tempel kode aktivasi");
        showDialog(new android.app.AlertDialog.Builder(ctx)
                .setTitle("Kode aktivasi")
                .setView(input)
                .setPositiveButton("Aktifkan", (d, w) -> {
                    Aktivasi.Status s = Aktivasi.simpanToken(ctx, input.getText().toString());
                    String msg;
                    switch (s) {
                        case AKTIF: msg = "Berhasil diaktifkan. Terima kasih sudah mendukung!"; break;
                        case KEDALUWARSA: msg = "Kode itu sudah kedaluwarsa"; break;
                        default: msg = "Kode itu tidak cocok untuk TV ini"; break;
                    }
                    Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show();
                    refreshRows();
                })
                .setNegativeButton("Batal", null));
    }

    /** Settings → About → Activation → How to pay: the developer's QRIS drawn by the app's own
     *  Qr encoder, this TV's exact price, and the steps. The payment itself happens in the
     *  buyer's wallet app; the code comes back from the developer and is entered above. */
    private void showQrisDialog() {
        android.widget.LinearLayout box = new android.widget.LinearLayout(ctx);
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        box.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
        int pad = (int) android.util.TypedValue.applyDimension(
                android.util.TypedValue.COMPLEX_UNIT_DIP, 16, ctx.getResources().getDisplayMetrics());
        box.setPadding(pad, pad, pad, 0);
        android.widget.TextView intro = new android.widget.TextView(ctx);
        intro.setText("SwadayaTV tetap gratis dan bisa dipakai tanpa aktivasi. Aktivasi Pro adalah "
                + "bentuk dukungan untuk pengembangnya — sekali bayar untuk TV ini.");
        intro.setPadding(0, 0, 0, pad);
        box.addView(intro);
        QrView qr = new QrView(ctx);
        qr.setText(Aktivasi.QRIS_PAYLOAD);
        int size = (int) android.util.TypedValue.applyDimension(
                android.util.TypedValue.COMPLEX_UNIT_DIP, 230, ctx.getResources().getDisplayMetrics());
        box.addView(qr, new android.widget.LinearLayout.LayoutParams(size, size));
        android.widget.TextView steps = new android.widget.TextView(ctx);
        steps.setText("1. Pindai dengan aplikasi e-wallet atau perbankan apa pun. Nama akunnya WARUNG BABEH PASAR (DANA Bisnis).\n"
                + "2. Bayar tepat sebesar " + Aktivasi.teksHarga(ctx) + " — jumlah unik TV ini (minimal Rp5.000).\n"
                + "3. WhatsApp pengembang di 0822-5893-4843: kirim kode perangkat TV ini, " + Aktivasi.getKodePerangkat(ctx) + ", dan bukti bayarmu.\n"
                + "4. Masukkan kode aktivasi yang kamu terima lewat \"Masukkan kode aktivasi\".");
        steps.setPadding(0, pad, 0, 0);
        box.addView(steps);
        showDialog(new android.app.AlertDialog.Builder(ctx)
                .setTitle("Bayar via QRIS")
                .setView(box)
                .setPositiveButton("Selesai", null));
    }

    /** Settings → About → Usage access: Android's Usage access list, where this app is turned on. */
    private void openUsageAccess() {
        if (!openSetting(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))) {
            Toast.makeText(ctx, "TV ini tidak punya layar Akses penggunaan. Cari \"Akses penggunaan\" di pengaturan TV.",
                    Toast.LENGTH_LONG).show();
            openAppDetails();
        }
    }

    /**
     * Settings → About → All files access: this app's own page (Android 11+), the whole list if the
     * TV's Settings has no per-app page, and the app's page as the last resort.
     */
    private void openAllFilesAccess() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            // Before Android 11 the Files tab only needs the storage permission Android asks for.
            openAppDetails();
            return;
        }
        if (openSetting(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:" + ctx.getPackageName())))) return;
        if (openSetting(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))) return;
        openAppDetails();
    }

    private void openAppDetails() {
        openSetting(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + ctx.getPackageName())));
    }

    /** Starts a Settings screen; false when this TV has no activity for it. */
    private boolean openSetting(Intent intent) {
        try {
            ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    // Settings → About → Check for updates: a check running from here (the result is UpdateCheck's,
    // shared with the bell's daily check).
    private boolean updChecking;

    /** Check for updates, showing the last check's answer; once one is found, the same row installs it. */
    private Row updateRow() {
        UpdateCheck.load(ctx); // the saved answer, before the bell's first look after a restart
        UpdateCheck.Release found = UpdateCheck.lastFound();
        if (!updChecking && found != null) {
            Row u = new Row(ACTION, "Perbarui ke " + found.version);
            u.sub = "Unduh dan pasang" + (found.size > 0 ? " (" + size(found.size) + ")" : "") + ". Pengaturanmu tetap tersimpan";
            u.action = () -> {
                try {
                    ctx.startActivity(UpdateActivity.intent(ctx, found).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
                } catch (RuntimeException e) {
                    android.widget.Toast.makeText(ctx, "Tidak bisa memulai pembaruan", android.widget.Toast.LENGTH_SHORT).show();
                }
            };
            return u;
        }
        Row u = new Row(ACTION, "Periksa pembaruan");
        long at = UpdateCheck.lastCheckedAt();
        String when = at == 0 ? "" : " · " + waktuSingkat(at);
        if (updChecking) u.sub = "Memeriksa…";
        else if (at != 0) u.sub = UpdateCheck.lastFailed() ? "Tidak bisa memeriksa. Coba lagi" + when : "Kamu sudah memakai versi terbaru" + when;
        u.action = this::checkForUpdate;
        return u;
    }

    /** "540 KB" under a megabyte, else "1.2 MB". */
    private static String size(long bytes) {
        return bytes < 1_000_000 ? Math.max(1, Math.round(bytes / 1024.0)) + " KB"
                : String.format(Locale.ROOT, "%.1f MB", bytes / 1048576.0);
    }

    private void checkForUpdate() {
        if (updChecking) return;
        updChecking = true;
        refreshRows();
        worker.execute(() -> {
            try {
                UpdateCheck.check(ctx);
            } catch (Exception ignored) { // shown from UpdateCheck.lastFailed()
            }
            main.post(() -> {
                updChecking = false;
                refreshRows();
            });
        });
    }

    // ---------------------------------------------------------------- pickers

    private void openZonePicker() {
        String zone = LauncherSettings.zone(ctx);
        boolean auto = LauncherSettings.zoneAuto(ctx);
        List<Row> items = new ArrayList<>();
        int focus = 0;
        // Auto first: the zone from the TV's location (ZoneDetect), looked for again when picked.
        Row a = new Row(CHECK, "Otomatis (" + WeatherPanel.zoneLabel(ctx, zone) + ")");
        a.sub = "Dari lokasi TV";
        a.checked = auto;
        a.action = () -> {
            LauncherSettings.setZone(ctx, LauncherSettings.ZONE_AUTO);
            LauncherSettings.detectZone(ctx);
            closePicker();
        };
        items.add(a);
        Row cari = new Row(ACTION, "Cari kecamatan / kode pos…");
        cari.sub = "7.285 kecamatan se-Indonesia · nama kecamatan, kabupaten/kota, atau kode pos";
        cari.action = () -> searchDistricts(true);
        items.add(cari);
        if (!auto && Districts.isAdm4(zone)) {
            Districts.District d = WeatherPanel.district(ctx, zone);
            if (d != null) {
                Row pin = new Row(CHECK, d.label());
                pin.sub = placeSub(d.postals, d.province, d.id);
                pin.checked = true;
                pin.action = () -> {
                    LauncherSettings.setZone(ctx, d.id);
                    closePicker();
                };
                items.add(pin);
                focus = items.size() - 1;
            }
        }
        for (String e : ctx.getResources().getStringArray(R.array.prayer_zones)) {
            String[] z = e.split("\\|", 3); // state | code | areas
            if (z.length < 3) continue;
            Row r = new Row(CHECK, z[2]);
            r.sub = z[0] + " · " + z[1];
            r.checked = !auto && z[1].equals(zone);
            if (r.checked) focus = items.size();
            r.action = () -> {
                LauncherSettings.setZone(ctx, z[1]);
                closePicker();
            };
            items.add(r);
        }
        openPicker("Zona", items, focus);
    }

    /** Every Private DNS choice (DnsProviders), the current one checked. */
    private void openDnsPicker() {
        int current = DnsProviders.currentIndex(ctx);
        List<Row> items = new ArrayList<>();
        int focus = 0;
        if (current < 0 && DnsProviders.specifier(ctx) != null
                && !DnsProviders.specifier(ctx).isEmpty()) {
            // A hostname set outside the app: shown, not hidden — picking below replaces it.
            Row custom = new Row(INFO, "DNS khusus: " + DnsProviders.specifier(ctx));
            custom.sub = "Diatur di luar SwadayaTV — memilih di bawah ini akan menggantinya";
            items.add(custom);
            focus = 1;
        }
        for (int i = 0; i < DnsProviders.count(); i++) {
            final int idx = i;
            Row r = new Row(CHECK, DnsProviders.NAMES[idx]);
            r.sub = idx == DnsProviders.AUTO ? "Mengikuti jaringan — DoT bila tersedia"
                    : idx == DnsProviders.OFF ? "Tanpa DNS pribadi"
                    : DnsProviders.HOSTS[idx];
            r.checked = idx == current;
            if (r.checked) focus = items.size();
            r.action = () -> {
                if (!DnsProviders.needsProbe(idx)) {
                    // System choices apply at once: the escape hatch if DNS is broken.
                    if (DnsProviders.apply(ctx, idx)) {
                        closePicker();
                    } else {
                        toastDnsPermission();
                    }
                    return;
                }
                // Provider hostname: prove its DoT endpoint answers on this network
                // before writing strict mode, which has no fallback (a blocked
                // provider would kill all DNS = "no internet").
                android.widget.Toast.makeText(ctx,
                        "Menguji DNS " + DnsProviders.NAMES[idx] + "\u2026",
                        android.widget.Toast.LENGTH_SHORT).show();
                new Thread(() -> {
                    int result = DnsProviders.applyChecked(ctx, idx);
                    main.post(() -> {
                        if (result == DnsProviders.APPLY_OK) {
                            closePicker();
                        } else if (result == DnsProviders.APPLY_PROBE_FAILED) {
                            android.widget.Toast.makeText(ctx,
                                    "DNS " + DnsProviders.NAMES[idx] + " tidak bisa dijangkau"
                                            + " dari jaringan ini \u2014 dibatalkan, DNS tidak berubah",
                                    android.widget.Toast.LENGTH_LONG).show();
                        } else {
                            toastDnsPermission();
                        }
                    });
                }).start();
            };
            items.add(r);
        }
        openPicker("DNS Pribadi", items, focus);
    }

    private void toastDnsPermission() {
        android.widget.Toast.makeText(ctx,
                "Memerlukan WRITE_SECURE_SETTINGS dari skrip setup",
                android.widget.Toast.LENGTH_LONG).show();
    }

    // ---------------------------------------------------------------- pemilih tim favorit

    private static final String TEAM_TITLE = "Tim favorit";
    private final Map<String, Bitmap> teamCrests = new java.util.concurrent.ConcurrentHashMap<>();
    private final Set<String> teamCrestGagal = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private int teamPickerLeagueId = -1; // liga yang daftarnya sedang tampil (penjaga hasil async)

    /** Liga yang sedang dipilih di baris "Liga sepak bola". */
    private SoccerData.League ligaTerpilih() {
        return SoccerData.byId(LauncherSettings.choice(ctx, LauncherSettings.SOCCER_LEAGUE));
    }

    /**
     * Pemilih tim favorit: daftar semua tim liga terpilih dari snapshot datanya, tiap tim
     * dengan logonya — tidak mengetik. Snapshot cache langsung tampil (yang basi disegarkan
     * di latar); yang belum ada diambil dulu. Bila tetap gagal (offline), ketik manual
     * jadi cadangan terakhir. Nama yang disimpan selalu ejaan persis snapshot, seperti
     * format lama, jadi logika kartu tidak berubah.
     */
    private void openTeamPicker() {
        SoccerData.League league = ligaTerpilih();
        teamPickerLeagueId = league.id;
        SoccerParse.Data cached = SoccerData.loadCached(ctx, league);
        List<SoccerTeams.Team> teams = SoccerTeams.daftar(cached);
        if (!teams.isEmpty()) {
            openPicker(TEAM_TITLE, teamPickerRows(league, teams), fokusTim(teams));
            muatLogoTim(teams);
            if (!SoccerData.segar(cached)) segarkanTimDiLatar(league);
            return;
        }
        Row r = new Row(INFO, "Memuat…");
        r.sub = "Mengambil data " + league.name;
        List<Row> items = new ArrayList<>();
        items.add(r);
        openPicker(TEAM_TITLE, items, 0);
        worker.execute(() -> {
            SoccerData.Result res = SoccerData.fetch(ctx, league);
            main.post(() -> {
                if (picker == null || !TEAM_TITLE.equals(pickerTitle)
                        || teamPickerLeagueId != league.id) return; // sudah pergi / ganti liga
                List<SoccerTeams.Team> fresh = SoccerTeams.daftar(res.data);
                if (!fresh.isEmpty()) {
                    gantiIsiPicker(teamPickerRows(league, fresh), fokusTim(fresh));
                    muatLogoTim(fresh);
                } else {
                    gantiIsiPicker(timGagalRows(league, res.error), 0);
                }
            });
        });
    }

    /** Segarkan daftar yang sedang tampil dari jaringan (cache-nya sudah lewat TTL). */
    private void segarkanTimDiLatar(SoccerData.League league) {
        worker.execute(() -> {
            SoccerData.Result res = SoccerData.fetch(ctx, league);
            if (res.data == null) return;
            main.post(() -> {
                if (picker == null || !TEAM_TITLE.equals(pickerTitle)
                        || teamPickerLeagueId != league.id) return;
                List<SoccerTeams.Team> fresh = SoccerTeams.daftar(res.data);
                if (fresh.isEmpty()) return;
                gantiIsiPicker(teamPickerRows(league, fresh), fokusTim(fresh));
                muatLogoTim(fresh);
            });
        });
    }

    /** Ganti isi picker yang sedang terbuka (pola "preparing"): tanpa menumpuk picker baru. */
    private void gantiIsiPicker(List<Row> items, int focus) {
        int from = pickerFrom;
        picker = null;
        row = from;
        openPicker(TEAM_TITLE, items, focus);
    }

    private List<Row> teamPickerRows(SoccerData.League league, List<SoccerTeams.Team> teams) {
        String fav = LauncherSettings.soccerTeam(ctx);
        SoccerTeams.Team favTeam = SoccerTeams.cari(teams, fav);
        List<Row> items = new ArrayList<>();
        if (!fav.isEmpty() && favTeam == null) {
            // Favorit tersimpan bukan tim liga ini (liga diganti): ditandai, bukan diam-diam dibuang.
            Row info = new Row(INFO, "Favorit sekarang: " + fav);
            info.sub = "Bukan tim " + league.name + " — pilih tim di bawah untuk menggantinya, atau Tidak ada untuk menghapus";
            items.add(info);
        }
        Row none = new Row(CHECK, "Tidak ada");
        none.sub = "Tanpa sorotan tim favorit";
        none.checked = fav.isEmpty();
        none.action = () -> {
            LauncherSettings.setSoccerTeam(ctx, "");
            closePicker();
        };
        items.add(none);
        for (SoccerTeams.Team t : teams) {
            Row r = new Row(CHECK, t.name);
            r.sub = !t.group.isEmpty() ? t.group
                    : t.rank > 0 ? "Posisi " + t.rank + " · " + t.points + " poin" : "";
            r.checked = favTeam == t;
            r.id = t.logo; // URL logo: ikon baris diperbarui begitu unduhannya tiba
            r.icon = ikonTim(t);
            r.action = () -> {
                LauncherSettings.setSoccerTeam(ctx, t.name);
                closePicker();
            };
            items.add(r);
        }
        return items;
    }

    /** Baris fokus awal pemilih: baris tim favorit, atau "Tidak ada" bila belum ada favorit. */
    private int fokusTim(List<SoccerTeams.Team> teams) {
        String fav = LauncherSettings.soccerTeam(ctx);
        boolean infoAda = !fav.isEmpty() && SoccerTeams.cari(teams, fav) == null;
        int base = infoAda ? 2 : 1; // lewati baris INFO (bila ada) + baris "Tidak ada"
        int idx = SoccerTeams.indeks(teams, fav);
        if (idx >= 0) return base + idx;
        return fav.isEmpty() ? base - 1 : base;
    }

    /** Ikon baris tim: logo asli bila sudah terunduh, kalau tidak lencana huruf awalnya. */
    private android.graphics.drawable.Drawable ikonTim(SoccerTeams.Team t) {
        Bitmap b = t.logo.isEmpty() ? null : teamCrests.get(t.logo);
        if (b == null) {
            String kunci = "inisial:" + t.name;
            b = teamCrests.get(kunci);
            if (b == null) {
                b = Crests.lencana(t.name, px(32));
                teamCrests.put(kunci, b);
            }
        }
        return new android.graphics.drawable.BitmapDrawable(ctx.getResources(), b);
    }

    /** Unduh logo tim yang belum ada (cache disk Crests dipakai bersama kartu bola). */
    private void muatLogoTim(List<SoccerTeams.Team> teams) {
        worker.execute(() -> {
            for (SoccerTeams.Team t : teams) {
                if (t.logo.isEmpty() || teamCrests.containsKey(t.logo)
                        || teamCrestGagal.contains(t.logo)) continue;
                Bitmap b = Crests.ambil(ctx, t.logo);
                if (b == null) {
                    teamCrestGagal.add(t.logo);
                    continue;
                }
                teamCrests.put(t.logo, b);
                main.post(this::segarkanIkonTim);
            }
        });
    }

    /** Logo yang baru tiba dipasang ke baris-baris pemilih yang masih terbuka. */
    private void segarkanIkonTim() {
        if (picker == null || !TEAM_TITLE.equals(pickerTitle)) return;
        for (Row r : picker) {
            if (r.id == null || r.id.isEmpty()) continue;
            Bitmap b = teamCrests.get(r.id);
            if (b != null) r.icon = new android.graphics.drawable.BitmapDrawable(ctx.getResources(), b);
        }
        render();
    }

    /** Tidak ada data liga sama sekali (offline): pesan jujur + coba lagi + ketik manual. */
    private List<Row> timGagalRows(SoccerData.League league, String error) {
        List<Row> items = new ArrayList<>();
        Row info = new Row(INFO, "Data " + league.name + " belum bisa diambil");
        info.sub = "TV sepertinya offline" + (error == null || error.isEmpty() ? "" : " (" + error + ")")
                + ". Coba lagi setelah ada internet, atau ketik nama tim secara manual.";
        items.add(info);
        Row lagi = new Row(ACTION, "Coba lagi");
        lagi.action = () -> {
            closePicker();
            openTeamPicker();
        };
        items.add(lagi);
        Row manual = new Row(ACTION, "Ketik manual…");
        manual.sub = "Cara lama: tulis nama timnya";
        manual.action = () -> {
            closePicker();
            ketikTimManual();
        };
        items.add(manual);
        return items;
    }

    /** Cara lama memilih tim favorit (dialog ketik), sekarang hanya cadangan terakhir. */
    private void ketikTimManual() {
        android.widget.EditText input = new android.widget.EditText(ctx);
        input.setText(LauncherSettings.soccerTeam(ctx));
        showDialog(new android.app.AlertDialog.Builder(ctx)
                .setTitle("Tim favorit")
                .setView(input)
                .setPositiveButton("Simpan", (d, w) -> {
                    LauncherSettings.setSoccerTeam(ctx, input.getText().toString());
                    refreshRows();
                })
                .setNegativeButton("Batal", null));
    }

    /** Every Indonesian city, with Auto (the city nearest the TV) first. */
    private void openPlacePicker() {
        preparing("Lokasi", this::showPlaces);
    }

    /** The rows take a moment to build: shown after "Loading…" (preparing). */
    private void showPlaces() {
        List<Weather.Place> places = WeatherPanel.places(ctx);
        String chosen = LauncherSettings.weatherPlace(ctx);
        Weather.Place auto = WeatherPanel.autoPlace(ctx, places);
        List<Row> items = new ArrayList<>();
        Row a = new Row(CHECK, "Otomatis");
        a.sub = (LauncherSettings.where(ctx) != null ? "Kota terdekat dari TV-mu" : "Kota zona salatmu")
                + (auto != null ? ": " + auto.name : "");
        a.checked = chosen.isEmpty();
        a.action = () -> {
            LauncherSettings.setWeatherPlace(ctx, "");
            closePicker();
        };
        items.add(a);
        Row cari = new Row(ACTION, "Cari kecamatan / kode pos…");
        cari.sub = "7.285 kecamatan se-Indonesia · nama kecamatan, kabupaten/kota, atau kode pos";
        cari.action = () -> searchDistricts(false);
        items.add(cari);
        int focus = 0;
        // The shortlist is the 58 legacy cities, as the districts that contain them; a chosen
        // place outside it is pinned above, so the current choice is always visible.
        Weather.Place current = chosen.isEmpty() ? null : Weather.place(places, chosen);
        if (current != null) {
            Row pin = placeRow(current, chosen);
            pin.checked = true; // the stored id may be an older kelurahan id for this place
            items.add(pin);
            focus = items.size() - 1;
        }
        for (Weather.Place p : WeatherPanel.cityPlaces(ctx)) {
            if (current != null && p.id.equals(current.id)) continue;
            if (p.id.equals(chosen)) focus = items.size();
            items.add(placeRow(p, chosen));
        }
        openPicker("Lokasi", items, focus);
    }

    private Row placeRow(Weather.Place p, String chosen) {
        Row r = new Row(CHECK, p.label());
        r.sub = placeSub(p.postals, p.province, p.id);
        r.checked = p.id.equals(chosen);
        r.action = () -> {
            LauncherSettings.setWeatherPlace(ctx, p.id);
            closePicker();
        };
        return r;
    }

    /** "Kode pos 11710–11750 · DKI Jakarta · 31.73.01.1001" (the postal part only when known). */
    private static String placeSub(String postals, String province, String id) {
        String pos = "";
        if (postals != null && !postals.isEmpty()) {
            String[] codes = postals.split(",");
            pos = "Kode pos " + codes[0]
                    + (codes.length > 1 ? "–" + codes[codes.length - 1] : "") + " · ";
        }
        return pos + province + " · " + id;
    }

    /**
     * The district search both pickers share: an EditText dialog (the activation code's
     * pattern), then the matches as a picker. A district picked here is stored under its
     * representative adm4, as a zone or as the weather place.
     */
    private void searchDistricts(boolean forZone) {
        android.widget.EditText input = new android.widget.EditText(ctx);
        input.setHint("Nama kecamatan, kabupaten/kota, atau kode pos");
        showDialog(new android.app.AlertDialog.Builder(ctx)
                .setTitle("Cari kecamatan / kode pos")
                .setView(input)
                .setPositiveButton("Cari", (d, w) -> {
                    List<Districts.District> found = Districts.search(
                            WeatherPanel.districts(ctx), input.getText().toString(), 50);
                    if (found.isEmpty()) {
                        Toast.makeText(ctx, "Tidak ada zona yang cocok.", Toast.LENGTH_LONG).show();
                        return;
                    }
                    openPicker(forZone ? "Zona" : "Lokasi", districtRows(found, forZone), 0);
                })
                .setNegativeButton("Batal", null));
    }

    private List<Row> districtRows(List<Districts.District> found, boolean forZone) {
        boolean auto = LauncherSettings.zoneAuto(ctx);
        String zone = LauncherSettings.zone(ctx);
        String chosen = LauncherSettings.weatherPlace(ctx);
        List<Row> items = new ArrayList<>();
        for (Districts.District d : found) {
            Row r = new Row(CHECK, d.label());
            r.sub = placeSub(d.postals, d.province, d.id);
            r.checked = forZone ? (!auto && d.id.equals(zone)) : d.id.equals(chosen);
            r.action = () -> {
                if (forZone) LauncherSettings.setZone(ctx, d.id);
                else LauncherSettings.setWeatherPlace(ctx, d.id);
                while (picker != null) closePicker();
            };
            items.add(r);
        }
        return items;
    }

    /**
     * A long list: "Loading…" at once, so OK answers straight away, then the list itself once the
     * highlight has settled on it (building hundreds of rows holds the screen's thread for a
     * moment, and a highlight still on its way would freeze half-way meanwhile).
     */
    private void preparing(String title, Runnable show) {
        Row r = new Row(INFO, "Memuat…");
        r.sub = "Menyiapkan daftar";
        List<Row> items = new ArrayList<>();
        items.add(r);
        openPicker(title, items, 0);
        main.postDelayed(() -> {
            if (picker == null || !title.equals(pickerTitle) || picker.size() != 1) return; // left meanwhile
            int from = pickerFrom;
            picker = null;
            row = from;
            show.run(); // opens the real list, still returning to the same row
        }, 350); // after the highlight has glided onto "Loading…": the build holds the screen's thread
    }

    /**
     * A list that isn't downloaded yet: "Loading…" while it is, then the list (or a line saying it
     * couldn't be fetched). Leaving meanwhile is fine: the result is kept for next time.
     */
    private static final String WALLPAPER_TITLE = "Wallpaper";
    private final Map<String, Bitmap> thumbs = new java.util.concurrent.ConcurrentHashMap<>();
    private final Set<String> failed = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private boolean fetchingWallpapers;
    /** Catalogue videos being downloaded from the picker: choice id → percent (-1: unknown). */
    private final Map<String, Integer> liveProgress = new java.util.concurrent.ConcurrentHashMap<>();

    /** "Hujan · siang/malam": when the Ikut cuaca mode would pick this video. */
    private static String tagsLabel(LiveWallpapers.Entry e) {
        StringBuilder sb = new StringBuilder();
        for (String k : e.kondisi) {
            if (sb.length() > 0) sb.append('/');
            sb.append(k.substring(0, 1).toUpperCase(Locale.ROOT)).append(k.substring(1));
        }
        if (!e.fase.isEmpty()) {
            if (sb.length() > 0) sb.append(" · ");
            for (int i = 0; i < e.fase.size(); i++) {
                if (i > 0) sb.append('/');
                sb.append(e.fase.get(i));
            }
        }
        return sb.toString();
    }

    /**
     * None, the built-ins (thumbnail, credit) and the pushed picture if any. Opening it downloads
     * the built-ins not cached yet, one by one; rows update as each lands. Moving the focus
     * previews a wallpaper behind Settings; OK sets it; Back without OK restores the saved one.
     */
    private void openWallpaperPicker() {
        List<Row> items = wallpaperRows();
        int focus = 0;
        for (int i = 0; i < items.size(); i++) if (items.get(i).checked) focus = i;
        openPicker(WALLPAPER_TITLE, items, focus);
        fetchWallpapers();
    }

    private List<Row> wallpaperRows() {
        String current = LauncherSettings.wallpaper(ctx);
        List<Row> items = new ArrayList<>();
        Row none = new Row(CHECK, "Tidak ada");
        none.sub = "Latar gelap polos";
        none.thumbSlot = true;
        none.checked = Wallpapers.NONE.equals(current);
        none.id = Wallpapers.NONE;
        none.action = () -> pickWallpaper(Wallpapers.NONE);
        items.add(none);
        File bingFile = Bing.shown(ctx);
        Row bing = new Row(CHECK, "Wallpaper harian Bing");
        String cap = Bing.caption(ctx);
        bing.sub = bingFile != null && !cap.isEmpty() ? cap + " · bing.com"
                : "Foto baru setiap hari · bing.com";
        bing.thumbSlot = true;
        bing.thumb = bingFile != null ? thumbs.get(thumbKey(bingFile)) : null;
        bing.checked = Wallpapers.BING.equals(current);
        bing.id = Wallpapers.BING;
        bing.action = () -> pickWallpaper(Wallpapers.BING);
        items.add(bing);
        Row auto = new Row(CHECK, "Ikut cuaca");
        auto.sub = "Video berganti mengikuti cuaca dan waktu";
        auto.thumbSlot = true;
        auto.checked = LiveWallpapers.AUTO.equals(current);
        auto.id = LiveWallpapers.AUTO;
        auto.action = () -> pickWallpaper(LiveWallpapers.AUTO);
        items.add(auto);
        for (Wallpapers.Photo p : Wallpapers.BUILT_IN) {
            Row r = new Row(CHECK, p.name);
            boolean cached = Wallpapers.isCached(ctx, p.id);
            r.sub = cached ? "Foto: " + p.credit + " · Wikimedia Commons"
                    : failed.contains(p.id) ? "Tidak bisa mengunduh. Periksa koneksi internet" : "Mengunduh…";
            r.thumbSlot = true;
            r.thumb = thumbs.get(p.id);
            r.checked = p.id.equals(current);
            r.id = p.id;
            r.action = () -> pickWallpaper(p.id);
            items.add(r);
        }
        for (LiveWallpapers.Entry e : LiveWallpapers.katalogCache(ctx)) {
            String id = LiveWallpapers.LIVE + e.id;
            Row r = new Row(CHECK, e.title);
            boolean cached = LiveWallpapers.isCached(ctx, e);
            Integer prog = liveProgress.get(id);
            if (prog != null) {
                r.sub = prog >= 0 ? "Mengunduh… " + prog + "%" : "Mengunduh…";
            } else if (failed.contains(id)) {
                r.sub = "Tidak bisa mengunduh. Periksa koneksi internet";
            } else {
                long bytes = cached ? LiveWallpapers.videoFile(ctx, e).length() : e.size;
                r.sub = "Video · " + String.format(LOCALE_ID, "%.1f MB", bytes / 1048576.0)
                        + " · " + tagsLabel(e);
            }
            r.thumbSlot = true;
            r.thumb = thumbs.get(id);
            r.checked = id.equals(current);
            r.id = id;
            r.action = () -> pickWallpaper(id);
            items.add(r);
        }
        List<File> mine = Wallpapers.userPictures();
        for (File f : mine) {
            String id = Wallpapers.FILE + f.getName();
            Row r = new Row(CHECK, baseName(f.getName()));
            r.sub = "Folder Wallpaper · " + String.format(LOCALE_ID, "%.1f MB", f.length() / 1048576.0);
            r.thumbSlot = true;
            r.thumb = thumbs.get(thumbKey(f));
            r.checked = id.equals(current);
            r.id = id;
            r.action = () -> pickWallpaper(id);
            items.add(r);
        }
        if (mine.isEmpty()) {
            Row r = new Row(INFO, "Tambahkan fotomu");
            r.sub = "Di remote HP: File → Wallpaper → unggah foto. Foto tampil di sini.";
            items.add(r);
        }
        List<File> myVideos = LiveWallpapers.userVideos();
        for (File f : myVideos) {
            String id = LiveWallpapers.LIVE_FILE + f.getName();
            Row r = new Row(CHECK, baseName(f.getName()));
            r.sub = "Videomu · folder Wallpaper · "
                    + String.format(LOCALE_ID, "%.1f MB", f.length() / 1048576.0);
            r.thumbSlot = true;
            r.thumb = thumbs.get(thumbKey(f));
            r.checked = id.equals(current);
            r.id = id;
            r.action = () -> pickWallpaper(id);
            items.add(r);
        }
        if (myVideos.isEmpty()) {
            Row r = new Row(INFO, "Tambahkan videomu");
            r.sub = "Taruh berkas MP4 di folder Wallpaper lewat remote HP: File → Wallpaper. Video tampil di sini.";
            items.add(r);
        }
        File custom = Wallpapers.custom(ctx);
        if (custom != null) {
            Row r = new Row(CHECK, "Fotomu sendiri");
            r.sub = "Android/data/" + ctx.getPackageName() + "/files/" + custom.getName();
            r.thumbSlot = true;
            r.thumb = thumbs.get(Wallpapers.CUSTOM);
            r.checked = Wallpapers.CUSTOM.equals(current);
            r.id = Wallpapers.CUSTOM;
            r.action = () -> pickWallpaper(Wallpapers.CUSTOM);
            items.add(r);
        }
        return items;
    }

    /** OK: the previewed wallpaper becomes the saved one. A photo of your own (the uploaded
     *  picture, or a file from the Wallpapers folder) is Pro: without a licence the dialog
     *  explains and the saved wallpaper stays. One already set stays set — only choosing
     *  it is gated, so nobody's home screen changes under them at an update. */
    private void pickWallpaper(String id) {
        boolean own = Wallpapers.CUSTOM.equals(id) || id.startsWith(Wallpapers.FILE)
                || LiveWallpapers.isOwn(id);
        if (own && Aktivasi.cekStatus(ctx) != Aktivasi.Status.AKTIF) {
            host.previewWallpaper(null);
            if (LiveWallpapers.isOwn(id)) {
                showProDialog("Video sendiri adalah fitur Pro",
                        "Aktifkan SwadayaTV untuk memakai video sendiri sebagai wallpaper. "
                                + "Video koleksi SwadayaTV dan foto bawaan tetap gratis.");
            } else {
                showProDialog("Foto sendiri adalah fitur Pro",
                        "Aktifkan SwadayaTV untuk memakai foto sendiri sebagai wallpaper. "
                                + "Foto harian Bing dan foto bawaan tetap gratis.");
            }
            refreshWallpaperRows();
            return;
        }
        // A catalogue video that isn't on the TV yet downloads first (its row shows the
        // progress); it is set when it lands, while this list is still open.
        String liveId = LiveWallpapers.liveId(id);
        if (liveId != null) {
            LiveWallpapers.Entry e = LiveWallpapers.entry(LiveWallpapers.katalogCache(ctx), liveId);
            if (e != null && !LiveWallpapers.isCached(ctx, e)) {
                unduhLiveWallpaper(e, id);
                return;
            }
        }
        LauncherSettings.setWallpaper(ctx, id);
        host.previewWallpaper(null);
        refreshWallpaperRows();
    }

    /** Downloads a catalogue video from the picker, its row showing how far along it is. */
    private void unduhLiveWallpaper(LiveWallpapers.Entry e, String id) {
        if (liveProgress.containsKey(id)) return;
        failed.remove(id);
        liveProgress.put(id, -1);
        refreshWallpaperRows();
        new Thread(() -> {
            boolean ok = LiveWallpapers.downloadVideo(ctx, e, pct -> main.post(() -> {
                if (liveProgress.containsKey(id)) {
                    liveProgress.put(id, pct);
                    refreshWallpaperRows();
                }
            }));
            if (ok) LiveWallpapers.fetchThumb(ctx, e);
            main.post(() -> {
                liveProgress.remove(id);
                if (!ok) {
                    failed.add(id);
                    refreshWallpaperRows();
                    return;
                }
                File tf = LiveWallpapers.thumbFile(ctx, e);
                if (tf != null && tf.isFile()) {
                    Bitmap t = thumbnail(tf);
                    if (t != null) {
                        if (shown) thumbs.put(id, t);
                        else t.recycle();
                    }
                }
                if (inWallpaperList()) pickWallpaper(id); // cached now: this sets it
                else refreshWallpaperRows();
            });
        }, "live-picker-download").start();
    }

    private boolean inWallpaperList() {
        return picker != null && WALLPAPER_TITLE.equals(pickerTitle);
    }

    private void cacheThumb(String key, Bitmap t) {
        if (t == null) return;
        if (shown) thumbs.put(key, t);
        else t.recycle();
    }

    /** Rebuilds the wallpaper list in place if it's still open (download finished, choice made). */
    private void refreshWallpaperRows() {
        if (!shown || picker == null || !WALLPAPER_TITLE.equals(pickerTitle)) return;
        picker = wallpaperRows();
        renderRows();
    }

    /** Downloads the built-ins not cached yet and makes thumbnails, on a background thread. */
    private void fetchWallpapers() {
        if (fetchingWallpapers) return;
        fetchingWallpapers = true;
        failed.clear();
        new Thread(() -> {
            if (Bing.due(ctx)) Bing.refresh(ctx);
            File bf = Bing.shown(ctx);
            if (bf != null) {
                String key = thumbKey(bf);
                if (!thumbs.containsKey(key)) {
                    Bitmap t = thumbnail(bf);
                    main.post(() -> {
                        cacheThumb(key, t);
                        refreshWallpaperRows();
                    });
                }
            }
            List<String> ids = new ArrayList<>();
            for (Wallpapers.Photo p : Wallpapers.BUILT_IN) ids.add(p.id);
            for (File f : Wallpapers.userPictures()) {
                String key = thumbKey(f);
                if (thumbs.containsKey(key)) continue;
                Bitmap t = thumbnail(f);
                main.post(() -> {
                    cacheThumb(key, t);
                    refreshWallpaperRows();
                });
            }
            for (File f : LiveWallpapers.userVideos()) {
                String key = thumbKey(f);
                if (thumbs.containsKey(key)) continue;
                Bitmap t = videoThumbnail(f);
                main.post(() -> {
                    cacheThumb(key, t);
                    refreshWallpaperRows();
                });
            }
            if (Wallpapers.custom(ctx) != null) ids.add(Wallpapers.CUSTOM);
            for (String id : ids) {
                boolean ok = Wallpapers.CUSTOM.equals(id) || Wallpapers.fetch(ctx, id);
                File f = ok ? Wallpapers.file(ctx, id) : null;
                Bitmap t = f != null && !thumbs.containsKey(id) ? thumbnail(f) : null;
                main.post(() -> {
                    if (!ok) failed.add(id);
                    cacheThumb(id, t);
                    refreshWallpaperRows();
                });
            }
            // The live catalogue: refresh it (a few KB), then make each video's thumbnail.
            if (!LiveWallpapers.katalogCache(ctx).isEmpty() || LiveWallpapers.fetchCatalog(ctx)) {
                for (LiveWallpapers.Entry e : LiveWallpapers.katalogCache(ctx)) {
                    String id = LiveWallpapers.LIVE + e.id;
                    Bitmap t = null;
                    if (LiveWallpapers.fetchThumb(ctx, e)) {
                        File tf = LiveWallpapers.thumbFile(ctx, e);
                        if (tf != null && !thumbs.containsKey(id)) t = thumbnail(tf);
                    }
                    Bitmap thumb = t;
                    main.post(() -> {
                        cacheThumb(id, thumb);
                        refreshWallpaperRows();
                    });
                }
            }
            main.post(() -> fetchingWallpapers = false);
        }, "wallpaper-thumbs").start();
    }

    /** Downscaled to about 240 px wide: enough for the list's 96 dp preview. */
    private static Bitmap thumbnail(File f) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getPath(), o);
        o.inSampleSize = 1;
        while (o.outWidth / (o.inSampleSize * 2) >= 240) o.inSampleSize *= 2;
        o.inJustDecodeBounds = false;
        o.inPreferredConfig = Bitmap.Config.RGB_565;
        return BitmapFactory.decodeFile(f.getPath(), o);
    }

    /** One frame of one of your own videos, downscaled like the photo thumbnails. */
    private static Bitmap videoThumbnail(File f) {
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(f.getPath());
            Bitmap b = r.getFrameAtTime(1_000_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
            if (b == null) b = r.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
            if (b == null) b = r.getFrameAtTime();
            if (b == null) return null;
            if (b.getWidth() > 240) {
                Bitmap s = Bitmap.createScaledBitmap(b, 240,
                        Math.max(1, b.getHeight() * 240 / b.getWidth()), true);
                if (s != b) b.recycle();
                b = s;
            }
            return b;
        } catch (Exception e) {
            return null;
        } finally {
            try {
                r.release();
            } catch (Exception ignored) { // release() declares IOException on newer platforms
            }
        }
    }

    /** A picture replaced under the same name gets a new thumbnail. */
    private static String thumbKey(File f) {
        return Wallpapers.FILE + f.getName() + "@" + f.lastModified();
    }

    static String baseName(String file) {
        int dot = file.lastIndexOf('.');
        return dot > 0 ? file.substring(0, dot) : file;
    }

    private void openUsagePicker() {
        Set<String> excluded = LauncherSettings.usageExcluded(ctx);
        int from = row;
        worker.execute(() -> {
            List<AppEntry> apps = AppRepository.load(ctx);
            main.post(() -> {
                if (col != 1 || cat != USAGE || picker != null || row != from) return; // moved on meanwhile
                List<Row> items = new ArrayList<>();
                List<String> seen = new ArrayList<>();
                for (AppEntry a : apps) {
                    if (seen.contains(a.pkg)) continue;
                    seen.add(a.pkg);
                    Row r = new Row(CHECK, a.label);
                    r.sub = a.pkg.equals(LIVE_TV) ? "TV Langsung: HDMI, AV, dan antena" : null;
                    r.checked = excluded.contains(a.pkg);
                    r.action = () -> {
                        r.checked = !r.checked;
                        LauncherSettings.setUsageExcluded(ctx, a.pkg, r.checked);
                    };
                    items.add(r);
                }
                // Apps already left out first (Live TV), then A–Z.
                items.sort((x, y) -> x.checked != y.checked ? (x.checked ? -1 : 1) : x.label.compareToIgnoreCase(y.label));
                openPicker("Kecualikan", items, 0);
            });
        });
    }

    // ---------------------------------------------------------------- views

    private void render() {
        // On Button Mapper every button works normally, so a remapping can always be undone here.
        RemoteAccessibilityService.editing = shown && cat == BUTTONS;
        if (picker == null) rows = rowsFor(cat);
        main.removeCallbacks(netTick);
        if (cat == NET && picker == null) {
            netShown = netState();
            main.postDelayed(netTick, netBusy() ? 500 : NET_REFRESH_MS); // runs again from here
        }
        main.removeCallbacks(speedTick);
        if (cat == SPEED && picker == null && speedRunning) main.postDelayed(speedTick, 500); // live readout
        for (int i = 0; i < catViews.size(); i++) {
            // The open category stays marked while its rows have focus.
            catViews.get(i).setBackgroundResource(i == cat && col == 1 ? R.drawable.row_selected : 0);
        }
        View c = catViews.get(cat);
        catScroll.post(() -> catScroll.smoothScrollTo(0, Math.max(0, c.getTop() - px(54))));
        crumb.setText("/  " + CATS[cat] + (picker != null ? "  /  " + pickerTitle : ""));
        paneTitle.setText(picker != null ? pickerTitle : CATS[cat]);
        paneSub.setText(inWallpaperList() ? "Geser untuk pratinjau  ·  OK untuk memasang"
                : picker != null ? count(picker) : CAT_SUBS[cat]);
        renderRows();
    }

    private void renderRows() {
        rowList.removeAllViews();
        rowViews.clear();
        List<Row> list = current();
        row = list.isEmpty() ? 0 : Math.max(0, Math.min(row, list.size() - 1));
        for (int i = 0; i < list.size(); i++) {
            Row r = list.get(i);
            if (r.heading != null) rowList.addView(heading(r.heading), new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            View v = rowView(r);
            rowList.addView(v, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            rowViews.add(v);
        }
        if (col == 0) scroll.scrollTo(0, 0);
        else scrollToFocus();
        host.onFocusMoved();
    }

    /** "441 items", "1 item"; nothing while a list only says it's loading (or couldn't). */
    private static String count(List<Row> list) {
        if (list.size() == 1 && list.get(0).type == INFO) return "";
        return list.size() == 1 ? "1 item" : list.size() + " item";
    }

    private void scrollToFocus() {
        View f = row < rowViews.size() ? rowViews.get(row) : null;
        if (f != null) scroll.post(() -> scroll.smoothScrollTo(0, Math.max(0, f.getTop() - px(70))));
    }

    /** A thin line with a small title, between groups of rows (Row.heading). */
    private View heading(String title) {
        LinearLayout h = new LinearLayout(ctx);
        h.setOrientation(LinearLayout.VERTICAL);
        h.setPadding(px(16), px(14), px(14), px(4));
        View line = new View(ctx);
        line.setBackgroundColor(0x2BFFE4C8);
        h.addView(line, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, px(1))));
        TextView t = text(11.5f, 600, 0xFFFFD166);
        t.setText(title.toUpperCase(Locale.ROOT));
        t.setLetterSpacing(0.08f);
        LinearLayout.LayoutParams tl = wrap();
        tl.topMargin = px(11);
        h.addView(t, tl);
        return h;
    }

    private View rowView(Row r) {
        LinearLayout v = new LinearLayout(ctx);
        v.setGravity(Gravity.CENTER_VERTICAL);
        v.setMinimumHeight(px(58));
        v.setPadding(px(16), px(9), px(14), px(9));
        if (r.thumbSlot) {
            ImageView t = new ImageView(ctx);
            t.setBackgroundResource(R.drawable.tile_bg);
            t.setClipToOutline(true);
            t.setScaleType(ImageView.ScaleType.CENTER_CROP);
            if (r.thumb != null) t.setImageBitmap(r.thumb);
            LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(px(96), px(54));
            tl.setMarginEnd(px(16));
            v.addView(t, tl);
        }

        if (r.icon != null) {
            ImageView i = new ImageView(ctx);
            i.setImageDrawable(r.icon);
            LinearLayout.LayoutParams il = new LinearLayout.LayoutParams(px(32), px(32));
            il.setMarginEnd(px(14));
            v.addView(i, il);
        }
        LinearLayout texts = new LinearLayout(ctx);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView label = text(16, 500, TEXT);
        label.setText(r.label);
        texts.addView(label);
        if (!TextUtils.isEmpty(r.sub)) {
            TextView sub = text(12, 400, DIM);
            sub.setSingleLine(false);
            sub.setMaxLines(2);
            sub.setText(r.sub);
            LinearLayout.LayoutParams slp = wrap();
            slp.topMargin = px(3);
            texts.addView(sub, slp);
        }
        v.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        String value = r.value != null ? r.value.get() : null;
        switch (r.type) {
            case TOGGLE:
                boolean isOn = r.on != null ? r.on.getAsBoolean() : LauncherSettings.flag(ctx, r.key);
                v.addView(switchView(isOn), margin(new LinearLayout.LayoutParams(px(44), px(26))));
                break;
            case CHOICE:
            case PICKER: {
                TextView pill = text(13.5f, 600, 0xFFFFE5C2);
                pill.setText(r.type == CHOICE ? r.names[indexOf(r.values, LauncherSettings.choice(ctx, r.key))] : value);
                pill.setBackgroundResource(R.drawable.pill_bg);
                pill.setPadding(px(12), px(5), px(12), px(5));
                v.addView(pill, margin(wrap()));
                v.addView(icon(R.drawable.ic_chevron, DIM, 18), new LinearLayout.LayoutParams(px(20), px(20)));
                break;
            }
            case ACTION:
                if (r.busy) {
                    android.widget.ProgressBar spin = new android.widget.ProgressBar(ctx);
                    spin.setIndeterminate(true);
                    spin.setIndeterminateTintList(ColorStateList.valueOf(DIM));
                    v.addView(spin, margin(new LinearLayout.LayoutParams(px(18), px(18))));
                }
                if (!TextUtils.isEmpty(value)) {
                    boolean asking = (r.id == null && confirmForget) || (r.id != null && r.id.equals(confirmPhone));
                    TextView t = text(14, 500, asking ? AMBER : DIM);
                    t.setText(value);
                    v.addView(t, margin(wrap()));
                }
                v.addView(icon(R.drawable.ic_chevron, DIM, 18), new LinearLayout.LayoutParams(px(20), px(20)));
                break;
            case INFO:
                if (!TextUtils.isEmpty(value)) {
                    TextView t = text(14, 500, DIM);
                    t.setText(value);
                    v.addView(t, margin(wrap()));
                }
                break;
            case CHECK: {
                ImageView check = icon(R.drawable.ic_check, GREEN, 20);
                check.setVisibility(r.checked ? View.VISIBLE : View.INVISIBLE);
                v.addView(check, margin(new LinearLayout.LayoutParams(px(22), px(22))));
                break;
            }
        }
        return v;
    }

    private View switchView(boolean on) {
        FrameLayout track = new FrameLayout(ctx);
        track.setBackgroundResource(on ? R.drawable.switch_track_on : R.drawable.switch_track);
        View knob = new View(ctx);
        knob.setBackgroundResource(R.drawable.switch_knob);
        FrameLayout.LayoutParams k = new FrameLayout.LayoutParams(px(20), px(20),
                Gravity.CENTER_VERTICAL | (on ? Gravity.END : Gravity.START));
        k.setMargins(px(3), 0, px(3), 0);
        track.addView(knob, k);
        return track;
    }

    // ---------------------------------------------------------------- helpers

    private Row toggle(String key, String label, String sub) {
        Row r = new Row(TOGGLE, label);
        r.key = key;
        r.sub = sub;
        return r;
    }

    private Row choice(String key, String label, String sub, int[] values, String[] names) {
        Row r = new Row(CHOICE, label);
        r.key = key;
        r.sub = sub;
        r.values = values;
        r.names = names;
        return r;
    }

    private Row info(String label, String value) {
        Row r = new Row(INFO, label);
        r.value = () -> value;
        return r;
    }

    private static int indexOf(int[] values, int v) {
        for (int i = 0; i < values.length; i++) if (values[i] == v) return i;
        return 0;
    }

    private static String label(PackageManager pm, String pkg) {
        try {
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (PackageManager.NameNotFoundException e) {
            return pkg;
        }
    }

    private LinearLayout.LayoutParams margin(LinearLayout.LayoutParams lp) {
        lp.setMarginStart(px(12));
        return lp;
    }

    private ImageView boxedIcon(int res, int iconColor, int bgColor, int strokeColor, int radiusDp, int padDp) {
        ImageView i = new ImageView(ctx);
        i.setImageResource(res);
        i.setImageTintList(ColorStateList.valueOf(iconColor));
        i.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int p = px(padDp);
        i.setPadding(p, p, p, p);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(bgColor);
        bg.setCornerRadius(px(radiusDp));
        bg.setStroke(Math.max(1, Math.round(1f * dp)), strokeColor);
        i.setBackground(bg);
        return i;
    }

    private ImageView icon(int res, int color, int sizeDp) {
        ImageView i = new ImageView(ctx);
        i.setImageResource(res);
        i.setImageTintList(ColorStateList.valueOf(color));
        i.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int pad = Math.max(0, px(1));
        i.setPadding(pad, pad, pad, pad);
        return i;
    }

    private int px(float dps) {
        return Math.round(dps * dp);
    }

    private LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private TextView text(float sp, int weight, int color) {
        TextView t = new TextView(ctx);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(Fonts.outfit(ctx, weight));
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setIncludeFontPadding(false);
        return t;
    }
}
