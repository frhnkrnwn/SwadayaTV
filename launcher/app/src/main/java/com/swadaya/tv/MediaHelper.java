package com.swadaya.tv;

import android.annotation.SuppressLint;
import android.graphics.Bitmap;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.IBinder;
import android.os.SystemClock;
import android.util.Base64;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.lang.reflect.Method;
import java.util.List;

/**
 * Runs as the ADB shell user, not inside the app:
 * {@code app_process -cp <launcher apk> /system/bin com.swadaya.tv.MediaHelper}
 * started by NowPlayingPanel over the loopback ADB connection (AdbKeys).
 *
 * This low-RAM TV refuses notification-listener access, so the launcher itself can't read other
 * apps' media sessions. The shell user can (it holds STATUS_BAR_SERVICE), so this prints the
 * current session as one JSON line whenever it changes (checked every two seconds): app, title,
 * artist, state, position, duration, shuffle/repeat modes, and the cover art as a small base64
 * JPEG when it changes. Whichever session is best is the one reported — no per-app handling.
 *
 * Commands arrive on stdin, one per line, and go to that same session's controller (the
 * TransportControls equivalents): {@code play}, {@code pause}, {@code stop}, {@code next},
 * {@code prev}, {@code shuffle:<mode>}, {@code repeat:<mode>}. After any command the current
 * state is printed again even if nothing changed, so the card can drop optimistic UI state
 * when a session ignored the command.
 * Uses hidden APIs through reflection; that's allowed for app_process programs.
 */
@SuppressLint("PrivateApi") // run as the shell user (app_process), where these hidden APIs are open to it
public final class MediaHelper {
    private MediaHelper() {}

    /** The best session's controller, refreshed by the poll loop; commands act on it. */
    private static volatile Object currentController;
    /** Set by the command thread: print the current state on the next poll regardless. */
    private static volatile boolean forcePrint;

