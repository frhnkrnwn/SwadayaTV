package com.swadaya.tv;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.media.AudioManager;
import android.media.audiofx.Visualizer;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.Base64;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;
import java.util.concurrent.Executor;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * "Now Playing" card: what is playing (cover, title, artist, app, progress, an equalizer strip
 * over the cover) with a transport row — shuffle, previous, play/pause, next, repeat, open app —
 * that MainActivity's remote focus can reach. Everything is read from, and sent to, whichever
 * media session is active; no app gets its own handling.
 *
 * This low-RAM TV won't let apps read other apps' media sessions (notification-listener access
 * is refused), so the data comes from outside the app:
 *  - USB debugging on: {@link MediaHelper} runs as the shell user over the loopback ADB
 *    connection ({@link AdbKeys}) and reports the session as JSON lines, cover art included.
 *    Buttons write command lines back to it, and it calls the session controller's transport
 *    methods (the TransportControls equivalents), which is also the only path that can read
 *    and set shuffle/repeat modes — {@link NowPlayingControls} decides what shows;
 *  - otherwise: `dumpsys media_session` (DUMP is granted by build-and-install.sh), every few
 *    seconds while the home screen shows: app, title, artist, state, position; no cover/length,
 *    and the buttons fall back to plain media keys (no shuffle/repeat without the helper).
 * Only while home is on screen (and not under the screensaver): `dumpsys` is skipped while no
 * audio plays, and the helper (~23 MB) runs only while a media session exists.
 *
 * The equalizer bars dance while the session plays: real FFT levels from the audiofx Visualizer
 * on the output mix when RECORD_AUDIO has been granted, a procedural pattern otherwise
 * ({@link EqModel}); paused, they settle flat.
 */
final class NowPlayingPanel {
    static final int SHUFFLE = 0, PREV = 1, PLAY_PAUSE = 2, NEXT = 3, REPEAT = 4, OPEN = 5,
            BUTTONS = 6;
    private static final int TEXT = 0xFFFFFBF7, DIM = 0xA8FFEAD6, LIVE = 0xFFFF5A52,
            ACCENT = 0xFFFF9F1C;
    /** Cover is a square this size, and sets the card's height. */
    private static final int COVER = 88;
    private static final long DUMPSYS_EVERY_MS = 4000;

    interface Listener {
        /** The card appeared or disappeared. */
        void onShownChanged(boolean shown);
    }

    /** One snapshot of the session being shown (also read by the phone remote's dashboard). */
    static final class Info {
        String pkg, title, artist, artUri;
        int state, artId;
        long pos, updated, duration, actions;
        float speed = 1f;
        /** Shuffle/repeat modes as reported by the helper; NOT_REPORTED on the dumpsys path. */
        int shuffle = NowPlayingControls.NOT_REPORTED, repeat = NowPlayingControls.NOT_REPORTED;
    }

    private final Context ctx;
    private final LinearLayout card;
    private final Executor worker;
    private final Listener listener;
    private final float dp;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final AdbKeys adb;
    private final AudioManager audio;

    private final ArtCoverView cover;
    private final EqView eqView;
    private final TextView source, title, artist, time;
    private final Bar bar;
    private final ImageView[] buttons = new ImageView[BUTTONS];

    private Info info;
    private NowPlayingControls.State controls;
    private boolean started, shown, visibleOnScreen = true;
    private volatile AdbKeys.Hid helper;
    private int generation; // bumps on every start/stop, so stale threads don't touch the card
    private String coverKey;
    private Bitmap helperArt;
    private int helperArtId;

