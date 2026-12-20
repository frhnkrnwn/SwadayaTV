package com.swadaya.app;

import android.content.Context;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import dadb.AdbKeyPair;
import dadb.AdbShellResponse;
import dadb.Dadb;

/**
 * One ADB connection to the TV. All methods block, so callers run them on a background thread.
 *
 * The phone is the ADB host: it speaks the adb protocol to the TV's adbd itself, with no computer
 * and no adb binary in between. The key pair lives in the app's no-backup private storage; the TV
 * asks once whether to trust it ("Allow USB debugging?").
 */
final class Tv {

    /** The launcher this app installs and makes Home. */
    static final String SWADAYA_TV = "com.swadaya.tv";
    /** Maximum apps stored in SwadayaTV's dock.txt (matches DockConfig.MAX). */
    static final int DOCK_MAX = 7;
    private static final String DOCK_PATH = "/sdcard/Android/data/" + SWADAYA_TV + "/files/dock.txt";

    private final Context ctx;
    private volatile Dadb dadb;
    private int refs = 1;
    private final Map<String, String> resolvedComponents = Collections.synchronizedMap(new LinkedHashMap<>());

    volatile String host = "";
    volatile int port = 5555;
    /** Human-readable TV display name shown in the UI (never raw sdk_gphone64_x86_64). */
    volatile String model = "";
    /** Raw ro.product.model kept for backward-compatible RestoreStore matching. */
    volatile String rawModel = "";
    volatile String brand = "";
    volatile String brandDisplay = "";
    volatile String androidVersion = "";

    Tv(Context ctx) {
        this.ctx = ctx.getApplicationContext();
    }

    /** Retains this shared Tv session for another Activity (e.g. RemoteActivity). */
    synchronized Tv acquire() {
        refs++;
        return this;
    }

    /** Releases one Activity's hold; closes the underlying ADB socket only when the last owner exits. */
    synchronized void release() {
        refs--;
        if (refs <= 0) {
            refs = 0;
            close();
        }
    }

    boolean connected() {
        return dadb != null;
    }

