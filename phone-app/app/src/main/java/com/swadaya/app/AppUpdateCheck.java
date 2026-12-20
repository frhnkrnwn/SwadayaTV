package com.swadaya.app;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * Checks whether a newer release of Swadaya App itself is published on the official site
 * ({@code release/app.json}, written by {@code .github/workflows/release-app.yml}).
 *
 * Read-only and non-intrusive: opens the official HTTPS APK link in the user's browser only
 * when tapped, requiring no extra install permissions.
 */
final class AppUpdateCheck {

    static final String APP_JSON_URL = "https://frhnkrnwn.github.io/SwadayaTV/release/app.json";

    static final class Update {
        final String versionName;
        final long versionCode;
        final String apkUrl;
        final long apkSize;

        Update(String versionName, long versionCode, String apkUrl, long apkSize) {
            this.versionName = versionName;
            this.versionCode = versionCode;
            this.apkUrl = apkUrl;
            this.apkSize = apkSize;
        }
    }

    private AppUpdateCheck() {
    }

    /** Blocking network check; returns non-null only when a strictly newer version is available. */
    static Update check(long currentCode, String currentName) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(APP_JSON_URL).openConnection();
        c.setConnectTimeout(12_000);
        c.setReadTimeout(12_000);
        c.setUseCaches(false);
        c.setRequestProperty("User-Agent", "swadaya-app");
        String body;
        try {
            int code = c.getResponseCode();
            if (code != 200) {
                throw new IllegalStateException("HTTP " + code);
            }
            try (InputStream in = c.getInputStream();
                 ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    if (out.size() > 256_000) {
                        throw new IllegalStateException("respons terlalu besar");
                    }
                }
                body = out.toString(StandardCharsets.UTF_8.name());
            }
        } finally {
            c.disconnect();
        }
        return parseAndCheck(body, currentCode, currentName);
    }

    /** Pure JSON parser & version comparator (unit-tested without network). */
    static Update parseAndCheck(String json, long currentCode, String currentName) throws Exception {
        JSONObject o = new JSONObject(json);
        String name = o.optString("versionName", "").trim();
        long code = o.optLong("versionCode", 0);
        String url = o.optString("apkUrl", "").trim();
        long size = o.optLong("apkSize", 0);
        if (name.isEmpty() || !url.startsWith("https://") || !url.endsWith(".apk")) {
            throw new IllegalArgumentException("app.json tidak valid");
        }
        boolean newer = code > 0 && currentCode > 0
                ? code > currentCode
                : compareVersionNames(name, currentName == null ? "" : currentName) > 0;
        return newer ? new Update(name, code, url, size) : null;
    }

    static int compareVersionNames(String a, String b) {
        String[] pa = a.replaceFirst("^[vV]", "").split("[^0-9]+");
        String[] pb = b.replaceFirst("^[vV]", "").split("[^0-9]+");
        int len = Math.max(pa.length, pb.length);
        for (int i = 0; i < len; i++) {
            int va = i < pa.length && !pa[i].isEmpty() ? Integer.parseInt(pa[i]) : 0;
            int vb = i < pb.length && !pb[i].isEmpty() ? Integer.parseInt(pb[i]) : 0;
            if (va != vb) {
                return Integer.compare(va, vb);
            }
        }
        return 0;
    }
}
