package com.swadaya.tv;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteStatement;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.math.BigInteger;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Country-level, offline IP lookup. Queries never leave the device.
 *
 * Preparing the data (first run: downloading the IPv4/IPv6 country lists and building the SQLite
 * index) happens on a background thread, never before the tunnel: forwarding must start first and
 * keep working even if the download stalls or fails. Until the data is ready lookup() answers
 * null ("country unknown"); a failed preparation is retried later instead of stopping the monitor.
 */
final class TrafficGeo implements AutoCloseable {
    private static final String SOURCE = "https://github.com/sapics/ip-location-db/releases/download/latest/";
    private volatile SQLiteDatabase db;
    private volatile Map<String, Countries.Country> countries = new HashMap<>();
    private volatile boolean closed;
    private final Thread preparer;

    TrafficGeo(Context ctx) {
        Context app = ctx.getApplicationContext();
        preparer = new Thread(() -> prepare(app), "traffic-geo");
        preparer.setDaemon(true);
        preparer.start();
    }

    private void prepare(Context ctx) {
        for (int attempt = 0; !closed && attempt < 6; attempt++) {
            SQLiteDatabase opened = null;
            try {
                File dir = new File(ctx.getFilesDir(), "traffic");
                if (!dir.isDirectory() && !dir.mkdirs()) throw new java.io.IOException("gagal menyiapkan folder data lalu lintas");
                File file = new File(dir, "country-v1.db");
                if (!file.isFile()) build(file);
                opened = SQLiteDatabase.openDatabase(file.getPath(), null, SQLiteDatabase.OPEN_READONLY);
                if (!GlobeFeeds.fetchCountries(ctx)) throw new java.io.IOException("peta negara belum tersedia");
                Map<String, Countries.Country> map = new HashMap<>();
                for (Countries.Country c : GlobeFeeds.countries(ctx)) {
                    if (c.code.isEmpty()) continue; // no ISO code (N. Cyprus, Somaliland): never in the IP data
                    // Territories can share their country's code (AU: Australia, Ashmore and Cartier, Indian
                    // Ocean Ter.): the country itself wins, so 1.1.1.1 lands on Australia.
                    Countries.Country had = map.get(c.code.toUpperCase(Locale.ROOT));
                    if (had == null || (!had.sovereign.isEmpty() && c.sovereign.isEmpty())) {
                        map.put(c.code.toUpperCase(Locale.ROOT), c);
                    }
                }
                synchronized (this) {
                    if (closed) { opened.close(); return; }
                    countries = map;
                    db = opened; // publish last: lookup() only runs once everything is ready
                }
                return;
            } catch (Exception e) {
                if (opened != null) opened.close();
                if (closed || Thread.currentThread().isInterrupted()) return;
                // Country names are decoration: forwarding carries on without them, retry later.
                try { Thread.sleep(30_000L * (attempt + 1)); } catch (InterruptedException ie) { return; }
            }
        }
    }

    private static void build(File file) throws Exception {
        File tmp = new File(file.getPath() + ".tmp");
        boolean done = false;
        try {
            // SQLite keeps the index on disk; don't load multi-megabyte IP lists into the Java heap.
            SQLiteDatabase out = SQLiteDatabase.openOrCreateDatabase(tmp, null);
            try {
                out.execSQL("DROP TABLE IF EXISTS ranges");
                out.execSQL("CREATE TABLE ranges(f INTEGER,s TEXT,e TEXT,c TEXT,PRIMARY KEY(f,s)) WITHOUT ROWID");
                out.beginTransaction();
                try (SQLiteStatement insert = out.compileStatement("INSERT OR REPLACE INTO ranges VALUES(?,?,?,?)")) {
                    for (int family : new int[] {4, 6}) {
                        HttpURLConnection c = (HttpURLConnection) new URL(SOURCE + "server-country-ipv" + family + "-num.csv").openConnection();
                        c.setConnectTimeout(8000); c.setReadTimeout(10000);
                        try {
                            if (c.getResponseCode() != 200) throw new java.io.IOException("basis data negara HTTP " + c.getResponseCode());
                            int rows = 0;
                            long size = 0;
                            try (BufferedReader in = new BufferedReader(new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8), 32768)) {
                                for (String line; (line = in.readLine()) != null;) {
                                    if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
                                    size += line.length() + 1;
                                    if (size > 64L * 1024 * 1024 || line.length() > 256) throw new java.io.IOException("basis data negara terlalu besar");
                                    String[] p = line.split(",", -1);
                                    if (p.length != 3 || !p[2].matches("[A-Z]{2}")) continue;
                                    BigInteger start = new BigInteger(p[0]), end = new BigInteger(p[1]);
                                    int bits = family == 4 ? 32 : 128;
                                    if (start.signum() < 0 || end.compareTo(start) < 0 || end.bitLength() > bits) throw new java.io.IOException("rentang alamat IP tidak valid");
                                    insert.bindLong(1, family); insert.bindString(2, hex(start));
                                    insert.bindString(3, hex(end)); insert.bindString(4, p[2]); insert.executeInsert();
                                    rows++;
                                }
                            }
                            if (rows < 1000) throw new java.io.IOException("basis data negara belum lengkap");
                        } finally { c.disconnect(); }
                    }
                    out.setTransactionSuccessful();
                } finally { out.endTransaction(); }
            } finally { out.close(); }
            if (!tmp.renameTo(file)) throw new java.io.IOException("gagal menyimpan basis data negara");
            done = true;
        } finally {
            if (!done) {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
            //noinspection ResultOfMethodCallIgnored
            new File(tmp.getPath() + "-journal").delete(); // SQLite's leftover from building it
        }
    }

    private static String hex(BigInteger value) {
        String h = value.toString(16);
        return "00000000000000000000000000000000".substring(h.length()) + h;
    }

    Countries.Country lookup(String ip) {
        SQLiteDatabase ready = db;
        if (ready == null) return null; // data still downloading/building: country unknown for now
        try {
            InetAddress address = InetAddress.getByName(ip); // numeric strings produced by inet_ntop only
            String key = hex(new BigInteger(1, address.getAddress()));
            int family = address.getAddress().length == 4 ? 4 : 6;
            try (Cursor c = ready.rawQuery("SELECT e,c FROM ranges WHERE f=? AND s<=? ORDER BY s DESC LIMIT 1",
                    new String[] {Integer.toString(family), key})) {
                return c.moveToFirst() && key.compareTo(c.getString(0)) <= 0 ? countries.get(c.getString(1)) : null;
            }
        } catch (Exception ignored) { return null; }
    }

    @Override public void close() {
        synchronized (this) {
            closed = true;
            if (db != null) { db.close(); db = null; }
        }
        preparer.interrupt();
    }
}
