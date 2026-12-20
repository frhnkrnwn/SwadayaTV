package com.swadaya.app;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** What this app disabled, kept on the phone so every change can be undone. */
final class RestoreStore {

    private static final Object LOCK = new Object();

    static final class Entry {
        final String pkg;
        final String name;
        final String tv;
        final long at;

        Entry(String pkg, String name, String tv, long at) {
            this.pkg = pkg;
            this.name = name;
            this.tv = tv;
            this.at = at;
        }
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences("restore", Context.MODE_PRIVATE);
    }

    static void add(Context ctx, String pkg, String name, String tv) {
        if (!Tv.isValidPkg(pkg)) {
            return;
        }
        String tvKey = tv == null ? "" : tv;
        synchronized (LOCK) {
            List<Entry> all = allLocked(ctx);
            for (Entry e : all) {
                if (e.pkg.equals(pkg) && e.tv.equals(tvKey)) {
                    return;
                }
            }
            all.add(new Entry(pkg, name == null ? pkg : name, tvKey, System.currentTimeMillis()));
            saveLocked(ctx, all);
        }
    }

    static void remove(Context ctx, String pkg, String tv) {
        remove(ctx, pkg, tv, null);
    }

    static void remove(Context ctx, String pkg, String tv, String altTv) {
        synchronized (LOCK) {
            List<Entry> all = allLocked(ctx);
            List<Entry> keep = new ArrayList<>();
            for (Entry e : all) {
                boolean sameTv = matchesTv(e.tv, tv, altTv);
                if (!(e.pkg.equals(pkg) && sameTv)) {
                    keep.add(e);
                }
            }
            saveLocked(ctx, keep);
        }
    }

    static List<Entry> forTv(Context ctx, String tv) {
        return forTv(ctx, tv, null);
    }

    static List<Entry> forTv(Context ctx, String tv, String altTv) {
        synchronized (LOCK) {
            List<Entry> out = new ArrayList<>();
            boolean any = (tv == null || tv.isEmpty()) && (altTv == null || altTv.isEmpty());
            for (Entry e : allLocked(ctx)) {
                if (any || matchesTv(e.tv, tv, altTv)) {
                    out.add(e);
                }
            }
            return out;
        }
    }

    private static boolean matchesTv(String entryTv, String tv, String altTv) {
        if (entryTv == null) {
            return false;
        }
        if (tv != null && !tv.isEmpty() && entryTv.equals(tv)) {
            return true;
        }
        return altTv != null && !altTv.isEmpty() && entryTv.equals(altTv);
    }

    static List<Entry> all(Context ctx) {
        synchronized (LOCK) {
            return allLocked(ctx);
        }
    }

    private static List<Entry> allLocked(Context ctx) {
        List<Entry> list = new ArrayList<>();
        String raw = prefs(ctx).getString("entries", "[]");
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                String pkg = o.getString("pkg");
                if (!Tv.isValidPkg(pkg)) {
                    continue;
                }
                list.add(new Entry(pkg, o.optString("name", ""),
                        o.optString("tv", ""), o.optLong("at", 0)));
            }
        } catch (Exception ignored) {
        }
        return list;
    }

    private static void saveLocked(Context ctx, List<Entry> entries) {
        JSONArray arr = new JSONArray();
        try {
            for (Entry e : entries) {
                JSONObject o = new JSONObject();
                o.put("pkg", e.pkg);
                o.put("name", e.name);
                o.put("tv", e.tv);
                o.put("at", e.at);
                arr.put(o);
            }
        } catch (Exception ignored) {
        }
        prefs(ctx).edit().putString("entries", arr.toString()).apply();
    }

    /** A plain script that restores everything without this app, only needing adb somewhere. */
    static String script(Context ctx, String tvHost, String tvModel) {
        return script(ctx, tvHost, 5555, tvModel, null);
    }

    static String script(Context ctx, String tvHost, int tvPort, String tvModel) {
        return script(ctx, tvHost, tvPort, tvModel, null);
    }

    static String script(Context ctx, String tvHost, int tvPort, String tvModel, String tvRawModel) {
        return buildScript(forTv(ctx, tvModel, tvRawModel), tvHost, tvPort, tvModel);
    }

    /** Pure script builder (unit-tested directly for shell-injection safety). */
    static String buildScript(List<Entry> entries, String tvHost, int tvPort, String tvModel) {
        StringBuilder sb = new StringBuilder();
        sb.append("#!/usr/bin/env sh\n");
        sb.append("# Pemulihan Swadaya App");
        if (tvModel != null) {
            String safeComment = tvModel.replaceAll("[\\r\\n\\p{Cntrl}]", " ").trim();
            if (!safeComment.isEmpty()) {
                sb.append(" — ").append(safeComment);
            }
        }
        sb.append("\n");
        if (tvHost != null) {
            String cleanHost = tvHost.trim();
            if (!cleanHost.isEmpty() && cleanHost.matches("[A-Za-z0-9._:\\[\\]-]+")) {
                int p = (tvPort >= 1 && tvPort <= 65535) ? tvPort : 5555;
                sb.append("adb connect ").append(cleanHost).append(":").append(p).append("\n");
            }
        }
        if (entries != null) {
            for (Entry e : entries) {
                if (e != null && Tv.isValidPkg(e.pkg)) {
                    sb.append("adb shell pm enable --user 0 ").append(e.pkg).append("\n");
                }
            }
        }
        return sb.toString();
    }
}