    private final EqModel eq = new EqModel();
    private Visualizer visualizer;
    private boolean visualizerDenied; // creation failed once (firmware/permission): don't retry

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            updateProgress();
            if (needsTick()) main.postDelayed(this, 1000);
        }
    };

    /** Equalizer frames at 20 fps while the card is up; stops once paused bars have settled. */
    private final Runnable eqTick = new Runnable() {
        @Override
        public void run() {
            stepEq();
            Info i = info;
            boolean playing = i != null && i.state == PlaybackState.STATE_PLAYING;
            if (eqActive() && (playing || !eq.settled())) main.postDelayed(this, 50);
        }
    };

    /**
     * The cheap check: nothing to read while no audio plays and no card is up. Otherwise
     * `dumpsys media_session`, and when it finds a session (and ADB is up) the helper takes over
     * for cover art and progress.
     */
    private final Runnable dumpsysPoll = new Runnable() {
        @Override
        public void run() {
            if (!started || helper != null) return;
            if (visibleOnScreen) main.postDelayed(this, DUMPSYS_EVERY_MS);
            if (info == null && (audio == null || !audio.isMusicActive())) return;
            int gen = generation;
            worker.execute(() -> {
                Info i = readSession(ctx);
                main.post(() -> {
                    if (gen != generation || helper != null) return;
                    show(i);
                    if (i != null) startHelper();
                });
            });
        }
    };

    NowPlayingPanel(Context ctx, LinearLayout card, Executor worker, Listener listener) {
        this.ctx = ctx;
        this.card = card;
        this.worker = worker;
        this.listener = listener;
        dp = ctx.getResources().getDisplayMetrics().density;
        adb = AdbKeys.get(ctx);
        audio = ctx.getSystemService(AudioManager.class);

        // Two rows: cover + track info, then the transport row under them. The card is only
        // 410dp wide, so six buttons beside the cover would crush the title to nothing.
        card.setOrientation(LinearLayout.VERTICAL);
        card.setVisibility(View.GONE);
        // The cover fills the top row's left side edge to edge; the card's rounded outline clips it.
        card.setPadding(0, 0, 0, 0);
        card.setClipToOutline(true);
        // Use the same neutral glass base as the other cards, without an artwork color wash.
        card.setBackgroundResource(R.drawable.sys_bg);
        // Carry the shared card border across the edge-to-edge artwork as well.
        card.setForeground(ctx.getDrawable(R.drawable.np_gloss));

        LinearLayout topRow = new LinearLayout(ctx);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(topRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        FrameLayout coverBox = new FrameLayout(ctx);
        cover = new ArtCoverView(ctx);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        coverBox.addView(cover, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        eqView = new EqView(ctx);
        coverBox.addView(eqView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, px(20), Gravity.BOTTOM));
        topRow.addView(coverBox, new LinearLayout.LayoutParams(px(COVER), px(COVER)));

        LinearLayout col = new LinearLayout(ctx);
        col.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        clp.setMarginStart(px(14));
        clp.setMarginEnd(px(12));
        topRow.addView(col, clp);

        source = text(9.5f, 600, ACCENT);
        source.setLetterSpacing(0.08f);
        col.addView(source);
        title = text(15f, 600, TEXT);
        col.addView(title, top(3));
        artist = text(12f, 400, 0xC4FFEBD8);
        col.addView(artist, top(2));

        LinearLayout progress = new LinearLayout(ctx);
        progress.setGravity(Gravity.CENTER_VERTICAL);
        bar = new Bar(ctx);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, px(4), 1f);
        blp.setMarginEnd(px(8));
        progress.addView(bar, blp);
        time = text(9.5f, 500, DIM);
        time.setFontFeatureSettings("tnum");
        progress.addView(time);
        col.addView(progress, top(6));

        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_HORIZONTAL);
        row.setPadding(px(12), 0, px(12), px(10));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = px(8);
        card.addView(row, rlp);

        int[] icons = {R.drawable.ic_shuffle, R.drawable.ic_prev, R.drawable.ic_pause,
                R.drawable.ic_next, R.drawable.ic_repeat, R.drawable.ic_open};
        for (int i = 0; i < BUTTONS; i++) {
            ImageView b = new ImageView(ctx);
            b.setImageResource(icons[i]);
            b.setBackgroundResource(R.drawable.np_button);
            b.setScaleType(ImageView.ScaleType.CENTER);
            b.setImageTintList(ColorStateList.valueOf(TEXT));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(px(34), px(34));
            if (i > 0) lp.setMarginStart(px(8));
            row.addView(b, lp);
            buttons[i] = b;
        }
    }

    // ---------------------------------------------------------------- lifecycle

    void start() {
        if (started) return;
        started = true;
        generation++;
        adb.ensure();
        main.post(dumpsysPoll); // the helper is only started once something is playing
    }

    void stop() {
        if (!started) return;
        started = false;
        generation++;
        main.removeCallbacks(tick);
        main.removeCallbacks(eqTick);
        main.removeCallbacks(dumpsysPoll);
        releaseVisualizer();
        AdbKeys.Hid h = helper;
        helper = null;
        if (h != null) new Thread(() -> adb.stop(h), "media-helper-stop").start();
    }

    /** Settings → Now Playing card off: stop watching and take the card down. */
    void disable() {
        stop();
        clearCover();
        if (shown) {
            shown = false;
            card.setVisibility(View.GONE);
            listener.onShownChanged(false);
        }
    }

    /** Hidden while the app grid has the screen: pause the tick and dumpsys polling then. */
    void setVisible(boolean v) {
        if (visibleOnScreen == v) return;
        visibleOnScreen = v;
        main.removeCallbacks(tick);
        main.removeCallbacks(eqTick);
        main.removeCallbacks(dumpsysPoll);
        if (needsTick()) main.post(tick);
        if (eqActive()) main.post(eqTick);
        if (v && started && helper == null) main.post(dumpsysPoll);
        Info i = info;
        if (i != null) syncVisualizer(v && i.state == PlaybackState.STATE_PLAYING);
    }

    boolean isShown() {
        return shown;
    }

    View button(int i) {
        return buttons[i];
    }

    /** Whether MainActivity's remote focus may land on (and press) this button right now. */
    boolean focusable(int i) {
        if (!shown || info == null) return i == PLAY_PAUSE;
        if (controls == null) return i == PLAY_PAUSE || i == OPEN;
        switch (i) {
            case SHUFFLE:
                return controls.shuffle.visible && controls.shuffle.enabled;
            case PREV:
                return controls.prev.enabled;
            case PLAY_PAUSE:
                return controls.playPause.enabled;
            case NEXT:
                return controls.next.enabled;
            case REPEAT:
                return controls.repeat.visible && controls.repeat.enabled;
            case OPEN:
                return true;
            default:
                return false;
        }
    }

    /** Where focus should enter the row: play/pause when usable, else the first usable button. */
    int focusTarget() {
        int[] pref = {PLAY_PAUSE, NEXT, PREV, REPEAT, SHUFFLE, OPEN};
        for (int i : pref) if (focusable(i)) return i;
        return PLAY_PAUSE;
    }

    // ---------------------------------------------------------------- actions

    void press(int i) {
        Info in = info;
        if (in == null || !focusable(i)) return;
        switch (i) {
            case PLAY_PAUSE: {
                boolean playing = in.state == PlaybackState.STATE_PLAYING;
                if (!helperCommand(playing ? "pause" : "play")) {
                    media(audio, playing ? KeyEvent.KEYCODE_MEDIA_PAUSE : KeyEvent.KEYCODE_MEDIA_PLAY);
                    pokeDumpsys();
                }
                return;
            }
            case PREV:
                if (!helperCommand("prev")) {
                    media(audio, KeyEvent.KEYCODE_MEDIA_PREVIOUS);
                    pokeDumpsys();
                }
                return;
            case NEXT:
                if (!helperCommand("next")) {
                    media(audio, KeyEvent.KEYCODE_MEDIA_NEXT);
                    pokeDumpsys();
                }
                return;
            case SHUFFLE: {
                // Optimistic: the helper reprints the true mode within a poll (it force-prints
                // after any command), so a session that ignores this corrects the icon itself.
                int m = NowPlayingControls.nextShuffle(in.shuffle);
                if (helperCommand("shuffle:" + m)) {
                    in.shuffle = m;
                    renderButtons(in);
                }
                return;
            }
            case REPEAT: {
                int m = NowPlayingControls.nextRepeat(in.repeat);
                if (helperCommand("repeat:" + m)) {
                    in.repeat = m;
                    renderButtons(in);
                }
                return;
            }
            case OPEN:
                PackageManager pm = ctx.getPackageManager();
                Intent launch = pm.getLeanbackLaunchIntentForPackage(in.pkg);
                if (launch == null) launch = pm.getLaunchIntentForPackage(in.pkg);
                if (launch != null) {
                    try {
                        ctx.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    } catch (RuntimeException ignored) {
                    }
                }
                return;
            default:
                return;
        }
    }

    /**
     * One command line to the media helper, which calls the active session's controller.
     * False when no helper is running (the caller falls back to media keys where it can).
     */
    private boolean helperCommand(String cmd) {
        AdbKeys.Hid h = helper;
        if (h == null) return false;
        try {
            // Sink writes can block: keep them off the main thread. If the stream has died the
            // reader thread notices, drops the helper, and dumpsys + media keys take over.
            worker.execute(() -> {
                try {
                    h.stream.getSink().writeUtf8(cmd + "\n").flush();
                } catch (Throwable ignored) {
                }
            });
            return true;
        } catch (Throwable e) {
            return false;
        }
    }

    /** After a media-key press with no helper, re-read the session soon to show its new state. */
    private void pokeDumpsys() {
        if (helper != null) return; // the helper reports it within a second by itself
        main.removeCallbacks(dumpsysPoll);
        main.postDelayed(dumpsysPoll, 600);
    }

    private static void media(AudioManager am, int code) {
        if (am == null) return;
        long t = SystemClock.uptimeMillis();
        am.dispatchMediaKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0));
        am.dispatchMediaKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_UP, code, 0));
    }

    // ---------------------------------------------------------------- source 1: helper over ADB

    private boolean helperStarting;

    /** Only while a media session exists; the helper costs ~23 MB while it runs. */
    private void startHelper() {
        if (!started || helper != null || helperStarting) return;
        if (adb.state() != AdbKeys.State.READY) {
            adb.ensure(); // no ADB: dumpsys keeps the card up to date without art
            return;
        }
        helperStarting = true;
        int gen = generation;
        new Thread(() -> {
            AdbKeys.Hid h = adb.state() == AdbKeys.State.READY ? adb.shell(
                    "app_process -cp " + ctx.getPackageCodePath() + " /system/bin " + MediaHelper.class.getName()) : null;
            main.post(() -> {
                helperStarting = false;
                if (h == null) return; // dumpsys polling carries on and will try again
                if (gen != generation || !started) {
                    new Thread(() -> adb.stop(h)).start();
                    return;
                }
                helper = h;
                main.removeCallbacks(dumpsysPoll);
                Thread reader = new Thread(() -> readHelper(h, gen), "media-helper-read");
                reader.setDaemon(true);
                reader.start();
            });
        }, "media-helper-start").start();
    }

    private void readHelper(AdbKeys.Hid h, int gen) {
        try {
            for (String line; (line = h.stream.getSource().readUtf8Line()) != null; ) {
                if (!line.startsWith("{")) continue;
                JSONObject o = new JSONObject(line);
                if (o.has("error")) continue;
                Info i = null;
                Bitmap art = null;
                if (o.has("pkg")) {
                    i = new Info();
                    i.pkg = o.getString("pkg");
                    i.title = o.optString("title", null);
                    i.artist = o.optString("artist", null);
                    i.state = o.optInt("state");
                    i.pos = o.optLong("pos");
                    i.updated = o.optLong("updated");
                    i.speed = (float) o.optDouble("speed", 1);
                    i.duration = o.optLong("duration");
                    i.actions = o.optLong("actions");
                    i.shuffle = o.optInt("shuffle", NowPlayingControls.NOT_REPORTED);
                    i.repeat = o.optInt("repeat", NowPlayingControls.NOT_REPORTED);
                    i.artId = o.optInt("artId");
                    i.artUri = o.optString("artUri", null);
                    if (o.has("art")) {
                        byte[] jpg = Base64.decode(o.getString("art"), Base64.DEFAULT);
                        art = BitmapFactory.decodeByteArray(jpg, 0, jpg.length);
                    }
                }
                Info fi = i;
                Bitmap fart = art;
                main.post(() -> {
                    if (gen != generation) return;
                    if (fart != null && fi != null) {
                        helperArt = fart;
                        helperArtId = fi.artId;
                    }
                    show(fi);
                    if (fi == null) stopHelper(); // playback ended: free the helper
                });
            }
        } catch (Throwable ignored) {
        }
        // Helper ended (stopped, ADB off, connection dropped): back to dumpsys polling.
        main.post(() -> {
            if (helper == h) helper = null;
            if (gen == generation && started) {
                main.removeCallbacks(dumpsysPoll);
                main.post(dumpsysPoll);
            }
        });
    }

    private void stopHelper() {
        AdbKeys.Hid h = helper;
        helper = null;
        if (h != null) new Thread(() -> adb.stop(h), "media-helper-stop").start();
        main.removeCallbacks(dumpsysPoll);
        if (started) main.post(dumpsysPoll);
    }

    // ---------------------------------------------------------------- source 2: dumpsys

    private static final Pattern STATE = Pattern.compile(
            "state=PlaybackState \\{state=(\\d+), position=(-?\\d+),.*?speed=(-?[\\d.]+), updated=(\\d+), actions=(\\d+)");

    /**
     * Best session from `dumpsys media_session` (needs DUMP), or null. Blocking: run off the main
     * thread. Shared with the phone remote, which needs it while another app is on screen too.
     */
    static Info readSession(Context ctx) {
        Info best = null;
        int bestRank = 0;
        Process p = null;
        try {
            p = new ProcessBuilder("dumpsys", "media_session").redirectErrorStream(true).start();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                Info cur = null;
                boolean inStack = false;
                for (String line; (line = r.readLine()) != null; ) {
                    String t = line.trim();
                    if (t.startsWith("Sessions Stack")) {
                        inStack = true;
                        continue;
                    }
                    if (!inStack) continue;
                    if (t.startsWith("package=")) {
                        cur = new Info();
                        cur.pkg = t.substring(8);
                    } else if (cur != null && t.startsWith("state=PlaybackState")) {
                        Matcher m = STATE.matcher(t);
                        if (m.find()) {
                            cur.state = Integer.parseInt(m.group(1));
                            cur.pos = Long.parseLong(m.group(2));
                            cur.speed = Float.parseFloat(m.group(3));
                            cur.updated = Long.parseLong(m.group(4));
                            cur.actions = Long.parseLong(m.group(5));
                        }
                    } else if (cur != null && t.startsWith("metadata:")) {
                        int d = t.indexOf("description=");
                        if (d >= 0 && !cur.pkg.equals(ctx.getPackageName())) {
                            // MediaDescription.toString(): "title, subtitle, description"
                            String[] parts = t.substring(d + 12).split(", ", 3);
                            cur.title = blank(parts[0]);
                            cur.artist = parts.length > 1 ? blank(parts[1]) : null;
                            int rank = rank(cur.state);
                            if (rank > bestRank) {
                                best = cur;
                                bestRank = rank;
                            }
                        }
                        cur = null;
                    } else if (t.startsWith("Media button session")) {
                        break;
                    }
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (p != null) p.destroy();
        }
        return best;
    }

    private static String blank(String s) {
        return s == null || s.isEmpty() || s.equals("null") ? null : s;
    }

    private static int rank(int state) {
        return state == PlaybackState.STATE_PLAYING ? 3
                : state == PlaybackState.STATE_BUFFERING || state == PlaybackState.STATE_CONNECTING ? 2
                : state == PlaybackState.STATE_PAUSED ? 1 : 0;
    }

    // ---------------------------------------------------------------- display

    private void show(Info i) {
        info = i;
        boolean visible = i != null;
        if (visible) {
            String app = appLabel(i.pkg);
            setText(title, TextUtils.isEmpty(i.title) ? app : i.title);
            setText(artist, i.artist == null ? "" : i.artist);
            artist.setVisibility(TextUtils.isEmpty(i.artist) ? View.GONE : View.VISIBLE);
            setText(source, (app + " · " + stateLabel(i.state)).toUpperCase(Locale.ROOT));
            renderButtons(i);
            showCover(i);
            updateProgress();
        } else {
            clearCover();
            releaseVisualizer();
        }
        if (visible != shown) {
            shown = visible;
            card.setVisibility(visible ? View.VISIBLE : View.GONE);
            listener.onShownChanged(visible);
        }
        if (visible) syncVisualizer(i.state == PlaybackState.STATE_PLAYING);
        main.removeCallbacks(tick);
        if (needsTick()) main.postDelayed(tick, 1000);
        main.removeCallbacks(eqTick);
        if (eqActive()) main.post(eqTick);
    }

    /** Draws the transport row from the session's declared actions and reported modes. */
    private void renderButtons(Info i) {
        controls = NowPlayingControls.evaluate(i.actions, helper != null, i.shuffle, i.repeat);
        applyButton(SHUFFLE, controls.shuffle);
        applyButton(PREV, controls.prev);
        applyButton(PLAY_PAUSE, controls.playPause);
        applyButton(NEXT, controls.next);
        applyButton(REPEAT, controls.repeat);
        buttons[PLAY_PAUSE].setImageResource(
                i.state == PlaybackState.STATE_PLAYING ? R.drawable.ic_pause : R.drawable.ic_play);
        buttons[REPEAT].setImageResource(i.repeat == NowPlayingControls.REPEAT_ONE
                ? R.drawable.ic_repeat_one : R.drawable.ic_repeat);
        buttons[OPEN].setVisibility(View.VISIBLE);
        buttons[OPEN].setAlpha(1f);
        buttons[OPEN].setImageTintList(ColorStateList.valueOf(TEXT));
    }

    private void applyButton(int idx, NowPlayingControls.Button b) {
        ImageView v = buttons[idx];
        v.setVisibility(b.visible ? View.VISIBLE : View.GONE);
        v.setAlpha(b.enabled ? 1f : 0.32f);
        v.setImageTintList(ColorStateList.valueOf(b.active ? ACCENT : TEXT));
    }

    private boolean needsTick() {
        Info i = info;
        // A live stream's label is static; the helper already reports track/state changes.
        return started && visibleOnScreen && i != null && i.state == PlaybackState.STATE_PLAYING
                && (i.duration > 0 || helper == null);
    }

    private void updateProgress() {
        Info i = info;
        if (i == null) return;
        // The position math itself is pure and unit-tested in NowPlayingControls; this only draws.
        long pos = NowPlayingControls.positionAt(i.pos, i.updated, i.speed,
                i.state == PlaybackState.STATE_PLAYING, SystemClock.elapsedRealtime(), i.duration);
        if (i.duration > 0) {
            bar.setVisibility(View.VISIBLE);
            bar.set(NowPlayingControls.fraction(pos, i.duration));
            setText(time, NowPlayingControls.clock(pos) + " / "
                    + NowPlayingControls.clock(i.duration));
            time.setTextColor(DIM);
        } else {
            // The helper reports length 0 for live streams; dumpsys doesn't expose the length at all.
            bar.setVisibility(View.GONE);
            boolean live = helper != null;
            setText(time, live ? "\u25CF LANGSUNG" : NowPlayingControls.clock(pos));
            // Red, the broadcast "on air" colour (green already means OK/on in the System card).
            time.setTextColor(live ? LIVE : DIM);
        }
    }

    // ---------------------------------------------------------------- equalizer

    private boolean eqActive() {
        return started && shown && visibleOnScreen && info != null;
    }

    private void stepEq() {
        Info i = info;
        if (i == null) return;
        boolean playing = i.state == PlaybackState.STATE_PLAYING;
        // With a live Visualizer the FFT listener feeds the model; without one, dance procedurally.
        if (playing && visualizer == null) eq.procedural(SystemClock.elapsedRealtime());
        eqView.setLevels(eq.frame(playing));
    }

    /**
     * Keeps the output-mix Visualizer capturing exactly while music plays. Any failure —
     * RECORD_AUDIO not granted, firmware without the effect — leaves the procedural dance in
     * charge and is never retried in a loop; nothing here may crash the card.
     */
    private void syncVisualizer(boolean playing) {
        if (!playing) {
            if (visualizer != null) {
                try {
                    visualizer.setEnabled(false);
                } catch (Throwable ignored) {
                }
            }
            return;
        }
        if (visualizer != null) {
            try {
                visualizer.setEnabled(true);
            } catch (Throwable ignored) {
            }
            return;
        }
        if (visualizerDenied) return;
        if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) return;
        try {
            Visualizer v = new Visualizer(0); // session 0: the output mix, whatever app plays
            int[] range = Visualizer.getCaptureSizeRange();
            int size = 512;
            while (size * 2 <= range[1] && size < 1024) size *= 2;
            v.setCaptureSize(Math.max(range[0], size));
            v.setDataCaptureListener(new Visualizer.OnDataCaptureListener() {
                @Override
                public void onWaveFormDataCapture(Visualizer viz, byte[] waveform, int rate) {
                }

                @Override
                public void onFftDataCapture(Visualizer viz, byte[] fft, int rate) {
                    eq.fft(fft);
                }
            }, Visualizer.getMaxCaptureRate() / 2, false, true);
            v.setEnabled(true);
            visualizer = v;
        } catch (Throwable e) {
            visualizerDenied = true;
            releaseVisualizer();
        }
    }

    private void releaseVisualizer() {
        Visualizer v = visualizer;
        visualizer = null;
        if (v == null) return;
        try {
            v.setEnabled(false);
        } catch (Throwable ignored) {
        }
        try {
            v.release();
        } catch (Throwable ignored) {
        }
    }

    private void clearCover() {
        // No hidden artwork or session bitmap retained after playback ends.
        coverKey = null;
        helperArt = null;
        helperArtId = 0;
        cover.setImageDrawable(null);
        cover.artworkChanged();
    }

    /** Helper's cover art, else an http(s) art URI, else the app's icon. */
    private void showCover(Info i) {
        String key;
        if (helper != null && i.artId != 0 && i.artId == helperArtId && helperArt != null) {
            key = i.pkg + "|art" + i.artId;
            if (!key.equals(coverKey)) {
                coverKey = key;
                setCover(helperArt);
            }
            return;
        }
        key = i.pkg + "|" + i.artUri;
        if (key.equals(coverKey)) return;
        coverKey = key;
        showAppIcon(i.pkg);
        String uri = i.artUri;
        if (uri == null || !uri.startsWith("https://")) return;
        int size = px(58) * 2;
        worker.execute(() -> {
            Bitmap loaded = download(uri, size);
            if (loaded != null) main.post(() -> {
                if (started && key.equals(coverKey)) setCover(loaded);
            });
        });
    }

    /** No cover art: the app's icon, filling the square like a cover would. */
    private void showAppIcon(String pkg) {
        try {
            Drawable icon = ctx.getPackageManager().getApplicationIcon(pkg);
            cover.setImageDrawable(icon);
            cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        } catch (PackageManager.NameNotFoundException e) {
            cover.setImageResource(R.drawable.ic_music);
            cover.setScaleType(ImageView.ScaleType.CENTER);
        }
        cover.artworkChanged();
    }

    private void setCover(Bitmap bmp) {
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        cover.setImageBitmap(bmp);
        cover.artworkChanged();
    }

    private static Bitmap download(String uri, int size) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(uri).openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(8000);
            if (c.getResponseCode() != 200) return null;
            byte[] data;
            try (InputStream in = c.getInputStream()) {
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                for (int n; (n = in.read(buf)) > 0 && out.size() < 8 << 20; ) out.write(buf, 0, n);
                data = out.toByteArray();
            }
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, o);
            o.inSampleSize = 1;
            while (o.outWidth / (o.inSampleSize * 2) >= size && o.outHeight / (o.inSampleSize * 2) >= size) o.inSampleSize *= 2;
            o.inJustDecodeBounds = false;
            return BitmapFactory.decodeByteArray(data, 0, data.length, o);
        } catch (Exception | OutOfMemoryError e) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    // ---------------------------------------------------------------- helpers

    private String appLabel(String pkg) {
        try {
            ApplicationInfo ai = ctx.getPackageManager().getApplicationInfo(pkg, 0);
            return ctx.getPackageManager().getApplicationLabel(ai).toString();
        } catch (PackageManager.NameNotFoundException e) {
            return pkg;
        }
    }

    static String stateLabel(int state) {
        switch (state) {
            case PlaybackState.STATE_PLAYING: return "Diputar";
            case PlaybackState.STATE_PAUSED: return "Jeda";
            case PlaybackState.STATE_BUFFERING:
            case PlaybackState.STATE_CONNECTING: return "Memuat";
            default: return "Sedang diputar";
        }
    }

    private static void setText(TextView v, String s) {
        if (!s.contentEquals(v.getText())) v.setText(s);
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

    private LinearLayout.LayoutParams top(int dps) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = px(dps);
        return lp;
    }

    private int px(float dps) {
        return Math.round(dps * dp);
    }

    /** The equalizer strip along the cover's bottom edge: warm sunset bars fed by {@link EqModel}. */
    private static final class EqView extends View {
        private final Paint scrimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private float[] levels = new float[EqModel.BARS];
        private int lastH;

        EqView(Context c) {
            super(c);
            scrimPaint.setColor(0x66120D16);
        }

        void setLevels(float[] l) {
            levels = l;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth(), h = getHeight();
            if (w == 0 || h == 0) return;
            if (h != lastH) {
                lastH = h;
                barPaint.setShader(new LinearGradient(0, 0, 0, h,
                        0xF2FFD166, 0xF2FF8A1E, Shader.TileMode.CLAMP));
            }
            canvas.drawRect(0, 0, w, h, scrimPaint);
            int bars = levels.length;
            float slot = w / (float) bars, barW = slot * 0.54f;
            for (int i = 0; i < bars; i++) {
                float lh = Math.max(2f, levels[i] * (h - 3));
                float x = i * slot + (slot - barW) / 2f;
                r.set(x, h - lh, x + barW, h);
                canvas.drawRoundRect(r, barW / 2f, barW / 2f, barPaint);
            }
        }
    }

    private static final class Bar extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private float fraction;

        Bar(Context c) {
            super(c);
        }

        void set(float f) {
            if (Math.abs(f - fraction) < 0.001f) return;
            fraction = f;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float h = getHeight(), rad = h / 2f;
            r.set(0, 0, getWidth(), h);
            paint.setColor(0x2BFFEAD6);
            canvas.drawRoundRect(r, rad, rad, paint);
            r.right = getWidth() * fraction;
            paint.setColor(ACCENT);
            canvas.drawRoundRect(r, rad, rad, paint);
        }
    }
}
