package com.swadaya.app;

import android.content.Context;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import dadb.AdbKeyPair;
import dadb.AdbShellResponse;
import dadb.Dadb;

/**
 * One ADB connection to the TV. All methods block, so callers run them on a background thread.
 *
 * The phone is the ADB host: it speaks the adb protocol to the TV's adbd itself, with no computer
 * and no adb binary in between. The key pair lives in the app's private storage; the TV asks once
 * whether to trust it ("Allow USB debugging?").
 */
final class Tv {

    /** The launcher this app installs and makes Home. */
    static final String SWADAYA_TV = "com.swadaya.tv";
    /** Maximum apps stored in SwadayaTV's dock.txt (matches DockConfig.MAX). */
    static final int DOCK_MAX = 7;
    private static final String DOCK_PATH = "/sdcard/Android/data/" + SWADAYA_TV + "/files/dock.txt";

    private final Context ctx;
    private volatile Dadb dadb;
    private final Map<String, String> resolvedComponents = Collections.synchronizedMap(new LinkedHashMap<>());

    volatile String host = "";
    volatile int port = 5555;
    volatile String model = "";
    volatile String brand = "";
    volatile String brandDisplay = "";
    volatile String androidVersion = "";

    Tv(Context ctx) {
        this.ctx = ctx.getApplicationContext();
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

    synchronized void connect(String host, int port) throws Exception {
        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException("Port ADB harus di antara 1 dan 65535.");
        }
        close();
        File priv = new File(ctx.getFilesDir(), "adbkey");
        File pub = new File(ctx.getFilesDir(), "adbkey.pub");
        if (!priv.isFile() || !pub.isFile()) {
            AdbKeyPair.Companion.generate(priv, pub);
        }
        AdbKeyPair keys = AdbKeyPair.Companion.read(priv, pub);
        Dadb d = Dadb.Companion.create(host, port, keys, 8000, 0, false);

        // Read the TV's identity on the new connection before making it "the" connection: a TV
        // that accepts the socket but never answers must not leave a half-open session behind.
        String newModel;
        String newBrand;
        String newBrandDisplay;
        String newVersion;
        try {
            newModel = shell("getprop ro.product.model", d).trim();
            String b = shell("getprop ro.product.brand", d).trim();
            String manufacturer = shell("getprop ro.product.manufacturer", d).trim();
            if (b.isEmpty()) {
                b = manufacturer;
            }
            newBrand = (b + " " + manufacturer).toLowerCase(Locale.ROOT).trim();
            newBrandDisplay = formatBrandDisplay(b, manufacturer);
            newVersion = shell("getprop ro.build.version.release", d).trim();
        } catch (Throwable e) {
            quietClose(d);
            throw e;
        }
        if (newModel.isEmpty() && newVersion.isEmpty()) {
            quietClose(d);
            throw new IOException("TV tersambung tetapi tidak menjawab perintah ADB.");
        }

        this.dadb = d;
        this.host = host;
        this.port = port;
        this.model = newModel.isEmpty() ? "Android TV" : newModel;
        this.brand = newBrand;
        this.brandDisplay = newBrandDisplay;
        this.androidVersion = newVersion;
        this.resolvedComponents.clear();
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

    /** Every package that can answer Home on this TV. */
    List<String> homeClaims() throws IOException {
        return new ArrayList<>(parseComponents(shell(
                "cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.HOME")).keySet());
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
                String pkg = last.substring(0, slash);
                if (isValidPkg(pkg)) {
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

    /** {current, max} for the music stream, or null when the TV does not answer. */
    int[] volume() throws IOException {
        String out = shell("media volume --stream 3 --get");
        if (out == null) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(\\d+)\\D+\\[(\\d+)\\.\\.(\\d+)\\]").matcher(out);
        if (m.find()) {
            return new int[]{Integer.parseInt(m.group(1)), Integer.parseInt(m.group(3))};
        }
        return null;
    }

    void volumeSet(int v) throws IOException {
        shell("media volume --stream 3 --set " + Math.max(0, v));
    }

    /** Package of the app currently in front on the TV, or "" when unknown. */
    String foregroundPackage() throws IOException {
        String out = shell("dumpsys activity activities | grep -m1 -E 'topResumedActivity|mResumedActivity'");
        if (out == null) return "";
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile(" ([a-zA-Z][a-zA-Z0-9_.]*)/").matcher(out);
        return m.find() ? m.group(1) : "";
    }

    void inputText(String s) throws IOException {
        StringBuilder b = new StringBuilder();
        for (char c : s.toCharArray()) {
            if (c == ' ') {
                b.append("%s");
            } else if (Character.isLetterOrDigit(c) || ".,!?@#%&*+-/=:;()".indexOf(c) >= 0) {
                b.append(c);
            }
        }
        if (b.length() > 0) {
            shell("input text " + b);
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
        String comp = resolvedComponents.get(pkg);
        if (comp == null) {
            launcherPackages();
            comp = resolvedComponents.get(pkg);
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
        String enc = java.net.URLEncoder.encode(query, "UTF-8");
        shell("am start -a android.intent.action.VIEW -d \"https://www.youtube.com/results?search_query=" + enc + "\"");
    }

    synchronized void close() {
        Dadb d = dadb;
        dadb = null;
        if (d != null) {
            quietClose(d);
        }
    }
}