    /** Parses an ADB TCP port in [1..65535]; blank defaults to 5555; invalid returns -1. */
    static int parsePort(String raw) {
        String s = raw == null ? "" : raw.trim();
        if (s.isEmpty()) {
            return 5555;
        }
        try {
            int p = Integer.parseInt(s);
            return (p >= 1 && p <= 65535) ? p : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private File[] resolveKeyFiles() {
        File dir = ctx.getNoBackupFilesDir();
        if (dir == null) {
            dir = ctx.getFilesDir();
        }
        File priv = new File(dir, "adbkey");
        File pub = new File(dir, "adbkey.pub");

        // Seamlessly migrate legacy keys from getFilesDir() so existing paired TVs stay trusted
        // while removing private RSA keys from the cloud-backup directory.
        File legacyPriv = new File(ctx.getFilesDir(), "adbkey");
        File legacyPub = new File(ctx.getFilesDir(), "adbkey.pub");
        if ((!priv.isFile() || !pub.isFile())
                && legacyPriv.isFile() && legacyPub.isFile()
                && !legacyPriv.equals(priv)) {
            try {
                copyKeyFile(legacyPriv, priv);
                copyKeyFile(legacyPub, pub);
                //noinspection ResultOfMethodCallIgnored
                legacyPriv.delete();
                //noinspection ResultOfMethodCallIgnored
                legacyPub.delete();
            } catch (IOException ignored) {
            }
        }
        if (!priv.isFile() || !pub.isFile()) {
            AdbKeyPair.Companion.generate(priv, pub);
        }
        restrictOwnerOnly(priv);
        restrictOwnerOnly(pub);
        return new File[]{priv, pub};
    }

    private static void copyKeyFile(File src, File dst) throws IOException {
        try (FileInputStream in = new FileInputStream(src);
             FileOutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
        }
    }

    private static void restrictOwnerOnly(File f) {
        if (f == null || !f.exists()) return;
        //noinspection ResultOfMethodCallIgnored
        f.setReadable(false, false);
        //noinspection ResultOfMethodCallIgnored
        f.setReadable(true, true);
        //noinspection ResultOfMethodCallIgnored
        f.setWritable(false, false);
        //noinspection ResultOfMethodCallIgnored
        f.setWritable(true, true);
    }

    synchronized void connect(String host, int port) throws Exception {
        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException("Port ADB harus di antara 1 dan 65535.");
        }
        close();
        File[] keyFiles = resolveKeyFiles();
        AdbKeyPair keys = AdbKeyPair.Companion.read(keyFiles[0], keyFiles[1]);
        Dadb d = Dadb.Companion.create(host, port, keys, 8000, 0, false);

        // Read the TV's identity on the new connection before making it "the" connection: a TV
        // that accepts the socket but never answers must not leave a half-open session behind.
        String newRawModel;
        String newDisplayName;
        String newBrand;
        String newBrandDisplay;
        String newVersion;
        try {
            newRawModel = shell("getprop ro.product.model", d).trim();
            String market = shell("getprop ro.product.marketname", d).trim();
            if (market.isEmpty()) {
                market = shell("getprop ro.vendor.product.marketname", d).trim();
            }
            String devName = shell("settings get global device_name 2>/dev/null", d).trim();
            if ("null".equalsIgnoreCase(devName)) {
                devName = "";
            }
            String b = shell("getprop ro.product.brand", d).trim();
            String manufacturer = shell("getprop ro.product.manufacturer", d).trim();
            if (b.isEmpty()) {
                b = manufacturer;
            }
            newBrand = (b + " " + manufacturer).toLowerCase(Locale.ROOT).trim();
            newBrandDisplay = formatBrandDisplay(b, manufacturer);
            newDisplayName = formatDeviceDisplayName(market, devName, newRawModel, newBrandDisplay);
            newVersion = shell("getprop ro.build.version.release", d).trim();
        } catch (Throwable e) {
            quietClose(d);
            throw e;
        }
        if (newRawModel.isEmpty() && newVersion.isEmpty()) {
            quietClose(d);
            throw new IOException("TV tersambung tetapi tidak menjawab perintah ADB.");
        }

        this.dadb = d;
        this.host = host;
        this.port = port;
        this.rawModel = newRawModel.isEmpty() ? "Android TV" : newRawModel;
        this.model = newDisplayName;
        this.brand = newBrand;
        this.brandDisplay = newBrandDisplay;
        this.androidVersion = newVersion;
        this.resolvedComponents.clear();
    }

    /**
     * Converts raw Android property/codename strings (such as {@code sdk_gphone64_x86_64} or
     * {@code AOSP TV on x86}) into a concise, human-friendly TV label in Bahasa Indonesia.
     */
    static String formatDeviceDisplayName(String marketName, String settingsDeviceName,
                                          String modelProp, String brandDisplay) {
        String mkt = cleanToken(marketName);
        String dev = cleanToken(settingsDeviceName);
        String mod = cleanToken(modelProp);
        String br = cleanToken(brandDisplay);

        String chosen = !mkt.isEmpty() && !isEmulatorToken(mkt) ? mkt
                : (!dev.isEmpty() && !isEmulatorToken(dev) ? dev : mod);

        if (chosen.isEmpty()) {
            return br.isEmpty() || isGenericGoogleBrand(br) ? "TV Android" : "TV " + br;
        }
        if (isEmulatorToken(chosen)) {
            return "TV Android (Emulator)";
        }

        // Replace internal underscore codenames ("MiTV_MOOQ0") with clean spacing.
        String tidy = chosen.replace('_', ' ').replaceAll("\\s+", " ").trim();
        if (!br.isEmpty() && !isGenericGoogleBrand(br)
                && !tidy.toLowerCase(Locale.ROOT).contains(br.toLowerCase(Locale.ROOT).split("[ (]")[0])) {
            String shortBrand = br.split("\\s*\\(")[0].trim();
            if (!shortBrand.isEmpty() && !tidy.toLowerCase(Locale.ROOT).startsWith(shortBrand.toLowerCase(Locale.ROOT))) {
                tidy = shortBrand + " " + tidy;
            }
        }
        if (tidy.length() > 30) {
            tidy = tidy.substring(0, 29).trim() + "…";
        }
        return tidy;
    }

    private static String cleanToken(String s) {
        if (s == null) return "";
        String t = s.replaceAll("[\\r\\n\\p{Cntrl}]", " ").trim();
        return "null".equalsIgnoreCase(t) || "unknown".equalsIgnoreCase(t) ? "" : t;
    }

    private static boolean isEmulatorToken(String s) {
        String low = s.toLowerCase(Locale.ROOT);
        return low.startsWith("sdk_")
                || low.startsWith("sdk ")
                || low.contains("gphone")
                || low.startsWith("emu64")
                || low.startsWith("emulator")
                || low.startsWith("generic_")
                || low.startsWith("aosp ")
                || low.startsWith("android sdk built for")
                || low.contains("x86_64")
                || low.endsWith("_x86")
                || low.endsWith("_arm64")
                || low.equals("mainline");
    }

    private static boolean isGenericGoogleBrand(String br) {
        String low = br.toLowerCase(Locale.ROOT);
        return low.equals("google") || low.equals("android") || low.startsWith("google (");
    }

    /** Formats a clean human-readable brand label without repeating identical brand/manufacturer tokens. */
    static String formatBrandDisplay(String brandProp, String manufacturerProp) {
        String b = brandProp == null ? "" : brandProp.trim();
        String m = manufacturerProp == null ? "" : manufacturerProp.trim();
        String chosen;
        if (b.isEmpty()) {
            chosen = m;
        } else if (m.isEmpty() || b.equalsIgnoreCase(m)
                || b.toLowerCase(Locale.ROOT).contains(m.toLowerCase(Locale.ROOT))) {
            chosen = b;
        } else if (m.toLowerCase(Locale.ROOT).contains(b.toLowerCase(Locale.ROOT))) {
            chosen = m;
        } else {
            return prettyBrandWord(b) + " (" + prettyBrandWord(m) + ")";
        }
        return prettyBrandWord(chosen);
    }

    private static String prettyBrandWord(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        if (raw.length() <= 3 && raw.equalsIgnoreCase(raw)) {
            return raw.toUpperCase(Locale.ROOT);
        }
        return Character.toUpperCase(raw.charAt(0)) + raw.substring(1);
    }

    private static void quietClose(Dadb d) {
        try {
            d.close();
        } catch (Throwable ignored) {
        }
    }

    String shell(String command) throws IOException {
        return shell(command, dadb);
    }

    private String shell(String command, Dadb d) throws IOException {
        if (d == null) {
            throw new IOException("Belum tersambung ke TV.");
        }
        AdbShellResponse r = d.shell(command);
        String out = r.getOutput();
        return out == null ? "" : out;
    }

    /** Enabled packages for user 0. */
    List<String> enabledPackages() throws IOException {
        return parsePackages(shell("pm list packages -e --user 0"));
    }

    /** Disabled packages for user 0. */
    List<String> disabledPackages() throws IOException {
        return parsePackages(shell("pm list packages -d --user 0"));
    }

    static List<String> parsePackages(String out) {
        List<String> list = new ArrayList<>();
        if (out == null) {
            return list;
        }
        for (String line : out.split("\\r?\\n")) {
            if (line.startsWith("package:")) {
                String p = line.substring("package:".length()).trim();
                if (!p.isEmpty()) {
                    list.add(p);
                }
            }
        }
        return list;
    }

    /**
     * Real usable Home launcher packages on this TV, excluding boot/provisioning stubs
     * ({@code FallbackHome}, {@code setupwraith}, {@code tv.settings}, factory-test stubs)
     * that declare {@code CATEGORY_HOME} but cannot serve as an interactive user Home screen.
     */
    List<String> homeClaims() throws IOException {
        return usableHomeLaunchers(shell(
                "cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.HOME"));
    }

    static List<String> usableHomeLaunchers(String queryOut) {
        List<String> out = new ArrayList<>();
        if (queryOut == null) {
            return out;
        }
        for (String line : queryOut.split("\\r?\\n")) {
            String s = line.trim();
            int slash = s.indexOf('/');
            if (slash <= 0 || slash >= s.length() - 1) {
                continue;
            }
            String pkg = s.substring(0, slash).trim();
            String cls = s.substring(slash + 1).trim();
            if (!isValidPkg(pkg) || !cls.matches("[A-Za-z0-9_.$]+")) {
                continue;
            }
            if (cls.endsWith("FallbackHome") || cls.endsWith("RecoveryActivity")) {
                continue;
            }
            if (!isUsableHomePackage(pkg)) {
                continue;
            }
            if (!out.contains(pkg)) {
                out.add(pkg);
            }
        }
        return out;
    }

    static boolean isUsableHomePackage(String pkg) {
        if (!isValidPkg(pkg)) {
            return false;
        }
        if ("android".equals(pkg)
                || "com.android.settings".equals(pkg)
                || "com.android.tv.settings".equals(pkg)
                || "com.android.provision".equals(pkg)
                || "com.google.android.tungsten.setupwraith".equals(pkg)
                || "com.tcl.keycustomfunctionservice".equals(pkg)) {
            return false;
        }
        String low = pkg.toLowerCase(Locale.ROOT);
        return !low.contains("factorytest")
                && !low.contains("factory_test")
                && !low.contains("factorymode");
    }

    static List<String> filterUsableHomePackages(List<String> pkgs) {
        List<String> out = new ArrayList<>();
        if (pkgs == null) {
            return out;
        }
        for (String p : pkgs) {
            if (isUsableHomePackage(p) && !out.contains(p)) {
                out.add(p);
            }
        }
        return out;
    }

    /** The package that currently owns Home, or "". */
    String homeOwner() {
        try {
            String out = shell("cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME");
            String last = "";
            for (String line : out.split("\\r?\\n")) {
                if (!line.trim().isEmpty()) {
                    last = line.trim();
                }
            }
            int slash = last.indexOf('/');
            if (slash > 0) {
                String pkg = last.substring(0, slash).trim();
                String cls = last.substring(slash + 1).trim();
                if (!cls.endsWith("FallbackHome") && isUsableHomePackage(pkg)) {
                    return pkg;
                }
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    /** The package of the active keyboard, or "". */
    String keyboardPackage() {
        try {
            String s = shell("settings get secure default_input_method").trim();
            int slash = s.indexOf('/');
            String pkg = slash > 0 ? s.substring(0, slash) : s;
            return isValidPkg(pkg) ? pkg : "";
        } catch (Throwable e) {
            return "";
        }
    }

    /** Returns true when the TV reports the package as disabled afterwards. */
    boolean disable(String pkg) throws IOException {
        if (!isValidPkg(pkg)) {
            throw new IOException("Nama paket tidak valid.");
        }
        String out = shell("pm disable-user --user 0 " + pkg);
        return out.contains("disabled-user") || out.contains("new state: disabled");
    }

    boolean enable(String pkg) throws IOException {
        if (!isValidPkg(pkg)) {
            throw new IOException("Nama paket tidak valid.");
        }
        String out = shell("pm enable --user 0 " + pkg);
        return out.contains("new state: enabled") || out.contains("enabled");
    }

    /** A version that names itself, so the app can say what is on the TV and what it installed. */
    static final class AppVersion {
        final String name; // may be "" when the package states no name
        final long code;   // 0 when the package states no code

        AppVersion(String name, long code) {
            this.name = name == null ? "" : name.trim();
            this.code = code;
        }

        boolean isEmpty() {
            return name.isEmpty() && code == 0;
        }

        /** "1.2.30 (build 83)", or just the part that is known. */
        String text() {
            if (name.isEmpty()) {
                return "build " + code;
            }
            return code == 0 ? name : name + " (build " + code + ")";
        }
    }

    /** The version of an installed package, or null when the TV doesn't have it. */
    AppVersion installedVersion(String pkg) throws IOException {
        if (!isValidPkg(pkg)) {
            return null;
        }
        String out = shell("dumpsys package " + pkg);
        String name = "";
        long code = 0;
        for (String raw : out.split("\\r?\\n")) {
            String line = raw.trim();
            if (name.isEmpty() && line.startsWith("versionName=")) {
                name = line.substring("versionName=".length()).trim();
            } else if (code == 0 && line.startsWith("versionCode=")) {
                // "versionCode=83 minSdk=26 targetSdk=36"
                String rest = line.substring("versionCode=".length()).trim();
                int space = rest.indexOf(' ');
                try {
                    code = Long.parseLong(space > 0 ? rest.substring(0, space) : rest);
                } catch (Exception ignored) {
                    code = 0;
                }
            }
            if (!name.isEmpty() && code != 0) {
                break;
            }
        }
        AppVersion v = new AppVersion(name, code);
        return v.isEmpty() ? null : v;
    }

    void installApk(File apk) throws IOException {
        Dadb d = dadb;
        if (d == null) {
            throw new IOException("Belum tersambung ke TV.");
        }
        d.install(apk, "-r");
    }

    /**
     * Grants SwadayaTV's optional permissions over ADB (matching scripts/build-and-install.sh),
     * so Now Playing, Penjaga layar, Remote HP PIN overlay, DNS Pribadi, and Paling sering dipakai
     * work immediately without a PC. Any permission refused by a TV firmware is ignored safely.
     */
    void grantSwadayaPermissions() {
        String p = SWADAYA_TV;
        String cmd = "for perm in "
                + "android.permission.READ_EXTERNAL_STORAGE "
                + "android.permission.WRITE_EXTERNAL_STORAGE "
                + "android.permission.ACCESS_FINE_LOCATION "
                + "android.permission.ACCESS_COARSE_LOCATION "
                + "android.permission.DUMP "
                + "android.permission.PACKAGE_USAGE_STATS "
                + "android.permission.WRITE_SECURE_SETTINGS; do "
                + "pm grant " + p + " $perm 2>/dev/null || true; done; "
                + "for op in MANAGE_EXTERNAL_STORAGE GET_USAGE_STATS SYSTEM_ALERT_WINDOW REQUEST_INSTALL_PACKAGES; do "
                + "appops set " + p + " $op allow 2>/dev/null || true; done";
        try {
            shell(cmd);
        } catch (Throwable ignored) {
        }
    }

    /** Makes SwadayaTV the Home app (Android 10+). */
    void setSwadayaHome() throws IOException {
        shell("cmd package set-home-activity " + SWADAYA_TV + "/" + SWADAYA_TV + ".MainActivity");
    }

    // ---- Remote control & Dock editor (used by RemoteActivity) ----

    /** Sends one remote key (android.view.KeyEvent code) to the TV. */
    void key(int keyCode) throws IOException {
        shell("input keyevent " + keyCode);
    }

    /** {current, max} for the music stream, or null when the TV uses fixed HDMI/CEC audio or doesn't report it. */
    int[] volume() throws IOException {
        String out = shell("cmd media_session volume --stream 3 --get 2>/dev/null"
                + " || media volume --stream 3 --get 2>/dev/null"
                + " || dumpsys audio 2>/dev/null");
        return parseVolumeOutput(out);
    }

    static int[] parseVolumeOutput(String out) {
        if (out == null || out.isEmpty()) {
            return null;
        }
        Matcher m = Pattern.compile("volume is\\s+(\\d+)\\s+in range\\s+\\[(\\d+)\\.\\.(\\d+)\\]")
                .matcher(out);
        boolean found = m.find();
        if (!found) {
            m = Pattern.compile("(\\d+)\\D+\\[(\\d+)\\.\\.(\\d+)\\]").matcher(out);
            found = m.find();
        }
        if (found) {
            int cur = Integer.parseInt(m.group(1));
            int max = Integer.parseInt(m.group(3));
            if (max > 0) {
                return new int[]{Math.max(0, Math.min(cur, max)), max};
            }
        }
        // Fallback: parse dumpsys audio's STREAM_MUSIC section on Android 12–15 TVs without `media`.
        int idx = out.indexOf("- STREAM_MUSIC:");
        if (idx >= 0) {
            String block = out.substring(idx, Math.min(out.length(), idx + 900));
            int nextStream = block.indexOf("\n- STREAM_", 15);
            if (nextStream > 0) {
                block = block.substring(0, nextStream);
            }
            Matcher maxM = Pattern.compile("Max:\\s*(\\d+)").matcher(block);
            if (maxM.find()) {
                int max = Integer.parseInt(maxM.group(1));
                if (max > 0) {
                    Matcher curM = Pattern.compile("streamVolume:(\\d+)").matcher(block);
                    if (!curM.find()) {
                        curM = Pattern.compile("\\((?:speaker|hdmi|tv_out|headset|usb_device|bt_a2dp)\\):\\s*(\\d+)",
                                Pattern.CASE_INSENSITIVE).matcher(block);
                    }
                    if (!curM.find()) {
                        curM = Pattern.compile("Current:[^\\n]*?\\):\\s*(\\d+)").matcher(block);
                    }
                    if (curM.find()) {
                        int cur = Integer.parseInt(curM.group(1));
                        return new int[]{Math.max(0, Math.min(cur, max)), max};
                    }
                }
            }
        }
        return null;
    }

    void volumeSet(int v) throws IOException {
        int clamped = Math.max(0, v);
        shell("cmd media_session volume --stream 3 --set " + clamped + " 2>/dev/null"
                + " || media volume --stream 3 --set " + clamped + " 2>/dev/null");
    }

    /** Package of the app currently in front on the TV, or "" when unknown. */
    String foregroundPackage() throws IOException {
        String out = shell("dumpsys activity activities | grep -m1 -E 'topResumedActivity|mResumedActivity'");
        if (out == null) return "";
        Matcher m = Pattern.compile(" ([a-zA-Z][a-zA-Z0-9_.]*)/").matcher(out);
        return m.find() ? m.group(1) : "";
    }

    /**
     * Safely formats an {@code input text '...'} shell command so {@code /system/bin/sh} never
     * interprets shell metacharacters ({@code ; & | $ ` ( ) * ? < > \ "}). Returns {@code null}
     * when no printable characters remain.
     */
    static String formatInputTextCommand(String s) {
        if (s == null || s.isEmpty()) {
            return null;
        }
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == ' ') {
                b.append("%s");
            } else if (c >= 0x21 && c <= 0x7E && c != '\'') {
                b.append(c);
            }
        }
        if (b.length() == 0) {
            return null;
        }
        return "input text '" + b + "'";
    }

    void inputText(String s) throws IOException {
        String cmd = formatInputTextCommand(s);
        if (cmd != null) {
            shell(cmd);
        }
    }

    /**
     * Every launchable TV app: queries BOTH LEANBACK_LAUNCHER (native Android TV apps such as
     * SwadayaTV, YouTube TV, Netflix TV, Android TV Settings) AND regular LAUNCHER apps, caching
     * their exact component names so {@link #launch(String)} works for Leanback-only apps too.
     */
    List<String> launcherPackages() throws IOException {
        String leanback = shell("cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.LEANBACK_LAUNCHER");
        String phone = shell("cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER");
        Map<String, String> merged = mergeLauncherQueries(leanback, phone);
        synchronized (resolvedComponents) {
            resolvedComponents.clear();
            resolvedComponents.putAll(merged);
        }
        return new ArrayList<>(merged.keySet());
    }

    static Map<String, String> mergeLauncherQueries(String leanbackOut, String launcherOut) {
        Map<String, String> out = new LinkedHashMap<>();
        out.putAll(parseComponents(leanbackOut));
        for (Map.Entry<String, String> e : parseComponents(launcherOut).entrySet()) {
            if (!out.containsKey(e.getKey())) {
                out.put(e.getKey(), e.getValue());
            }
        }
        return out;
    }

    static Map<String, String> parseComponents(String out) {
        Map<String, String> map = new LinkedHashMap<>();
        if (out == null) {
            return map;
        }
        for (String line : out.split("\\r?\\n")) {
            String s = line.trim();
            int slash = s.indexOf('/');
            if (slash > 0 && slash < s.length() - 1) {
                String pkg = s.substring(0, slash).trim();
                String cls = s.substring(slash + 1).trim();
                if (isValidPkg(pkg) && cls.matches("[A-Za-z0-9_.$]+") && !map.containsKey(pkg)) {
                    map.put(pkg, pkg + "/" + cls);
                }
            }
        }
        return map;
    }

    /** Opens an app on the TV by package name (supports both Leanback TV and phone activities). */
    void launch(String pkg) throws IOException {
        if (!isValidPkg(pkg)) {
            throw new IOException("Nama paket tidak valid.");
        }
        String comp;
        synchronized (resolvedComponents) {
            comp = resolvedComponents.get(pkg);
        }
        if (comp == null) {
            launcherPackages();
            synchronized (resolvedComponents) {
                comp = resolvedComponents.get(pkg);
            }
        }
        if (comp != null) {
            String res = shell("am start -n " + comp + " 2>&1");
            if (!res.contains("Error") && !res.contains("Exception")) {
                return;
            }
        }
        shell("monkey -p " + pkg + " -c android.intent.category.LEANBACK_LAUNCHER -c android.intent.category.LAUNCHER 1");
    }

    /** Reads SwadayaTV's dock.txt from the TV's shared app folder. */
    List<String> readDock() throws IOException {
        String out = shell("cat " + DOCK_PATH + " 2>/dev/null || true");
        return parseDock(out);
    }

    /** Writes SwadayaTV's dock.txt atomically over ADB and refreshes Home if SwadayaTV is in front. */
    void writeDock(List<String> pkgs) throws IOException {
        List<String> clean = cleanDock(pkgs);
        StringBuilder sb = new StringBuilder("# Dock apps, left to right (edited on the TV or phone)\\n");
        for (String p : clean) {
            sb.append(p).append("\\n");
        }
        String dir = "/sdcard/Android/data/" + SWADAYA_TV + "/files";
        shell("mkdir -p " + dir
                + " && printf '" + sb + "' > " + DOCK_PATH + ".tmp"
                + " && mv " + DOCK_PATH + ".tmp " + DOCK_PATH);
        // If SwadayaTV is currently on screen, nudge MainActivity so it reloads dock.txt live.
        if (SWADAYA_TV.equals(foregroundPackage())) {
            shell("am start -n " + SWADAYA_TV + "/.MainActivity -a com.swadaya.tv.action.GO_HOME >/dev/null 2>&1 || true");
        }
    }

    static List<String> parseDock(String raw) {
        List<String> out = new ArrayList<>();
        if (raw == null) {
            return out;
        }
        for (String line : raw.split("\\r?\\n")) {
            String s = line.trim();
            if (!s.isEmpty() && !s.startsWith("#") && isValidPkg(s) && !out.contains(s) && out.size() < DOCK_MAX) {
                out.add(s);
            }
        }
        return out;
    }

    static List<String> cleanDock(List<String> pkgs) {
        List<String> out = new ArrayList<>();
        if (pkgs == null) {
            return out;
        }
        for (String p : pkgs) {
            if (p == null) continue;
            String s = p.trim();
            if (isValidPkg(s) && !out.contains(s) && out.size() < DOCK_MAX) {
                out.add(s);
            }
        }
        return out;
    }

    static boolean isValidPkg(String pkg) {
        return pkg != null && !pkg.isEmpty() && pkg.matches("[A-Za-z0-9_.]+");
    }

    /** Opens a YouTube search for the phrase on the TV (the TV's YouTube app answers the link). */
    void youtubeSearch(String query) throws IOException {
        String enc = java.net.URLEncoder.encode(query == null ? "" : query, "UTF-8");
        shell("am start -a android.intent.action.VIEW -d 'https://www.youtube.com/results?search_query=" + enc + "'");
    }

    synchronized void close() {
        Dadb d = dadb;
        dadb = null;
        if (d != null) {
            quietClose(d);
        }
    }
}
