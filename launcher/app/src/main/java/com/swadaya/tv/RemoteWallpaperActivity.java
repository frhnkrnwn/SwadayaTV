package com.swadaya.tv;

import android.app.Activity;
import android.content.Context;
import android.graphics.Typeface;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.SecureRandom;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import fi.iki.elonen.NanoHTTPD;

/**
 * Settings → Home screen → Remote Wallpaper: a QR code and a code on the TV, and a small page for
 * a phone on the same network that takes a photo, checks the code and saves it to the Wallpapers
 * folder and sets it. The code is what stops anyone else on the Wi-Fi (or a camera that read the
 * QR across the room) from changing the wallpaper: five wrong tries put a new code on the TV.
 */
public class RemoteWallpaperActivity extends Activity {
    static final int PORT = 8080;
    private static final long MAX_UPLOAD = 24L * 1024 * 1024;
    private static final SecureRandom RANDOM = new SecureRandom();

    private volatile String code = "";
    private int wrong;
    private WebServer server;
    private TextView codeView;
    private TextView status;

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        applyOverrideConfiguration(UiScale.config(base));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (Aktivasi.cekStatus(this) != Aktivasi.Status.AKTIF) {
            setContentView(proMessage()); // Pro gate: the upload server never starts
            return;
        }
        newCode();
        setContentView(build());
        startServer();
    }

    /** Without a licence: why this screen is closed, and where activation lives. */
    private View proMessage() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setBackgroundColor(0xFF17121F);
        TextView t = label("Foto sendiri sebagai wallpaper adalah fitur Pro.\n"
                + "Aktifkan TV ini di Pengaturan → Tentang → Aktivasi, lalu kembali ke sini.",
                20, 0xFFFFFBF7, 0f, false);
        t.setGravity(Gravity.CENTER);
        root.addView(t);
        return root;
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (server != null) {
            server.stop();
            server = null;
        }
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        // OK on the TV remote: a fresh code, for when the phone's page was left open too long.
        if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER
                || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) {
            newCode();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    // ---------------------------------------------------------------- screen

    private View build() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setGravity(Gravity.CENTER_VERTICAL);
        root.setBackgroundColor(0xFF17121F);
        root.setPadding(dp(56), dp(32), dp(48), dp(32));

        LinearLayout text = new LinearLayout(this);
        text.setOrientation(LinearLayout.VERTICAL);
        root.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        text.addView(label("WALLPAPER · DARI HP KAMU", 12, 0xFFFFD166, 0.14f, true));
        TextView title = label("Pasang foto kamu sendiri sebagai latar beranda", 28, 0xFFFFFBF7, 0f, true);
        title.setPadding(0, dp(10), 0, 0);
        text.addView(title);

        TextView steps = label("Pindai kode QR dengan kamera HP kamu, atau buka alamatnya, "
                + "pada Wi-Fi atau jaringan yang sama dengan TV. Lalu masukkan kode di bawah ini dan pilih gambar.",
                16, 0xC4FFEBD8, 0f, false);
        steps.setLineSpacing(dp(6), 1f);
        steps.setPadding(0, dp(14), 0, dp(4));
        text.addView(steps);

        String ip = RemoteServer.lanIp(this);
        TextView url = label(ip == null ? "Tidak ada alamat jaringan: sambungkan TV ke Wi-Fi atau Ethernet."
                : "http://" + ip + ":" + PORT, 22, 0xFFFF9F1C, 0f, true);
        url.setPadding(0, dp(14), 0, dp(22));
        text.addView(url);

        text.addView(label("KODE DI TV INI", 12, 0xA8FFEAD6, 0.14f, true));
        codeView = label(code, 58, 0xFFFFFBF7, 0.18f, true);
        codeView.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        codeView.setPadding(0, dp(2), 0, dp(10));
        text.addView(codeView);

        TextView hint = label("Tekan OK di remote TV untuk kode baru.", 14, 0xA8FFEAD6, 0f, false);
        text.addView(hint);

        status = label("", 15, 0xFFFFB84D, 0f, false);
        status.setLineSpacing(dp(4), 1f);
        status.setPadding(0, dp(16), 0, 0);
        if (!FileApi.hasAllFilesAccess()) {
            status.setText("Akses semua file nonaktif. Aktifkan di Pengaturan → Tentang → Akses semua file, "
                    + "kalau tidak TV tidak bisa menyimpan gambar ke folder Wallpapers-nya.");
        }
        text.addView(status);

        QrView qr = new QrView(this);
        LinearLayout.LayoutParams qlp = new LinearLayout.LayoutParams(dp(360), dp(360));
        qlp.leftMargin = dp(40);
        root.addView(qr, qlp);
        if (ip == null || !qr.setText("http://" + ip + ":" + PORT)) qr.setVisibility(View.INVISIBLE);
        return root;
    }

    private TextView label(String s, int sp, int color, float letterSpacing, boolean bold) {
        TextView v = new TextView(this);
        v.setText(s);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        v.setTextColor(color);
        v.setLetterSpacing(letterSpacing);
        v.setTypeface(Fonts.outfit(this, bold ? 600 : 400));
        return v;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    // ---------------------------------------------------------------- code

    private void newCode() {
        final String next;
        synchronized (this) {
            next = String.format(Locale.US, "%06d", RANDOM.nextInt(1_000_000));
            code = next;
            wrong = 0;
        }
        if (codeView != null) codeView.setText(next);
    }

    /** 0: right, 1: wrong, 2: five wrong tries (a new code is on the TV now). */
    synchronized int check(String given) {
        if (code != null && given != null && given.trim().equals(code)) {
            wrong = 0;
            return 0;
        }
        if (++wrong >= 5) {
            final String next = String.format(Locale.US, "%06d", RANDOM.nextInt(1_000_000));
            code = next;
            wrong = 0;
            runOnUiThread(() -> {
                if (codeView != null) codeView.setText(next);
            });
            return 2;
        }
        return 1;
    }

    // ---------------------------------------------------------------- server

    private void startServer() {
        try {
            server = new WebServer(this);
            server.start(NanoHTTPD.SOCKET_READ_TIMEOUT, false);
        } catch (IOException e) {
            status.setText("Tidak bisa membuka halaman unggah (port " + PORT + " sedang dipakai). "
                    + "Aplikasi lain di TV memakai port itu; tutup aplikasi itu lalu buka layar ini lagi.");
            server = null;
        }
    }

    static class WebServer extends NanoHTTPD {
        private final RemoteWallpaperActivity owner;
        private final java.util.concurrent.Semaphore uploadGate = new java.util.concurrent.Semaphore(1);

        WebServer(RemoteWallpaperActivity owner) {
            super(PORT);
            this.owner = owner;
        }

        @Override
        public Response serve(IHTTPSession session) {
            // Only a plain IP address in Host: a name that resolves to the TV (DNS rebinding) can't
            // drive this page from a website the user happens to have open on the phone.
            String host = session.getHeaders().get("host");
            if (!isIpHost(host)) {
                return page(Response.Status.FORBIDDEN, form("Buka alamat yang tampil di TV "
                        + "(http://<IP TV>:" + PORT + "), bukan nama."));
            }
            try {
                if (session.getMethod() == Method.GET) return page(Response.Status.OK, form(null));
                if (session.getMethod() != Method.POST) {
                    return page(Response.Status.METHOD_NOT_ALLOWED, form("Pakai formulir di halaman ini."));
                }
                if (!RemoteServer.allowedBrowserRequest(host,
                        session.getHeaders().get("origin"),
                        session.getHeaders().get("sec-fetch-site"))) {
                    return page(Response.Status.FORBIDDEN, form("Permintaan lintas situs tidak diizinkan."));
                }
                return upload(session);
            } catch (Exception e) {
                android.util.Log.w("TvHome", "wallpaper upload failed", e);
                return page(Response.Status.INTERNAL_ERROR,
                        form("TV tidak bisa memproses unggahan itu. Coba lagi."));
            }
        }

        private Response upload(IHTTPSession session) throws IOException, ResponseException {
            long size = -1;
            try {
                size = Long.parseLong(session.getHeaders().get("content-length"));
            } catch (Exception ignored) {
            }
            if (size <= 0) {
                return page(Response.Status.BAD_REQUEST, form("Pilih gambar dulu."));
            }
            if (size > MAX_UPLOAD) {
                return page(Response.Status.BAD_REQUEST,
                        form("Gambar itu terlalu besar. Pakai yang di bawah 24 MB."));
            }
            if (!uploadGate.tryAcquire()) {
                return page(Response.Status.SERVICE_UNAVAILABLE,
                        form("Unggahan lain sedang diproses. Tunggu sebentar lalu coba lagi."));
            }
            try {
                Map<String, String> files = new HashMap<>();
                session.parseBody(files);
                Map<String, String> params = session.getParms();
                int check = owner.check(params.get("code"));
                if (check != 0) {
                    return page(Response.Status.FORBIDDEN, form(check == 2
                            ? "Terlalu banyak kode salah. Kode baru sudah tampil di TV."
                            : "Kode itu tidak cocok dengan yang di TV."));
                }
                String temp = files.get("picture");
                if (temp == null) return page(Response.Status.BAD_REQUEST, form("Pilih gambar dulu."));
                File tmp = new File(temp);
                if (!tmp.isFile() || tmp.length() == 0) {
                    return page(Response.Status.BAD_REQUEST, form("Pilih gambar dulu."));
                }
                if (extOf(tmp) == null) {
                    return page(Response.Status.BAD_REQUEST,
                            form("Itu bukan gambar JPEG, PNG, atau WebP. Coba yang lain."));
                }
                if (!FileApi.hasAllFilesAccess()) {
                    return page(Response.Status.FORBIDDEN, form("TV belum bisa menulis ke folder Wallpapers-nya. "
                            + "Di TV buka Pengaturan → Tentang → Akses semua file, aktifkan, lalu coba lagi."));
                }
                File dir = Wallpapers.folder();
                if (!dir.isDirectory() && !dir.mkdirs()) {
                    return page(Response.Status.INTERNAL_ERROR, form("TV tidak bisa membuka folder Wallpapers-nya."));
                }
                String name = save(tmp, dir, params.get("name"));
                if (name == null) {
                    return page(Response.Status.INTERNAL_ERROR, form("TV tidak bisa menyimpan gambar itu."));
                }
                android.content.Context appCtx = owner.getApplicationContext();
                owner.runOnUiThread(() -> LauncherSettings.setWallpaper(appCtx, Wallpapers.FILE + name));
                return page(Response.Status.OK, done(name));
            } finally {
                uploadGate.release();
            }
        }

        /**
         * Copies the upload into the Wallpapers folder under a safe, unique name ("holiday.jpg",
         * then "holiday-2.jpg", …); null when the copy fails.
         */
        private static String save(File tmp, File dir, String rawName) {
            String ext = extOf(tmp);
            String base = rawName == null ? "" : rawName.trim();
            int slash = Math.max(base.lastIndexOf('/'), base.lastIndexOf('\\'));
            if (slash >= 0) base = base.substring(slash + 1);
            base = base.toLowerCase(Locale.US).replaceAll("\\.[a-z0-9]+$", "")
                    .replaceAll("[^a-z0-9._-]+", "-").replaceAll("^[.-]+|-+$", "");
            if (base.length() > 48) base = base.substring(0, 48);
            if (base.isEmpty()) base = "wallpaper";
            File out = new File(dir, base + ext);
            for (int i = 2; out.exists() && i < 1000; i++) out = new File(dir, base + "-" + i + ext);
            try (InputStream in = new FileInputStream(tmp); OutputStream os = new FileOutputStream(out)) {
                byte[] buf = new byte[64 * 1024];
                for (int n; (n = in.read(buf)) > 0; ) os.write(buf, 0, n);
                return out.getName();
            } catch (IOException e) {
                if (out.isFile()) out.delete();
                return null;
            }
        }

        /** The extension that matches the file's first bytes, or null when it isn't a picture we take. */
        private static String extOf(File f) {
            byte[] b = new byte[12];
            try (InputStream in = new FileInputStream(f)) {
                if (in.read(b) < 12) return null;
            } catch (IOException e) {
                return null;
            }
            if ((b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8) return ".jpg";
            if ((b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') return ".png";
            if (b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F'
                    && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P') return ".webp";
            return null;
        }

        /** True when the Host header is a bare IP address, with or without a valid port ([::1]:8080). */
        static boolean isIpHost(String host) {
            if (host == null) return false;
            String h = host.trim();
            if (h.isEmpty()) return false;
            if (h.startsWith("[")) {
                int close = h.indexOf(']');
                if (close < 0) return false;
                String rest = h.substring(close + 1);
                if (!rest.isEmpty()) {
                    if (!rest.startsWith(":") || !validPort(rest.substring(1))) return false;
                }
                String v6 = h.substring(1, close);
                if (!v6.contains(":")) return false;
                for (int i = 0; i < v6.length(); i++) {
                    char c = v6.charAt(i);
                    if (Character.digit(c, 16) < 0 && c != ':' && c != '.') return false;
                }
                return true;
            }
            int colon = h.indexOf(':');
            if (colon >= 0) {
                if (!validPort(h.substring(colon + 1))) return false;
                h = h.substring(0, colon);
            }
            String[] parts = h.split("\\.", -1);
            if (parts.length != 4) return false;
            for (String p : parts) {
                if (p.isEmpty() || p.length() > 3) return false;
                for (int i = 0; i < p.length(); i++) {
                    if (!Character.isDigit(p.charAt(i))) return false;
                }
                if (Integer.parseInt(p) > 255) return false;
            }
            return true;
        }

        private static boolean validPort(String port) {
            if (port.isEmpty() || port.length() > 5) return false;
            for (int i = 0; i < port.length(); i++) {
                if (!Character.isDigit(port.charAt(i))) return false;
            }
            int p = Integer.parseInt(port);
            return p >= 1 && p <= 65535;
        }

        private Response page(Response.Status status, String html) {
            Response r = newFixedLengthResponse(status, "text/html; charset=utf-8", html);
            r.addHeader("Cache-Control", "no-store");
            r.addHeader("X-Content-Type-Options", "nosniff");
            r.addHeader("Referrer-Policy", "no-referrer");
            r.addHeader("Content-Security-Policy",
                    "default-src 'none'; style-src 'unsafe-inline'; form-action 'self'; frame-ancestors 'none'; base-uri 'none'");
            return r;
        }

        /** The upload page; {@code error} is shown above the form when it isn't null. */
        private String form(String error) {
            boolean canSave = FileApi.hasAllFilesAccess();
            return "<!doctype html><html lang=id><meta name=viewport content=\"width=device-width,initial-scale=1\">"
                    + "<meta name=color-scheme content=dark><title>Wallpaper SwadayaTV</title>"
                    + "<style>"
                    + "body{margin:0;padding:24px;font:16px/1.5 system-ui,sans-serif;background:#0b0f0c;color:#eef2ee}"
                    + "h1{font-size:22px;margin:0 0 6px}p{margin:0 0 16px;color:#b9c4bc}"
                    + "form{display:grid;gap:14px;max-width:480px}"
                    + "label{font-size:13px;letter-spacing:.08em;text-transform:uppercase;color:#8fa096}"
                    + "input{width:100%;box-sizing:border-box;padding:14px;border-radius:12px;border:1px solid #2a3530;"
                    + "background:#131a16;color:#fff;font-size:16px}"
                    + "input[type=file]{padding:10px}"
                    + "button{padding:16px;border:0;border-radius:12px;background:#2f7d5b;color:#fff;font-size:17px;font-weight:600}"
                    + ".err{padding:12px 14px;border-radius:12px;background:#3a2418;color:#ffcf9e;margin-bottom:16px}"
                    + ".ok{color:#9fe3bd}"
                    + "</style><body><h1>Wallpaper dari HP kamu</h1>"
                    + "<p>SwadayaTV · Wi-Fi yang sama dengan TV.</p>"
                    + (error != null ? "<div class=err>" + escape(error) + "</div>" : "")
                    + (canSave ? "" : "<div class=err>Akses semua file di TV nonaktif: aktifkan di Pengaturan TV "
                    + "→ Tentang → Akses semua file sebelum mengunggah.</div>")
                    + "<form method=post enctype=multipart/form-data>"
                    + "<div><label for=code>Kode di TV</label>"
                    + "<input id=code name=code inputmode=numeric pattern=\"[0-9]{6}\" maxlength=6 "
                    + "autocomplete=off required placeholder=\"123456\"></div>"
                    + "<div><label for=picture>Gambar</label>"
                    + "<input id=picture type=file name=picture accept=\"image/jpeg,image/png,image/webp\" required></div>"
                    + "<button>Unggah dan pasang</button></form>"
                    + "<p style=\"margin-top:18px\">JPEG, PNG, atau WebP, sampai 24 MB. Gambar masuk ke folder "
                    + "Wallpapers di TV dan langsung menjadi wallpaper.</p></body></html>";
        }

        private String done(String name) {
            return "<!doctype html><html lang=id><meta name=viewport content=\"width=device-width,initial-scale=1\">"
                    + "<meta name=color-scheme content=dark><title>Wallpaper terkirim</title>"
                    + "<style>body{margin:0;padding:24px;font:16px/1.5 system-ui,sans-serif;background:#0b0f0c;"
                    + "color:#eef2ee}h1{font-size:22px;margin:0 0 8px}p{color:#b9c4bc}"
                    + "a{color:#9fe3bd}</style><body><h1 class=ok>Terunggah</h1>"
                    + "<p><strong>" + escape(name) + "</strong> sekarang menjadi wallpaper TV. "
                    + "Juga muncul di daftar Wallpaper pada Pengaturan TV → Beranda.</p>"
                    + "<p><a href=\"/\">Kirim gambar lain</a></p></body></html>";
        }

        private static String escape(String s) {
            return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
        }
    }
}