    public static void main(String[] args) throws Exception {
        PrintStream out = System.out;
        Thread cmds = new Thread(MediaHelper::readCommands, "media-helper-cmd");
        cmds.setDaemon(true);
        cmds.start();
        Class<?> sm = Class.forName("android.os.ServiceManager");
        IBinder binder = (IBinder) sm.getMethod("getService", String.class).invoke(null, "media_session");
        Object manager = Class.forName("android.media.session.ISessionManager$Stub")
                .getMethod("asInterface", IBinder.class).invoke(null, binder);
        Method getSessions = null;
        for (Method m : manager.getClass().getMethods()) {
            if (m.getName().equals("getSessions") && m.getParameterTypes().length == 2) getSessions = m;
        }
        if (getSessions == null) throw new IllegalStateException("no getSessions");
        Class<?> controllerStub = Class.forName("android.media.session.ISessionController$Stub");

        String last = null;
        int lastArt = 0;
        long lastPos = 0, lastUpdated = 0;
        float lastSpeed = 0;
        while (true) {
            JSONObject o = new JSONObject();
            try {
                List<?> sessions = (List<?>) getSessions.invoke(manager, null, 0);
                Object best = null;
                int bestRank = 0;
                PlaybackState bestState = null;
                MediaMetadata bestMeta = null;
                String bestPkg = null;
                for (Object s : sessions) {
                    // Android 10 returns Tokens whose getBinder() is the ISessionController; older ones IBinders.
                    Object c = s instanceof MediaSession.Token
                            ? MediaSession.Token.class.getMethod("getBinder").invoke(s)
                            : controllerStub.getMethod("asInterface", IBinder.class).invoke(null, s);
                    if (c == null) continue;
                    PlaybackState st = (PlaybackState) c.getClass().getMethod("getPlaybackState").invoke(c);
                    int state = st == null ? PlaybackState.STATE_NONE : st.getState();
                    int rank = state == PlaybackState.STATE_PLAYING ? 3
                            : state == PlaybackState.STATE_BUFFERING || state == PlaybackState.STATE_CONNECTING ? 2
                            : state == PlaybackState.STATE_PAUSED ? 1 : 0;
                    if (rank > bestRank) {
                        // Metadata can contain large bitmaps: don't fetch it for inactive/lower
                        // priority sessions on every poll.
                        MediaMetadata meta = (MediaMetadata) c.getClass().getMethod("getMetadata").invoke(c);
                        if (meta == null) continue;
                        best = c;
                        bestRank = rank;
                        bestState = st;
                        bestMeta = meta;
                        bestPkg = (String) c.getClass().getMethod("getPackageName").invoke(c);
                    }
                }
                currentController = best;
                if (best != null) {
                    o.put("pkg", bestPkg);
                    o.put("title", text(bestMeta, MediaMetadata.METADATA_KEY_DISPLAY_TITLE, MediaMetadata.METADATA_KEY_TITLE));
                    o.put("artist", text(bestMeta, MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE,
                            MediaMetadata.METADATA_KEY_ARTIST, MediaMetadata.METADATA_KEY_ALBUM_ARTIST,
                            MediaMetadata.METADATA_KEY_ALBUM));
                    o.put("duration", bestMeta.getLong(MediaMetadata.METADATA_KEY_DURATION));
                    o.put("state", bestState.getState());
                    o.put("pos", bestState.getPosition());
                    o.put("updated", bestState.getLastPositionUpdateTime());
                    o.put("speed", (double) bestState.getPlaybackSpeed());
                    o.put("actions", bestState.getActions());
                    // Only when the controller exposes the mode at all; a session that never
                    // opted into shuffle/repeat reports INVALID (-1) and the card hides them.
                    Integer shuffle = mode(best, "getShuffleMode"), repeat = mode(best, "getRepeatMode");
                    if (shuffle != null) o.put("shuffle", shuffle.intValue());
                    if (repeat != null) o.put("repeat", repeat.intValue());
                    Bitmap art = null;
                    for (String k : new String[] {MediaMetadata.METADATA_KEY_ART, MediaMetadata.METADATA_KEY_ALBUM_ART,
                            MediaMetadata.METADATA_KEY_DISPLAY_ICON}) {
                        art = bestMeta.getBitmap(k);
                        if (art != null) break;
                    }
                    String artUri = text(bestMeta, MediaMetadata.METADATA_KEY_ART_URI,
                            MediaMetadata.METADATA_KEY_ALBUM_ART_URI, MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI);
                    if (artUri != null) o.put("artUri", artUri);
                    int artId = 0;
                    String encodedArt = null;
                    if (art != null && art.getWidth() > 0 && art.getHeight() > 0) {
                        Bitmap sw = null;
                        try {
                            Bitmap readable = art;
                            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O
                                    && art.getConfig() == Bitmap.Config.HARDWARE) {
                                sw = art.copy(Bitmap.Config.ARGB_8888, false);
                                readable = sw;
                            }
                            if (readable != null && readable.getWidth() > 0 && readable.getHeight() > 0) {
                                artId = readable.getWidth() * 31 + readable.getHeight() * 17
                                        + readable.getPixel(readable.getWidth() / 2, readable.getHeight() / 2);
                                if (artId != lastArt) encodedArt = encode(readable);
                            }
                        } catch (Throwable ignored) {
                            artId = 0;
                            encodedArt = null;
                        } finally {
                            if (sw != null && sw != art) sw.recycle();
                        }
                    }
                    o.put("artId", artId);
                    // Position moves every second: only report it again when it jumps (seek, new track).
                    JSONObject k = new JSONObject(o.toString());
                    k.remove("pos");
                    k.remove("updated");
                    long expect = lastPos + (long) ((bestState.getLastPositionUpdateTime() - lastUpdated) * lastSpeed);
                    if (Math.abs(bestState.getPosition() - expect) > 3000) k.put("jump", bestState.getPosition());
                    String key = k.toString();
                    if (encodedArt != null) o.put("art", encodedArt);
                    if (!key.equals(last) || forcePrint) {
                        out.println(o.toString());
                        out.flush();
                        lastArt = artId;
                        forcePrint = false;
                    }
                    k.remove("jump");
                    last = k.toString();
                    lastPos = bestState.getPosition();
                    lastUpdated = bestState.getLastPositionUpdateTime();
                    lastSpeed = bestState.getPlaybackSpeed();
                } else if (!"{}".equals(last)) {
                    out.println("{}");
                    out.flush();
                    last = "{}";
                    lastArt = 0;
                }
            } catch (Throwable e) {
                out.println("{\"error\":" + JSONObject.quote(String.valueOf(e)) + "}");
                out.flush();
            }
            if (out.checkError()) break;
            SystemClock.sleep(2000);
        }
    }

    /** Command lines from the card, applied to the current session's controller at once. */
    private static void readCommands() {
        try {
            BufferedReader in = new BufferedReader(new InputStreamReader(System.in));
            for (String line; (line = in.readLine()) != null; ) {
                String cmd = line.trim();
                Object c = currentController;
                if (c == null || cmd.isEmpty()) continue;
                forcePrint = true; // report the true state next poll, even if this is ignored
                try {
                    if (cmd.startsWith("shuffle:")) {
                        invoke(c, "setShuffleMode", Integer.parseInt(cmd.substring(8)));
                    } else if (cmd.startsWith("repeat:")) {
                        invoke(c, "setRepeatMode", Integer.parseInt(cmd.substring(7)));
                    } else if (cmd.equals("prev")) {
                        invoke(c, "previous");
                    } else if (cmd.equals("play") || cmd.equals("pause") || cmd.equals("stop")
                            || cmd.equals("next")) {
                        invoke(c, cmd);
                    }
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        } finally {
            System.exit(0);
        }
    }

    /** A controller's int getter (getShuffleMode/getRepeatMode), across Android 8–16 signatures. */
    private static Integer mode(Object controller, String getter) {
        try {
            Object v = callController(controller, getter, null);
            return v instanceof Integer ? (Integer) v : null;
        } catch (Throwable e) {
            return null;
        }
    }

    private static void invoke(Object controller, String method) {
        try {
            callController(controller, method, null);
        } catch (Throwable ignored) {
        }
    }

    private static void invoke(Object controller, String method, int arg) {
        try {
            callController(controller, method, arg);
        } catch (Throwable ignored) {
        }
    }

    /**
     * Invokes an ISessionController method across Android versions: Android 8–10 takes () or (int),
     * while Android 11+ prepends caller package attribution (String) or callback parameters.
     */
    private static Object callController(Object controller, String method, Integer intArg) throws Exception {
        try {
            if (intArg == null) {
                return controller.getClass().getMethod(method).invoke(controller);
            }
            return controller.getClass().getMethod(method, int.class).invoke(controller, intArg.intValue());
        } catch (NoSuchMethodException ignored) {
        }
        for (Method m : controller.getClass().getMethods()) {
            if (!m.getName().equals(method)) continue;
            Class<?>[] pts = m.getParameterTypes();
            Object[] args = new Object[pts.length];
            boolean intUsed = intArg == null;
            boolean ok = true;
            for (int i = 0; i < pts.length; i++) {
                Class<?> p = pts[i];
                if (p == String.class) {
                    args[i] = "com.android.shell";
                } else if (p == int.class || p == Integer.class) {
                    args[i] = intArg != null ? intArg : 0;
                    intUsed = true;
                } else if (p == boolean.class || p == Boolean.class) {
                    args[i] = Boolean.FALSE;
                } else if (!p.isPrimitive()) {
                    args[i] = null;
                } else {
                    ok = false;
                    break;
                }
            }
            if (ok && intUsed) return m.invoke(controller, args);
        }
        return null;
    }

    private static String text(MediaMetadata m, String... keys) {
        for (String k : keys) {
            CharSequence v = m.getText(k);
            if (v != null && v.length() > 0) return v.toString();
        }
        return null;
    }

    private static String encode(Bitmap art) {
        int max = 160;
        float scale = Math.min(1f, max / (float) Math.max(art.getWidth(), art.getHeight()));
        Bitmap small = scale < 1f ? Bitmap.createScaledBitmap(art, Math.round(art.getWidth() * scale),
                Math.round(art.getHeight() * scale), true) : art;
        ByteArrayOutputStream jpg = new ByteArrayOutputStream();
        try {
            small.compress(Bitmap.CompressFormat.JPEG, 85, jpg);
        } finally {
            if (small != art) small.recycle();
        }
        return Base64.encodeToString(jpg.toByteArray(), Base64.NO_WRAP);
    }
}
