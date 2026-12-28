package com.swadaya.tv;

import android.Manifest;
import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.PorterDuff;
import android.graphics.SurfaceTexture;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaPlayer;
import android.media.tv.TvContract;
import android.media.tv.TvInputInfo;
import android.media.tv.TvInputManager;
import android.net.ConnectivityManager;
import android.net.Uri;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.format.DateFormat;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Apple TV style home screen. Focus is a small state machine (section + index) driven from
 * dispatchKeyEvent rather than Android's focus search, so every D-pad press has exactly one
 * outcome: Up/Down move one row, Up from the dock goes to the top bar, row and bar ends stop.
 */
public class MainActivity extends Activity {
    private static final int TOP = 0, DOCK = 1, GRID = 2, MENU = 3, NOW = 4, UP = 5, SETTINGS = 6, CARD = 7,
            DETAIL = 8;
    // Home cards that can take focus (OK: refresh, hold OK: their Settings section), in reading order.
    private static final int CARD_PRAYER = 0, CARD_WEATHER = 1, CARD_SOCCER = 2, CARD_SYSTEM = 3, CARD_DAILY = 4;
    private static final float NOW_SCALE = 1.12f;
    /**
     * The card columns' width, dp: left (Prayer, Weather) and right (System, Daily, Now
     * Playing) the same, 30 dp apart, from 64 dp in to under the Settings button (896 dp).
     */
    private static final int RIGHT_CARD_W = 401; // System and Now Playing cards, dp
    // Apps per row (Settings → Home screen): the dock and each app-list row, 5 to 7.
    private static final float TILE_SCALE = 1.08f, GRID_TILE_SCALE = 1.0f, PILL_SCALE = 1.06f;
    private static final float GRID_LABEL_IDLE_ALPHA = 0.80f;
    // dp
    // Tile sizes for that many columns (applyGridSize): the row always spans ROW_W, the width
    // five 172dp columns had, so tiles grow or shrink to fill it (5 per row: 152 x 86). The gap
    // between tiles and their shape scale with them. dp.
    private static final int ROW_W = 5 * 172, LABEL_GAP = 10, LABEL_ROOM = 46;
    private int cols, tileW, tileH, colW, rowPitch;
    // The grid runs to the top of the screen (GRID_TOP 0) with its first row 78dp down, clearing
    // the pinned All Apps header while scrolled rows shade cleanly under gridTopFade.
    private static final int GRID_TOP = 0, GRID_PAD_TOP = 78, GRID_PAD_BOTTOM = 48;
    // PEEK: 0 keeps row-0 grid tiles cleanly off-screen on Home so tiles are never sliced mid-tile at rest.
    // Focused dock app's name above the dock: line height (layout: 22dp) and gap to the dock.
    private static final int HERO_H = 22, HERO_GAP = 4;
    private static final float PEEK_ALPHA = 0f;
    private static final int PEEK = 0, BAND_GAP = 12, BAND_PAD_V = 10, TILE_RADIUS = 14;
    private static final Locale LOCALE_ID = new Locale("id", "ID");
    private static final java.time.format.DateTimeFormatter DATE_FMT_ID =
            java.time.format.DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy", LOCALE_ID);
    private static final String[] HOLIDAY_NAMES = {
            "Idul Fitri", "Idul Adha", "Idul Fitri", "Idul Adha",
            "Idul Fitri", "Idul Adha", "Idul Fitri", "Idul Adha",
            "Idul Fitri", "Idul Adha", "Idul Fitri", "Idul Adha"
    };
    private static final java.time.LocalDate[] HOLIDAY_DATES = {
            java.time.LocalDate.of(2025, 3, 31), java.time.LocalDate.of(2025, 6, 7),
            java.time.LocalDate.of(2026, 3, 20), java.time.LocalDate.of(2026, 5, 27),
            java.time.LocalDate.of(2027, 3, 10), java.time.LocalDate.of(2027, 5, 17),
            java.time.LocalDate.of(2028, 2, 27), java.time.LocalDate.of(2028, 5, 5),
            java.time.LocalDate.of(2029, 2, 15), java.time.LocalDate.of(2029, 4, 24),
            java.time.LocalDate.of(2030, 2, 5), java.time.LocalDate.of(2030, 4, 13)
    };
    private static final Object PAYLOAD_TILE = new Object();

    private final Handler main = new Handler(Looper.getMainLooper());
    /** Open the Inputs menu (the remote's Input button on a TV without its own picker: InputsActivity). */
    static final String ACTION_INPUTS = "com.swadaya.tv.action.INPUTS";
    /** The Net traffic monitor's notification: Settings, on Net traffic. */
    static final String ACTION_NET_TRAFFIC = "com.swadaya.tv.action.NET_TRAFFIC";
    /** A remote button set to "Quick menu" (Settings → Button Mapper): home, with the quick menu open. */
    static final String ACTION_QUICK_MENU = "com.swadaya.tv.action.QUICK_MENU";
    /** A remote button set to "SwadayaTV settings": home, with Settings open. */
    static final String ACTION_SETTINGS = "com.swadaya.tv.action.SETTINGS";
    /**
     * A remote button mapped to Home, pressed while the launcher is already in front: return to the
     * dock. The accessibility GLOBAL_ACTION_HOME doesn't, because it cycles the activity through
     * onStop, so onNewIntent's "already home" reset is guarded out by hiddenSinceResume.
     */
    static final String ACTION_GO_HOME = "com.swadaya.tv.action.GO_HOME";
    private static final int REQUEST_VPN = 72;
    private boolean wantInputs, wantNetTraffic, wantQuickMenu, wantSettings;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Map<String, AppEntry> rendered = new HashMap<>();
    private final List<ImageView> dockTiles = new ArrayList<>();
    private final int[] loc = new int[2];

    private float dp;
    private int screenW, screenH;
    private SharedPreferences prefs;

    private FrameLayout page;
    private ImageView wallpaper;
    private GlassHighlightView highlight;
    private TextView clock, date, hijri, hero;
    private View glow;
    private View[] homeViews;
    private SystemPanel system;
    private NowPlayingPanel nowPlaying;
    private UpScreen up;
    private SettingsScreen settingsScreen;
    private FrameLayout settingsPage;
    private CardDetailScreen detailScreen;
    private FrameLayout detailPage;
    private FrameLayout upPage;
    private PrayerPanel prayer;
    private WeatherPanel weather;
    private SoccerPanel soccer;
    private DailyPanel daily;
    private View prayerCard, weatherCard, soccerCard, sysCardView, dailyCardView, leftCardsView;
    private View gridHeader;
    private TextView greeting, holidayCountdown, gridMeta, gridFooterHint;
    private WeatherEffects weatherFx;
    /** Usage scores; all time drives the grid order. */
    private UsageScores.Scores usageScores = UsageScores.Scores.NONE;
    private final GradientDrawable glowDrawable = new GradientDrawable();
    private int glowColor = Color.TRANSPARENT;
    private ValueAnimator glowAnim;
    // Top bar, left to right: bell, Inputs, Wi-Fi, Settings (icon-only round buttons).
    private static final int PILL_BELL = 0, PILL_INPUTS = 1, PILL_WIFI = 2, PILL_SETTINGS = 3;
    private View[] pills;
    private TextView bellBadge;
    private final Alerts.Listener alertsChanged = this::updateBell;
    private LinearLayout dockRow;
    private RecyclerView grid;
    private final GridAdapter adapter = new GridAdapter();
    private LinearLayout menu;
    // The glass dropdown: Inputs (from the pill) or an app's options (hold OK / Menu on a tile).
    private static final class MenuItem {
        final String label;
        final Runnable action;
        final int icon, iconColor;

        MenuItem(String label, Runnable action) {
            this(label, action, 0, 0);
        }

        MenuItem(String label, Runnable action, int icon, int iconColor) {
            this.label = label;
            this.action = action;
            this.icon = icon;
            this.iconColor = iconColor;
        }
    }

    private final List<MenuItem> menuItems = new ArrayList<>();
    private int menuReturnSection = TOP, menuReturnIdx;
    /** Rows at the top of the menu that aren't choices (a confirmation's question): 0 or 1. */
    private int menuTop;

    // Dock editing: MOVE wiggles the focused dock app and Left/Right shift it; REPLACE picks which
    // dock app the chosen app replaces (dock full).
    private static final int EDIT_NONE = 0, EDIT_MOVE = 1, EDIT_REPLACE = 2;
    private int editMode = EDIT_NONE;
    private AppEntry replaceWith;
    private String pendingDockFocus; // after a dock change, focus this app in the dock
    private ValueAnimator wiggle;
    private final DockConfig.Listener dockChanged = this::loadApps;
    private long dockStamp; // dock.txt as of the last load: reload if it changed behind our back

    private List<AppEntry> dock = new ArrayList<>();
    // dock.txt as loaded, the part of it the dock shows, and the installed apps: dockPkgs() keeps
    // the apps a lower "apps per row" hides.
    private List<String> savedDock = new ArrayList<>(), shownDock = new ArrayList<>();
    private Set<String> installedPkgs = new HashSet<>();
    private List<AppEntry> apps = new ArrayList<>();

    private int section = DOCK, topIdx, dockIdx, gridIdx, menuIdx, nowIdx, upIdx, cardIdx;
    // Where the grid's scroll is heading (scrollGridToRow / return home); the highlight is placed
    // against this, so it goes straight to its final spot while the list scrolls under it.
    private int gridScrollTarget;
    private int armedKey = KeyEvent.KEYCODE_UNKNOWN;
    private boolean resumed;
    // Home was hidden (another app on top) since it was last resumed. Android pauses an
    // activity before handing it a new intent, so `resumed` can't tell "Home pressed on home".
    private boolean hiddenSinceResume;
    // Cards that refresh (System, Now Playing) run only while home is resumed AND has window
    // focus: the screensaver (a daydream window) covers home without pausing it.
    private boolean live;
    private boolean appsLoaded;
    // The dock band starts hidden (XML) and is revealed with an expand once its icons are drawn:
    // at a cold boot the package list and tile renderer arrive after the first frame, and a strip
    // of empty tiles looks broken.
    private boolean dockShown;
    private boolean tilesDropped;
    private long wallpaperStamp = -1;
    private boolean wallpaperFetching;
    private long bingAttemptAt;                 // throttle Bing refresh retries (e.g. offline)
    private java.time.LocalDate lastWallpaperDay; // reload the wallpaper after midnight (Bing daily)
    // Settings → Wallpaper list: the focused wallpaper, shown but not saved (null: the saved one).
    private String wallpaperPreview;
    private int wallpaperGen;
    // Live wallpaper: the player on the TextureView under the photo layer. videoWanted is the
    // identity being aimed at (the choice itself, or "liveauto#<id>" in Ikut cuaca mode),
    // videoShown the one actually loaded; a failed identity is not retried this session.
    private TextureView videoView;
    private View videoDim;
    private MediaPlayer videoPlayer;
    private boolean videoSurfaceReady, videoPrepared, videoFetching;
    private String videoWanted, videoShown;
    private File videoWantedFile;
    private final Set<String> videoGagal = new HashSet<>();
    private ConnectivityManager.NetworkCallback netCallback;

    private final Runnable reloadApps = this::loadApps;

    // Phone remote D-pad keys, attached only while the home screen is on the TV.
    private final RemoteBridge.Launcher remoteKeys = k -> main.post(() -> {
        switch (k) {
            case "up": onUp(); break;
            case "down": onDown(); break;
            case "left": onSide(-1); break;
            case "right": onSide(1); break;
            case "ok": onSelect(); break;
            case "back": onBack(); break;
            default: break;
        }
    });
    // Saved shortly after every move: on a 1 GB TV the launcher can be killed without onPause.
    private final Runnable saveFocus = this::saveFocus;

    private final BroadcastReceiver packageReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            main.removeCallbacks(reloadApps);
            main.postDelayed(reloadApps, 600);
        }
    };

    private final BroadcastReceiver timeReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            updateClock();
        }
    };

    /** Same proportions on every TV: the screen is treated as 960 x 540 dp (see UiScale). */
    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        applyOverrideConfiguration(UiScale.config(base));
    }

    /** The screen's size or density changed (e.g. another resolution): lay out again for it. */
    @Override
    public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (UiScale.config(getApplicationContext()).densityDpi != getResources().getConfiguration().densityDpi) {
            recreate();
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LauncherSettings.initializeDeviceDefaults(this);
        setContentView(R.layout.activity_main);
        dp = getResources().getDisplayMetrics().density;
        wantInputs = ACTION_INPUTS.equals(getIntent().getAction());
        wantNetTraffic = ACTION_NET_TRAFFIC.equals(getIntent().getAction());
        wantQuickMenu = ACTION_QUICK_MENU.equals(getIntent().getAction());
        wantSettings = ACTION_SETTINGS.equals(getIntent().getAction());
        // After an update Android sometimes leaves the accessibility service unconnected.
        RemoteAccessibilityService.checkSoon(this);
        screenW = getResources().getDisplayMetrics().widthPixels;
        screenH = getResources().getDisplayMetrics().heightPixels;
        prefs = getSharedPreferences("home", MODE_PRIVATE);

        // Bell: Bluetooth names and the ACL connect/disconnect broadcasts need BLUETOOTH_CONNECT
        // on Android 12+, and it is a runtime permission. Ask on a fresh start; without it those
        // alerts simply don't appear (the rest of the bell is unaffected).
        if (savedInstanceState == null && Build.VERSION.SDK_INT >= 31
                && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] {Manifest.permission.BLUETOOTH_CONNECT}, 0);
        }

        page = findViewById(R.id.page);
        wallpaper = findViewById(R.id.wallpaper);
        videoView = findViewById(R.id.wallpaperVideo);
        videoDim = findViewById(R.id.wallpaperVideoDim);
        videoView.setOpaque(false); // the poster (photo layer) shows through until the first frame
        videoView.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override
            public void onSurfaceTextureAvailable(SurfaceTexture surface, int w, int h) {
                videoSurfaceReady = true;
                if (videoWantedFile != null) mulaiPlayer();
            }

            @Override
            public void onSurfaceTextureSizeChanged(SurfaceTexture surface, int w, int h) {}

            @Override
            public boolean onSurfaceTextureDestroyed(SurfaceTexture surface) {
                // Home went away: the surface is gone, so the player goes too. Coming back
                // re-runs loadWallpaper (onResume) and starts it again.
                videoSurfaceReady = false;
                videoShown = null;
                lepasPlayer();
                return true;
            }

            @Override
            public void onSurfaceTextureUpdated(SurfaceTexture surface) {}
        });
        highlight = findViewById(R.id.highlight);
        hijri = findViewById(R.id.hijri);
        clock = findViewById(R.id.clock);
        greeting = findViewById(R.id.greeting);
        holidayCountdown = findViewById(R.id.holidayCountdown);
        date = findViewById(R.id.date);
        hero = findViewById(R.id.hero);
        glow = findViewById(R.id.glow);
        dockRow = findViewById(R.id.dockRow);
        grid = findViewById(R.id.grid);
        menu = findViewById(R.id.menu);
        pills = new View[] {findViewById(R.id.pillBell), findViewById(R.id.pillInputs), findViewById(R.id.pillWifi),
                findViewById(R.id.pillSettings)};
        bellBadge = findViewById(R.id.bellBadge);
        bellBadge.setTypeface(Fonts.outfit(this, 600));
        LinearLayout weatherCard = findViewById(R.id.weatherPanel), sysCard = findViewById(R.id.sysPanel),
                prayerCard = findViewById(R.id.prayerPanel),
                soccerCard = findViewById(R.id.soccerPanel), dailyCard = findViewById(R.id.dailyPanel),
                nowCard = findViewById(R.id.nowPlaying);
        this.prayerCard = prayerCard;
        this.weatherCard = weatherCard;
        this.soccerCard = soccerCard;
        this.sysCardView = sysCard;
        this.dailyCardView = dailyCard;
        this.leftCardsView = findViewById(R.id.leftCards);
        gridHeader = findViewById(R.id.gridHeader);
        TextView gridTitle = findViewById(R.id.gridTitle);
        gridMeta = findViewById(R.id.gridMeta);
        gridFooterHint = findViewById(R.id.gridFooterHint);
        gridTitle.setTypeface(Fonts.outfit(this, 600));
        gridMeta.setTypeface(Fonts.outfit(this, 500));
        gridFooterHint.setTypeface(Fonts.outfit(this, 400));
        hero.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if ((r - l) != (or - ol)) positionHero(false);
        });
        homeViews = new View[] {findViewById(R.id.clockBlock), findViewById(R.id.pills), findViewById(R.id.dockBand),
                sysCard, prayerCard, dailyCard, weatherCard, soccerCard,
                findViewById(R.id.peekFade), nowCard};
        system = new SystemPanel(this, sysCard, worker);
        nowPlaying = new NowPlayingPanel(this, nowCard, worker, shown -> {
            // Playback ended while its buttons had focus: back to the dock (or top bar if dock is empty).
            if (!shown && section == NOW) focusHomeAnchor();
            showDaily(); // Now Playing takes the Daily card's spot while something plays
        });
        prayer = new PrayerPanel(this, prayerCard, hijri, worker);
        upPage = findViewById(R.id.upPage);
        upPage.setTranslationY(-screenH);
        up = new UpScreen(this, upPage, worker, () -> {
            if (section != UP) return;
            if (up.count() == 0) upIdx = 0;
            else upIdx = clamp(upIdx, up.count());
            up.setFocused(upIdx);
        });
        // The weather on the glass: over the wallpaper, under everything else.
        weatherFx = new WeatherEffects(this, wallpaper);
        FrameLayout rootView = findViewById(R.id.root);
        rootView.addView(weatherFx, rootView.indexOfChild(wallpaper) + 1, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        weather = new WeatherPanel(this, weatherCard, weatherFx);
        soccer = new SoccerPanel(this, soccerCard);
        daily = new DailyPanel(this, dailyCard, worker);
        alignSystemPanel();
        centreDatesOnClock();

        hijri.setTypeface(Fonts.outfit(this, 400));
        clock.setTypeface(Fonts.outfit(this, 300));
        clock.setFontFeatureSettings("tnum");
        greeting.setTypeface(Fonts.outfit(this, 600));
        date.setTypeface(Fonts.outfit(this, 500));
        holidayCountdown.setTypeface(Fonts.outfit(this, 500));
        hero.setTypeface(Fonts.outfit(this, 500));
        for (View p : pills) ((ImageView) p).setImageTintList(android.content.res.ColorStateList.valueOf(0xF2FFF7EE));
        Alerts.get().addListener(alertsChanged);
        updateBell();

        glowDrawable.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        glowDrawable.setGradientRadius(px(410));
        glowDrawable.setColors(new int[] {Color.TRANSPARENT, Color.TRANSPARENT});
        glow.setBackground(glowDrawable);

        applyGridSize();
        layoutPage();

        grid.setLayoutManager(new GridLayoutManager(this, cols));
        grid.setItemAnimator(null);
        grid.setHasFixedSize(true);
        grid.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        grid.setAdapter(adapter);

        // The highlight re-reads its target whenever anything is about to draw, so it follows
        // page slides, grid scrolls and tile scale animations without any polling.
        findViewById(R.id.root).getViewTreeObserver().addOnPreDrawListener(() -> {
            updateHighlight(false);
            placeBellBadge();
            return true;
        });

        IntentFilter pf = new IntentFilter();
        pf.addAction(Intent.ACTION_PACKAGE_ADDED);
        pf.addAction(Intent.ACTION_PACKAGE_REMOVED);
        pf.addAction(Intent.ACTION_PACKAGE_CHANGED);
        pf.addAction(Intent.ACTION_PACKAGE_REPLACED);
        pf.addDataScheme("package");
        ContextCompat.registerReceiver(this, packageReceiver, pf, ContextCompat.RECEIVER_EXPORTED);

        DockConfig.addListener(dockChanged);
        detailPage = findViewById(R.id.detailPage);
        detailScreen = new CardDetailScreen(this, detailPage, card -> refreshCard(card));
        settingsPage = findViewById(R.id.settingsPage);
        settingsScreen = new SettingsScreen(this, settingsPage, worker, new SettingsScreen.Host() {
            @Override
            public void onFocusMoved() {
                settingsPage.invalidate();
            }

            @Override
            public void openTvSettings() {
                startSafely(ProjectorSupport.settings(MainActivity.this));
            }

            @Override
            public void startScreenSaver() {
                startScreenSaverNow();
            }

            @Override
            public void openScreenSaverSettings() {
                try {
                    startActivity(new Intent(Settings.ACTION_DREAM_SETTINGS));
                } catch (ActivityNotFoundException | SecurityException e) {
                    startSafely(new Intent(Settings.ACTION_SETTINGS)); // no screen-saver page
                }
            }

            @Override
            public void previewWallpaper(String id) {
                wallpaperPreview = id;
                loadWallpaper();
            }

            @Override
            public void startNetTraffic() {
                Intent approve;
                try {
                    approve = android.net.VpnService.prepare(MainActivity.this);
                } catch (RuntimeException e) {
                    TrafficMonitor.status = "Persetujuan VPN tidak tersedia di TV ini";
                    settingsScreen.refreshRows();
                    return;
                }
                if (approve == null) startNetCapture(); // approved before
                else startActivityForResult(approve, REQUEST_VPN);
            }
        });
        LauncherSettings.addListener(settingsChanged);
        LauncherSettings.detectZone(this); // the prayer zone's Auto: the TV's zone from its location
        applyCardSettings(); // Mode Enteng: heavy cards unloaded from the start
        loadApps(); // restores focus when the list arrives
        startForegroundService(new Intent(this, RemoteService.class));
    }

    // ---------------------------------------------------------------- layout

    private int px(float dps) {
        return Math.round(dps * dp);
    }

    private void place(View v, int top, int height) {
        ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) v.getLayoutParams();
        lp.topMargin = top;
        if (height != 0) lp.height = height;
        v.setLayoutParams(lp);
    }

    /** Grid's top edge on the home screen: its first row peeks PEEK dp above the screen bottom. */
    private int gridTop() {
        return screenH - px(PEEK + GRID_PAD_TOP);
    }

    /** How far the page slides up so the grid starts at GRID_TOP. */
    private int gridShift() {
        return gridTop() - px(GRID_TOP);
    }

    /** Columns and tile sizes for Settings → Home screen → Apps per row. */
    private void applyGridSize() {
        cols = DockConfig.size(this);
        colW = ROW_W / cols;
        tileW = Math.round(colW * 152f / 172f);
        tileH = Math.round(tileW * 86f / 152f);
        rowPitch = tileH + LABEL_ROOM;
    }

    /** Apps per row changed: new columns, tile sizes and dock length, tiles drawn again. */
    private void onAppsPerRowChanged() {
        applyGridSize();
        layoutPage();
        ((GridLayoutManager) grid.getLayoutManager()).setSpanCount(cols);
        rendered.clear(); // tiles are drawn at their size
        loadApps();
    }

    private void layoutPage() {
        place(page, 0, gridTop() + screenH - px(GRID_TOP));
        int bandH = px(tileH + 2 * BAND_PAD_V);
        int bandTop = screenH - px(PEEK + BAND_GAP) - bandH;
        place(findViewById(R.id.dockBand), bandTop, 0);
        int heroTop = bandTop - px(HERO_GAP + HERO_H);
        place(hero, heroTop, 0);
        place(glow, heroTop + px(HERO_H / 2) - px(410), 0);
        place(grid, gridTop(), screenH - px(GRID_TOP));
        // Shadow from just under the dock band to the screen edge when PEEK > 0; hidden when PEEK == 0.
        View fade = findViewById(R.id.peekFade);
        if (PEEK > 0) {
            fade.setVisibility(View.VISIBLE);
            ViewGroup.LayoutParams flp = fade.getLayoutParams();
            flp.height = px(PEEK + BAND_GAP - 4);
            fade.setLayoutParams(flp);
        } else {
            fade.setVisibility(View.GONE);
        }
        int side = (screenW - px(cols * colW)) / 2;
        grid.setPadding(side, px(GRID_PAD_TOP), side, px(GRID_PAD_BOTTOM));
        int headerSide = side + px((colW - tileW) / 2f);
        gridHeader.setPaddingRelative(headerSide, px(20), headerSide, px(8));
    }

    /**
     * Puts the middle of the date stack on the middle of the clock's digits, clamped so the
     * 4-line header stack never shifts below the clock's bottom edge into the cards row.
     */
    private void centreDatesOnClock() {
        View col = findViewById(R.id.dateCol);
        android.graphics.Rect digits = new android.graphics.Rect();
        col.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            clock.getPaint().getTextBounds("0", 0, 1, digits);
            float digitsMid = clock.getTop() + clock.getBaseline() + digits.exactCenterY();
            float colMid = t + (b - t) / 2f;
            float maxShift = Math.max(0f, clock.getHeight() - (b - t));
            col.setTranslationY(Math.round(Math.max(-px(2), Math.min(maxShift, digitsMid - colMid))));
        });
    }

    /** The stats card starts under the Inputs pill and ends with the pill row, whatever the Wi-Fi name. */
    private void alignSystemPanel() {
        View row = findViewById(R.id.pills), card = findViewById(R.id.sysPanel);
        row.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            // Fixed width, right edge under the Settings pill: the Wi-Fi pill's label changes
            // ("No internet", "Disconnected", network names) mustn't resize the cards.
            int right = r - row.getPaddingEnd();
            int width = px(RIGHT_CARD_W);
            ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) card.getLayoutParams();
            int end = screenW - right;
            if (lp.width != width || lp.getMarginEnd() != end) {
                lp.width = width;
                lp.setMarginEnd(end);
                card.post(() -> card.setLayoutParams(lp));
            }
        });
        // Now Playing and the Daily card sit under the system card, same width and edges.
        card.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> placeNowPlaying());
    }

    /**
     * Now Playing and the Daily card (they share one spot): under the system card, same width
     * and edges; in its place when it's off.
     */
    private void placeNowPlaying() {
        View card = findViewById(R.id.sysPanel);
        underSystem(card, findViewById(R.id.nowPlaying));
        underSystem(card, findViewById(R.id.dailyPanel));
    }

    private void underSystem(View card, View np) {
        ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) np.getLayoutParams();
        ViewGroup.MarginLayoutParams sp = (ViewGroup.MarginLayoutParams) card.getLayoutParams();
        boolean below = card.getVisibility() != View.GONE;
        if (below && card.getBottom() == 0) return; // not laid out yet
        int gap = px(!dock.isEmpty() ? 5.5f : 9f);
        int top = below ? card.getBottom() + gap : sp.topMargin;
        int width = sp.width > 0 ? sp.width : card.getWidth();
        if (lp.width != width || lp.getMarginEnd() != sp.getMarginEnd() || lp.topMargin != top) {
            lp.width = width;
            lp.setMarginEnd(sp.getMarginEnd());
            lp.topMargin = top;
            np.post(() -> np.setLayoutParams(lp));
        }

    }

    /**
     * Adjusts card container top positions, vertical paddings and gaps so populated-dock Home fits
     * every card row (including 4-row Sepak Bola + footer) cleanly above hero/dockBand, while
     * empty-dock Home redistributes the cards with breathing room above the onboarding dock bar.
     */
    private void applyCompactCards(boolean hasDock) {
        if (prayer != null) prayer.setCompact(hasDock);
        if (weather != null) weather.setCompact(hasDock);
        if (system != null) system.setCompact(hasDock);
        if (soccer != null) soccer.setCompact(hasDock);
        if (daily != null) daily.setCompact(hasDock);
        int cardTop = px(hasDock ? 88 : 98);
        if (leftCardsView != null) {
            ViewGroup.MarginLayoutParams llp = (ViewGroup.MarginLayoutParams) leftCardsView.getLayoutParams();
            if (llp.topMargin != cardTop) {
                llp.topMargin = cardTop;
                leftCardsView.setLayoutParams(llp);
            }
        }
        if (sysCardView != null) {
            ViewGroup.MarginLayoutParams slp = (ViewGroup.MarginLayoutParams) sysCardView.getLayoutParams();
            if (slp.topMargin != cardTop) {
                slp.topMargin = cardTop;
                sysCardView.setLayoutParams(slp);
            }
        }
        int pt = px(hasDock ? 6f : 9.5f), pb = px(hasDock ? 6.5f : 10.5f);
        for (View cv : new View[] {prayerCard, weatherCard, soccerCard, sysCardView, dailyCardView}) {
            if (cv != null) cv.setPaddingRelative(cv.getPaddingStart(), pt, cv.getPaddingEnd(), pb);
        }
        int gap = px(hasDock ? 4.5f : 9f);
        if (weatherCard != null) {
            ViewGroup.MarginLayoutParams wlp = (ViewGroup.MarginLayoutParams) weatherCard.getLayoutParams();
            boolean showPrayer = prayerCard != null && prayerCard.getVisibility() != View.GONE;
            int wt = showPrayer ? gap : 0;
            if (wlp.topMargin != wt) {
                wlp.topMargin = wt;
                weatherCard.setLayoutParams(wlp);
            }
        }
        if (soccerCard != null) {
            ViewGroup.MarginLayoutParams slp = (ViewGroup.MarginLayoutParams) soccerCard.getLayoutParams();
            boolean above = (prayerCard != null && prayerCard.getVisibility() != View.GONE)
                    || (weatherCard != null && weatherCard.getVisibility() != View.GONE);
            int st = above ? gap : 0;
            if (slp.topMargin != st) {
                slp.topMargin = st;
                soccerCard.setLayoutParams(slp);
            }
        }
        placeNowPlaying();
    }

    private ImageView newDockTile() {
        FrameLayout column = new FrameLayout(this);
        column.setClipChildren(false);
        ImageView tile = new ImageView(this);
        tile.setBackgroundResource(R.drawable.tile_bg);
        tile.setClipToOutline(true);
        tile.setScaleType(ImageView.ScaleType.FIT_XY);
        column.addView(tile, new FrameLayout.LayoutParams(px(tileW), px(tileH), Gravity.CENTER));
        dockRow.addView(column, new LinearLayout.LayoutParams(px(colW), px(tileH)));
        return tile;
    }

    // ---------------------------------------------------------------- apps

    /**
     * App list, dock and usage ranking are read on the worker (PackageManager and usage-stats
     * queries take a few hundred ms on this TV), so the home screen draws first and fills in.
     */
    private void loadApps() {
        worker.execute(() -> {
            List<AppEntry> all = AppRepository.load(this);
            List<String> dockPkgs = DockConfig.load(this);
            long stamp = DockConfig.stamp(this); // after load(), which may restore the shared copy
            dockStamp = stamp;
            UsageScores.Scores scores = UsageScores.read(this);
            main.post(() -> applyApps(all, dockPkgs, scores));
        });
    }

    /**
     * Forgets cached tiles of apps that are gone (uninstalled, or no longer launchable), so their
     * bitmaps aren't kept until the process dies. A tile the grid is still showing is not
     * recycled: it hasn't rebound yet, and drawing a recycled bitmap crashes.
     */
    private void pruneTileCache(List<AppEntry> all) {
        Set<String> live = new HashSet<>();
        for (AppEntry e : all) live.add(e.cacheKey);
        Set<Bitmap> onScreen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (int i = 0; i < grid.getChildCount(); i++) {
            RecyclerView.ViewHolder vh = grid.getChildViewHolder(grid.getChildAt(i));
            if (!(vh instanceof Holder)) continue;
            Drawable d = ((Holder) vh).tile.getDrawable();
            if (d instanceof BitmapDrawable) onScreen.add(((BitmapDrawable) d).getBitmap());
        }
        for (Iterator<AppEntry> it = rendered.values().iterator(); it.hasNext(); ) {
            AppEntry e = it.next();
            if (live.contains(e.cacheKey)) continue;
            it.remove();
            if (e.tile != null && !onScreen.contains(e.tile)) e.tile.recycle();
            e.tile = null;
        }
    }

    @SuppressLint("NotifyDataSetChanged") // the whole list is new: re-read and re-sorted
    private void applyApps(List<AppEntry> all, List<String> dockPkgs, UsageScores.Scores scores) {
        boolean firstLoad = !appsLoaded;
        String focusedPkg = focusedPackage();
        Map<String, AppEntry> byPkg = new HashMap<>();
        for (AppEntry e : all) byPkg.put(e.pkg, e);

        List<AppEntry> newDock = new ArrayList<>();
        for (String pkg : dockPkgs) {
            AppEntry e = byPkg.get(pkg);
            if (e != null && !newDock.contains(e) && newDock.size() < cols) newDock.add(e);
        }
        savedDock = new ArrayList<>(dockPkgs);
        shownDock = new ArrayList<>();
        for (AppEntry e : newDock) shownDock.add(e.pkg);
        installedPkgs = new HashSet<>(byPkg.keySet());
        // Keep ALL launchable apps in Semua Aplikasi (even those pinned to the Home dock) so the
        // All Apps screen is always complete and never strands a single leftover app on an empty page.
        List<AppEntry> newApps = new ArrayList<>(all);
        usageScores = scores;
        sortByUsage(newApps);

        pruneTileCache(all);
        List<AppEntry> toRender = new ArrayList<>();
        for (AppEntry e : all) {
            AppEntry done = rendered.get(e.cacheKey);
            if (done != null) {
                e.tile = done.tile;
                e.glow = done.glow;
            } else {
                toRender.add(e);
            }
        }
        dock = newDock;
        apps = newApps;
        tilesDropped = false;
        applyCompactCards(!dock.isEmpty());

        stopWiggle();
        editMode = EDIT_NONE;
        replaceWith = null;
        dockRow.removeAllViews();
        dockTiles.clear();
        for (AppEntry e : dock) {
            ImageView tile = newDockTile();
            tile.setImageBitmap(e.tile);
            dockTiles.add(tile);
        }
        View band = findViewById(R.id.dockBand);
        if (dock.isEmpty()) {
            dockShown = false;
            band.setVisibility(View.INVISIBLE);
        } else {
            if (!dockShown && dockTilesReady()) {
                revealDock(firstLoad); // cached icons: no need to wait for a render
            }
        }
        updateGridChrome();
        adapter.notifyDataSetChanged();

        // Keep focus on the same app across reloads (installs, updates).
        if (focusedPkg != null) {
            int d = indexOf(dock, focusedPkg), g = indexOf(apps, focusedPkg);
            if (section == DOCK && d >= 0) dockIdx = d;
            if (section == GRID && g >= 0) gridIdx = g;
        }
        dockIdx = clamp(dockIdx, dock.size());
        gridIdx = clamp(gridIdx, apps.size());
        if (section == GRID && apps.isEmpty()) section = DOCK;
        if (section == DOCK && dock.isEmpty()) section = TOP;
        if (!appsLoaded) {
            appsLoaded = true;
            restoreFocus(); // needs the app list; first load only
        } else {
            refreshFocusLook();
        }
        if (pendingDockFocus != null) {
            int d = indexOf(dock, pendingDockFocus);
            pendingDockFocus = null;
            if (d >= 0) moveFocus(DOCK, d);
        }

        // Dock first so the home row fills in before the grid below it.
        toRender.sort((a, b) -> Boolean.compare(!dock.contains(a), !dock.contains(b)));
        int w = px(tileW), h = px(tileH);
        for (AppEntry e : toRender) {
            worker.execute(() -> {
                Bitmap drawn = TileRenderer.render(this, e, w, h);
                int color = TileRenderer.sampleGlow(drawn);
                // Hardware bitmap: the pixels live once, in GPU memory, instead of a heap copy
                // plus the GPU texture.
                Bitmap hw = drawn.copy(Bitmap.Config.HARDWARE, false);
                Bitmap bmp = hw != null ? hw : drawn;
                if (hw != null) drawn.recycle();
                main.post(() -> {
                    e.tile = bmp;
                    e.glow = color;
                    rendered.put(e.cacheKey, e);
                    onTileReady(e);
                });
            });
        }
    }

    /** Most used first (all time, every app); apps with no use stay A-Z. List.sort is stable. */
    private void sortByUsage(List<AppEntry> list) {
        UsageScores.sort(list, usageScores.allTime);
    }

    /** On every return home: re-rank the grid and refresh the card, keeping focus on the same app. */
    private void refreshUsage() {
        if (!appsLoaded) return; // the first loadApps() ranks them
        worker.execute(() -> {
            UsageScores.Scores scores = UsageScores.read(this);
            main.post(() -> applyUsage(scores));
        });
    }

    @SuppressLint("NotifyDataSetChanged") // the whole list re-sorted by the new usage
    private void applyUsage(UsageScores.Scores scores) {
        usageScores = scores;
        List<AppEntry> sorted = new ArrayList<>(apps);
        sortByUsage(sorted);
        if (!sorted.equals(apps)) {
            String focusedPkg = section == GRID ? focusedPackage() : null;
            apps = sorted;
            if (focusedPkg != null) gridIdx = Math.max(0, indexOf(apps, focusedPkg));
            adapter.notifyDataSetChanged();
            if (section == GRID) grid.post(() -> scrollGridToRow(gridIdx / cols, false));
        }
    }

    private void onTileReady(AppEntry e) {
        int d = dock.indexOf(e);
        if (d >= 0) {
            dockTiles.get(d).setImageBitmap(e.tile);
            if (d == dockIdx) setGlow(e.glow, true);
            if (!dockShown && dockTilesReady()) revealDock(true);
        }
        int g = apps.indexOf(e);
        if (g >= 0) adapter.notifyItemChanged(g, PAYLOAD_TILE);
    }

    /** True once every dock app has a drawn tile, so the band would never show an empty slot. */
    private boolean dockTilesReady() {
        if (dock.isEmpty()) return false;
        for (AppEntry e : dock) if (e.tile == null) return false;
        return true;
    }

    /**
     * Shows the dock only once its icons are ready, expanding it in. On a cold boot the first
     * frame lands before PackageManager and the tile renderer finish; reloads (installs, dock
     * edits) are already drawn, so they appear at once.
     */
    private void revealDock(boolean animate) {
        if (dock.isEmpty()) return;
        View band = findViewById(R.id.dockBand);
        band.animate().cancel();
        if (dockShown) {
            band.setVisibility(View.VISIBLE);
            return;
        }
        dockShown = true;
        band.setVisibility(View.VISIBLE);
        updateHighlight(true); // frames the dock now that its tiles have their final size
        if (!animate) {
            band.setAlpha(1f);
            band.setScaleX(1f);
            band.setScaleY(1f);
            highlight.setAlpha(1f);
            updateHero(false);
            return;
        }
        // The focus ring is drawn at the dock's final size: hide it while the tiles expand, then
        // fade it in, rather than leaving it floating over a smaller dock. Use AnimatorListener
        // rather than withEndAction so a cancelled dock animation (e.g. setHomeVisible) still
        // restores the highlight's alpha instead of leaving the ring invisible for the session.
        boolean ring = section == DOCK;
        if (ring) {
            highlight.animate().cancel();
            highlight.setAlpha(0f);
        }
        band.setAlpha(0f);
        band.setScaleX(0.78f);
        band.setScaleY(0.78f);
        band.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(dur(240))
                .setInterpolator(new DecelerateInterpolator(1.6f))
                .setListener(new android.animation.AnimatorListenerAdapter() {
                    @Override
                    public void onAnimationEnd(android.animation.Animator animation) {
                        band.animate().setListener(null);
                        band.setScaleX(1f);
                        band.setScaleY(1f);
                        if (!onGridPage(section)) band.setAlpha(1f);
                        highlight.animate().cancel();
                        highlight.animate().alpha(1f).setDuration(dur(140)).start();
                    }
                }).start();
        updateHero(true);
    }

    private static int indexOf(List<AppEntry> list, String pkg) {
        for (int i = 0; i < list.size(); i++) if (list.get(i).pkg.equals(pkg)) return i;
        return -1;
    }

    private static int clamp(int i, int size) {
        return Math.max(0, Math.min(i, size - 1));
    }

    private String focusedPackage() {
        if (section == GRID && gridIdx < apps.size()) return apps.get(gridIdx).pkg;
        if (dockIdx < dock.size()) return dock.get(dockIdx).pkg;
        return null;
    }

    private void launch(AppEntry e) {
        try {
            startActivity(e.launch);
        } catch (ActivityNotFoundException | SecurityException ex) {
            Toast.makeText(this, e.label + " tidak bisa dibuka", Toast.LENGTH_SHORT).show();
        }
    }

    // ---------------------------------------------------------------- focus

    private void restoreFocus() {
        // Never clobber an overlay (Settings, CardDetail, Quick/Inputs menu, Running apps) that
        // opened via an intent (e.g. ACTION_SETTINGS / ACTION_NET_TRAFFIC) while the first app
        // list load was still running on the background worker.
        if (section == SETTINGS || section == DETAIL || section == MENU || section == UP) {
            refreshFocusLook();
            return;
        }
        String pkg = prefs.getString("pkg", null);
        int g = indexOf(apps, pkg), d = indexOf(dock, pkg);
        if (prefs.getInt("section", DOCK) == GRID && g >= 0) {
            section = GRID;
            gridIdx = g;
            page.setTranslationY(-gridShift());
            grid.post(() -> scrollGridToRow(gridIdx / cols, false));
        } else if (!dock.isEmpty()) {
            section = DOCK;
            dockIdx = Math.max(0, d);
        } else {
            section = TOP;
        }
        refreshFocusLook();
    }

    private void saveFocus() {
        String pkg = focusedPackage();
        prefs.edit().putInt("section", section == GRID ? GRID : DOCK).putString("pkg", pkg).apply();
    }

    private int indexIn(int sec) {
        switch (sec) {
            case TOP: return topIdx;
            case DOCK: return dockIdx;
            case GRID: return gridIdx;
            case NOW: return nowIdx;
            case UP: return upIdx;
            case CARD: return cardIdx;
            case SETTINGS: return 0; // this screen keeps its own focus
            case DETAIL: return 0; // this screen keeps its own focus
            default: return menuIdx;
        }
    }

    private void moveFocus(int newSection, int newIndex) {
        int oldSection = section;
        applyLook(section, indexIn(section), false, true);
        section = newSection;
        switch (newSection) {
            case TOP: topIdx = newIndex; break;
            case DOCK: dockIdx = newIndex; break;
            case GRID: gridIdx = newIndex; break;
            case NOW: nowIdx = newIndex; break;
            case UP: upIdx = newIndex; break;
            case CARD: cardIdx = newIndex; break;
            case SETTINGS: break; // SettingsScreen keeps its own focus
            case DETAIL: break; // CardDetailScreen keeps its own focus
            default: menuIdx = newIndex; break;
        }
        applyLook(section, newIndex, true, true);
        if (highlight.getAlpha() < 1f && (section != DOCK || dockShown)) {
            highlight.animate().cancel();
            highlight.setAlpha(1f);
        }
        // Running apps sits a screen above home: the pages slide down together to show the
        // one focused.
        int oldLevel = pageLevel(oldSection), newLevel = pageLevel(newSection);
        if (oldLevel != newLevel) {
            float y = newLevel * screenH;
            page.animate().translationY(y).setDuration(dur(420)).setInterpolator(new DecelerateInterpolator(2f)).start();
            upPage.animate().translationY(y - screenH).setDuration(dur(420))
                    .setInterpolator(new DecelerateInterpolator(2f)).start();
            if ((oldLevel == 0) != (newLevel == 0)) {
                boolean homeOn = isHomeCardsOnScreen(newSection);
                setSystemVisible(homeOn);
                setSoccerVisible(homeOn);
                nowPlaying.setVisible(homeOn);
                showPeekFade(newLevel == 0);
            }
            if (newLevel == 1) up.reload();
            else if (newLevel == 0) up.resetStatus();
        }
        if (newSection == UP) up.setFocused(newIndex);
        // Settings (gear) fades in over home.
        if ((oldSection == SETTINGS) != (newSection == SETTINGS)) {
            boolean open = newSection == SETTINGS;
            page.animate().alpha(open ? 0f : 1f).setDuration(dur(220)).start(); // bell badge follows
            settingsPage.animate().cancel();
            if (open) {
                settingsPage.setAlpha(0f);
                settingsPage.setVisibility(View.VISIBLE);
                settingsPage.animate().alpha(1f).setDuration(dur(220)).withEndAction(null).start();
            } else {
                settingsScreen.hidden(); // Button Mapper works again
                settingsPage.animate().alpha(0f).setDuration(dur(180))
                        .withEndAction(() -> settingsPage.setVisibility(View.GONE)).start();
                if (wallpaperPreview != null) { // left Settings mid-preview (Home): saved one back
                    wallpaperPreview = null;
                    loadWallpaper();
                }
            }
            boolean homeOn = isHomeCardsOnScreen(newSection);
            setSystemVisible(homeOn);
            setSoccerVisible(homeOn);
            nowPlaying.setVisible(homeOn);
            showPeekFade(!open);
        }
        // The card detail (short OK on a card) fades in over home the same way.
        if ((oldSection == DETAIL) != (newSection == DETAIL)) {
            boolean open = newSection == DETAIL;
            page.animate().alpha(open ? 0f : 1f).setDuration(dur(220)).start();
            detailPage.animate().cancel();
            if (open) {
                detailPage.setAlpha(0f);
                detailPage.setVisibility(View.VISIBLE);
                detailPage.animate().alpha(1f).setDuration(dur(220)).withEndAction(null).start();
            } else {
                detailScreen.hidden();
                detailPage.animate().alpha(0f).setDuration(dur(180))
                        .withEndAction(() -> detailPage.setVisibility(View.GONE)).start();
            }
            boolean homeOn = isHomeCardsOnScreen(newSection);
            setSystemVisible(homeOn);
            setSoccerVisible(homeOn);
            nowPlaying.setVisible(homeOn);
            showPeekFade(!open);
        }
        if (onGridPage(oldSection) != onGridPage(newSection)) {
            boolean toGrid = onGridPage(newSection);
            page.animate().translationY(toGrid ? -gridShift() : 0)
                    .setDuration(dur(420)).setInterpolator(new DecelerateInterpolator(2f)).start();
            setHomeVisible(!toGrid, true);
            // Back on the home screen the peek shows the first row again.
            int scrolled = gridScroll();
            if (!toGrid && scrolled != 0) {
                gridScrollTarget = 0;
                grid.smoothScrollBy(0, -scrolled, new DecelerateInterpolator(2f));
            }
            boolean homeOn = isHomeCardsOnScreen(newSection);
            setSystemVisible(homeOn);
            setSoccerVisible(homeOn);
            nowPlaying.setVisible(homeOn);
        }
        if (newSection == GRID) scrollGridToRow(newIndex / cols, true);
        updateHero(true);
        page.invalidate();
        main.removeCallbacks(saveFocus);
        main.postDelayed(saveFocus, 1000);
    }

    /** The app grid page is showing (the grid itself, or a menu opened on a grid tile). */
    private boolean onGridPage(int sec) {
        return sec == GRID || (sec == MENU && menuReturnSection == GRID);
    }

    /** The Running apps screen is showing (home is slid away). */
    private boolean onUpPage(int sec) {
        return sec == UP || (sec == MENU && menuReturnSection == UP);
    }

    /** How many screens above home: 0 home (and grid/settings), 1 Running apps. */
    private int pageLevel(int sec) {
        return onUpPage(sec) ? 1 : 0;
    }

    /** Re-applies every focus visual without animation (after reloads / restore). */
    @SuppressLint("NotifyDataSetChanged") // every tile's focused or unfocused look
    private void refreshFocusLook() {
        for (int i = 0; i < pills.length; i++) applyLook(TOP, i, section == TOP && i == topIdx, false);
        for (int i = 0; i < dockTiles.size(); i++) applyLook(DOCK, i, section == DOCK && i == dockIdx, false);
        for (int i = 0; i < NowPlayingPanel.BUTTONS; i++) applyLook(NOW, i, section == NOW && i == nowIdx, false);
        adapter.notifyDataSetChanged();
        setHomeVisible(!onGridPage(section), false);
        if (onUpPage(section) || section == SETTINGS || section == DETAIL) findViewById(R.id.peekFade).setAlpha(0f);
        boolean homeOn = isHomeCardsOnScreen(section);
        setSystemVisible(homeOn);
        setSoccerVisible(homeOn);
        nowPlaying.setVisible(homeOn);
        updateHero(false);
        page.invalidate();
    }

    /** The clock, pills and dock fade out while the grid has the screen; the peek is dimmed on home. */
    /**
     * The peek shadow sits at the screen's bottom edge, outside the sliding page: hidden while
     * the running-apps screen or Settings is up (the grid hides it via setHomeVisible).
     */
    private void showPeekFade(boolean show) {
        if (PEEK <= 0) return;
        View fade = findViewById(R.id.peekFade);
        fade.animate().cancel();
        fade.animate().alpha(show ? 1f : 0f).setDuration(dur(show ? 320 : 220)).start();
    }

    private void updateGridChrome() {
        int n = apps.size();
        gridMeta.setText(n + " aplikasi  \u00b7  Diurutkan menurut pemakaian  \u00b7  Tahan OK untuk opsi Dock");
        if (n == 0) {
            gridFooterHint.setText("Belum ada aplikasi TV yang terpasang");
        } else if (n <= cols) {
            gridFooterHint.setText("Menampilkan semua " + n + " aplikasi aktif di TV ini  \u00b7  Tekan \u25b2 untuk kembali ke Beranda");
        } else {
            gridFooterHint.setText("");
        }
        boolean gridOn = onGridPage(section);
        boolean showFooter = gridOn && n <= cols;
        gridFooterHint.setVisibility(showFooter ? View.VISIBLE : View.GONE);
        if (!showFooter) gridFooterHint.setAlpha(0f);
    }

    private void setHomeVisible(boolean visible, boolean animate) {
        View topFade = findViewById(R.id.gridTopFade);
        topFade.animate().cancel();
        if (animate) topFade.animate().alpha(visible ? 0f : 1f).setDuration(dur(visible ? 220 : 320)).start();
        else topFade.setAlpha(visible ? 0f : 1f);

        gridHeader.animate().cancel();
        if (!visible) gridHeader.setVisibility(View.VISIBLE);
        if (animate) {
            gridHeader.animate().alpha(visible ? 0f : 1f).setDuration(dur(visible ? 180 : 300))
                    .withEndAction(visible ? () -> gridHeader.setVisibility(View.GONE) : null).start();
        } else {
            gridHeader.setAlpha(visible ? 0f : 1f);
            gridHeader.setVisibility(visible ? View.GONE : View.VISIBLE);
        }

        boolean wantFooter = !visible && appsLoaded && apps.size() <= cols;
        gridFooterHint.animate().cancel();
        if (wantFooter) gridFooterHint.setVisibility(View.VISIBLE);
        if (animate) {
            gridFooterHint.animate().alpha(wantFooter ? 1f : 0f).setDuration(dur(wantFooter ? 300 : 180))
                    .withEndAction(!wantFooter ? () -> gridFooterHint.setVisibility(View.GONE) : null).start();
        } else {
            gridFooterHint.setAlpha(wantFooter ? 1f : 0f);
            gridFooterHint.setVisibility(wantFooter ? View.VISIBLE : View.GONE);
        }

        grid.animate().cancel();
        if (animate) grid.animate().alpha(visible ? PEEK_ALPHA : 1f).setDuration(dur(visible ? 320 : 220)).start();
        else grid.setAlpha(visible ? PEEK_ALPHA : 1f);
        View dockBand = findViewById(R.id.dockBand);
        for (View v : homeViews) {
            if (v == dockBand && !dockShown) continue;
            v.animate().cancel();
            if (animate) v.animate().alpha(visible ? 1f : 0f).setDuration(dur(visible ? 320 : 220)).start();
            else v.setAlpha(visible ? 1f : 0f);
        }
    }

    private void applyLook(int sec, int idx, boolean on, boolean animate) {
        if (sec == CARD) return; // cards aren't scaled; the glass ring alone marks the focused one
        View v = null;
        TextView label = null;
        float scale = on ? TILE_SCALE : 1f;
        if (sec == TOP && idx < pills.length) {
            v = pills[idx];
            scale = on ? PILL_SCALE : 1f;
        } else if (sec == DOCK && idx < dockTiles.size()) {
            v = dockTiles.get(idx);
        } else if (sec == NOW && idx < NowPlayingPanel.BUTTONS) {
            v = nowPlaying.button(idx);
            scale = on ? NOW_SCALE : 1f;
        } else if (sec == GRID) {
            scale = on ? GRID_TILE_SCALE : 1f;
            RecyclerView.ViewHolder vh = grid.findViewHolderForAdapterPosition(idx);
            if (vh instanceof Holder) {
                v = ((Holder) vh).tile;
                label = ((Holder) vh).name;
            }
        } else if (sec == MENU && idx + menuTop < menu.getChildCount()) {
            ((TextView) menu.getChildAt(idx + menuTop)).setTextColor(on ? 0xFFFFFFFF : 0xB3FFFFFF);
            return;
        }
        if (v == null) return;
        v.animate().cancel();
        if (animate) {
            v.animate().scaleX(scale).scaleY(scale).setDuration(dur(180))
                    .setInterpolator(new DecelerateInterpolator()).start();
        } else {
            v.setScaleX(scale);
            v.setScaleY(scale);
        }
        if (label != null) {
            label.animate().cancel();
            label.setTextColor(on ? 0xFFFFFBF7 : 0xD9FFEAD6);
            float targetAlpha = on ? 1f : GRID_LABEL_IDLE_ALPHA;
            if (animate) label.animate().alpha(targetAlpha).setDuration(dur(180)).start();
            else label.setAlpha(targetAlpha);
        }
    }

    /**
     * How far the grid is scrolled, read from the first laid-out row (all rows are the same
     * height). Not tracked from onScrolled: that count drifted after data reloads (by whole rows),
     * which left a gap at the top and cut off the bottom row.
     */
    private int gridScroll() {
        if (grid.getChildCount() == 0) return 0;
        View first = grid.getChildAt(0);
        int pos = grid.getChildAdapterPosition(first);
        if (pos == RecyclerView.NO_POSITION) return 0;
        return (pos / cols) * first.getHeight() + grid.getPaddingTop() - first.getTop();
    }

    private void scrollGridToRow(int row, boolean smooth) {
        int rows = (apps.size() + cols - 1) / cols;
        int content = rows * px(rowPitch) + px(GRID_PAD_TOP + GRID_PAD_BOTTOM);
        int max = Math.max(0, content - grid.getHeight());
        // Keep one row of context above the focused row.
        int target = Math.max(0, Math.min(max, (row - 1) * px(rowPitch)));
        gridScrollTarget = target;
        int dy = target - gridScroll();
        if (dy == 0) return;
        if (smooth) grid.smoothScrollBy(0, dy, new DecelerateInterpolator(1.5f));
        else grid.scrollBy(0, dy);
    }

    private void updateHighlight(boolean snap) {
        View v = null;
        float scale = 1f, radius = px(TILE_RADIUS);
        switch (section) {
            case TOP:
                v = pills[topIdx];
                scale = PILL_SCALE;
                radius = px(15) * scale;
                break;
            case DOCK:
                // Hidden until its icons are drawn: no ring around an empty, invisible band.
                if (dockShown && dockIdx < dockTiles.size()) v = dockTiles.get(dockIdx);
                scale = TILE_SCALE;
                radius *= scale;
                break;
            case GRID:
                RecyclerView.ViewHolder vh = grid.findViewHolderForAdapterPosition(gridIdx);
                if (vh instanceof Holder) v = ((Holder) vh).tile;
                scale = GRID_TILE_SCALE;
                radius *= scale;
                break;
            case MENU:
                v = menu.getChildAt(menuIdx + menuTop);
                radius = px(12);
                break;
            case NOW:
                v = nowPlaying.button(nowIdx);
                scale = NOW_SCALE;
                radius = v.getHeight() * scale / 2f;
                break;
            case CARD: {
                List<Integer> vc = visibleCards();
                if (!vc.isEmpty()) v = cardView(vc.get(clamp(cardIdx, vc.size())));
                scale = 1f;
                radius = px(22);
                break;
            }
            case UP:
                v = up.row(upIdx);
                break;
            case SETTINGS:
                v = settingsScreen.focused();
                break;
            case DETAIL:
                v = detailScreen.focused();
                break;
        }
        // Nothing to frame while the running-apps list is empty or loading.
        if (!dockShown && section == DOCK) {
            highlight.setVisibility(View.INVISIBLE);
            return;
        }
        highlight.setVisibility((section == UP || section == SETTINGS || section == DETAIL) && v == null
                ? View.INVISIBLE : View.VISIBLE);
        if (v == null || v.getWidth() == 0) return;
        // Frame the highlight rides with: the menu (fixed), the grid (page slide + list scroll),
        // or the rest of the page (page slide).
        if (section == MENU) highlight.setFrame(0, 0);
        else if (section == UP) highlight.setFrame(3, upPage.getTranslationY());
        else if (section == SETTINGS) highlight.setFrame(4, 0);
        else if (section == DETAIL) highlight.setFrame(4, 0);
        else if (section == GRID) highlight.setFrame(2 + gridScrollTarget, page.getTranslationY() - gridScrollTarget);
        else highlight.setFrame(1, page.getTranslationY());
        highlight.getLocationInWindow(loc);
        int ox = loc[0], oy = loc[1];
        v.getLocationInWindow(loc);
        float cs = v.getScaleX();
        float cx = loc[0] - ox + v.getWidth() * cs / 2f;
        float cy = loc[1] - oy + v.getHeight() * cs / 2f;
        // Grid: where the tile will be once the scroll in progress finishes.
        if (section == GRID) cy += gridScroll() - gridScrollTarget;
        float hw = v.getWidth() * scale / 2f, hh = v.getHeight() * scale / 2f;
        highlight.moveTo(cx - hw, cy - hh, cx + hw, cy + hh, radius, snap);
    }

    private void updateHero(boolean animate) {
        boolean show = dockShown && section == DOCK && !dock.isEmpty();
        boolean wasVisible = hero.getAlpha() > 0.1f;
        if (dockIdx < dock.size()) {
            AppEntry e = dock.get(dockIdx);
            if (editMode == EDIT_MOVE) hero.setText("Pindahkan " + e.label + "  \u25c0 \u25b6   \u00b7   OK untuk menempatkan");
            else if (editMode == EDIT_REPLACE && replaceWith != null) hero.setText("Ganti aplikasi mana dengan " + replaceWith.label + "?");
            else hero.setText(e.label);
            positionHero(animate && show && wasVisible);
            setGlow(e.glow, animate);
        }
        float a = show ? 1f : 0f;
        if (animate) {
            hero.animate().alpha(a).setDuration(dur(220)).start();
            glow.animate().alpha(a).setDuration(dur(320)).start();
        } else {
            hero.setAlpha(a);
            glow.setAlpha(a);
        }
    }

    /**
     * Centers the dock label directly above the focused dock tile (clamped inside safe screen
     * margins so long names never clip at the edges); centers over the whole dock during edit mode.
     */
    private void positionHero(boolean animate) {
        if (dock.isEmpty() || dockIdx >= dock.size()) return;
        View band = findViewById(R.id.dockBand);
        int n = dock.size();
        float rowW = n * px(colW);
        float bandPadH = px(10);
        float bandW = band.getWidth() > 0 ? band.getWidth() : rowW + 2f * bandPadH;
        float bandLeft = band.getWidth() > 0 ? band.getLeft() : (screenW - bandW) / 2f;
        float anchorCenterX = (editMode == EDIT_MOVE || editMode == EDIT_REPLACE)
                ? (bandLeft + bandW / 2f)
                : (bandLeft + bandPadH + (dockIdx + 0.5f) * px(colW));
        CharSequence text = hero.getText();
        int measuredW = Math.min(px(860),
                (int) Math.ceil(hero.getPaint().measureText(text == null ? "" : text.toString()))
                        + hero.getPaddingLeft() + hero.getPaddingRight());
        int heroW = measuredW > 0 ? measuredW : hero.getWidth();
        float minX = px(40);
        float maxX = Math.max(minX, screenW - px(40) - heroW);
        float targetX = Math.max(minX, Math.min(maxX, anchorCenterX - heroW / 2f));
        float glowX = anchorCenterX - screenW / 2f;
        if (animate) {
            hero.animate().translationX(targetX).setDuration(dur(180))
                    .setInterpolator(new DecelerateInterpolator()).start();
            glow.animate().translationX(glowX).setDuration(dur(240))
                    .setInterpolator(new DecelerateInterpolator()).start();
        } else {
            hero.setTranslationX(targetX);
            glow.setTranslationX(glowX);
        }
    }

    private void setGlow(int color, boolean animate) {
        if (glowAnim != null) glowAnim.cancel();
        if (!animate) {
            applyGlow(color);
            return;
        }
        glowAnim = ValueAnimator.ofArgb(glowColor, color);
        glowAnim.setDuration(dur(350));
        glowAnim.addUpdateListener(a -> applyGlow((int) a.getAnimatedValue()));
        glowAnim.start();
    }

    private void applyGlow(int color) {
        glowColor = color;
        int rgb = color & 0x00FFFFFF;
        glowDrawable.setColors(new int[] {0x70000000 | rgb, 0x2A000000 | rgb, rgb});
    }

    // ---------------------------------------------------------------- keys

    // The launcher owns Back: it closes the menu / edit mode, and a TV has no gesture navigation
    // to register a callback with. On phones the same key still works; only the predictive-back
    // animation is skipped.
    @SuppressLint("GestureBackNavigation")
    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        int code = e.getKeyCode();
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_UP:
                if (down) onUp();
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                if (down) onDown();
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
                if (down) onSide(-1);
                return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (down) onSide(1);
                return true;
            case KeyEvent.KEYCODE_MENU:
                if (section == TOP && topIdx == PILL_SETTINGS && editMode == EDIT_NONE) {
                    if (down && e.getRepeatCount() == 0) openQuickMenu();
                    return true;
                }
                if ((section != DOCK && section != GRID && section != UP) || editMode != EDIT_NONE) {
                    return super.dispatchKeyEvent(e);
                }
                if (down && e.getRepeatCount() == 0) openAppMenu();
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
                // Hold OK on an app: its options (the release mustn't also open the app).
                if (down && e.getRepeatCount() == 1 && armedKey == code && editMode == EDIT_NONE
                        && (section == DOCK || section == GRID || section == UP)) {
                    armedKey = KeyEvent.KEYCODE_UNKNOWN;
                    openAppMenu();
                    return true;
                }
                // Hold OK on the Settings pill: quick actions (screen saver, sleep, restart, shut down).
                if (down && e.getRepeatCount() == 1 && armedKey == code && editMode == EDIT_NONE
                        && section == TOP && topIdx == PILL_SETTINGS) {
                    armedKey = KeyEvent.KEYCODE_UNKNOWN;
                    openQuickMenu();
                    return true;
                }
                // Hold OK on a home card: open that card's Settings section.
                if (down && e.getRepeatCount() == 1 && armedKey == code && editMode == EDIT_NONE
                        && section == CARD) {
                    armedKey = KeyEvent.KEYCODE_UNKNOWN;
                    openCardSettings();
                    return true;
                }
                // fall through
            case KeyEvent.KEYCODE_BACK:
            case KeyEvent.KEYCODE_ESCAPE:
                // Act on release, and only for presses that started here, so the OK/Back
                // release from an app that just closed doesn't trigger anything.
                if (down) {
                    if (e.getRepeatCount() == 0) armedKey = code;
                } else if (armedKey == code) {
                    armedKey = KeyEvent.KEYCODE_UNKNOWN;
                    if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE) onBack();
                    else onSelect();
                }
                return true;
            default:
                return super.dispatchKeyEvent(e);
        }
    }

    private void applyNavTarget(HomeFocusNav.Target t) {
        if (t != null) moveFocus(t.section, t.index);
    }

    private void onUp() {
        if (editMode != EDIT_NONE) return; // finish (OK) or cancel (Back) first
        if (section == SETTINGS) {
            settingsScreen.up();
            return;
        }
        if (section == DETAIL) {
            detailScreen.up();
            return;
        }
        switch (section) {
            case DOCK:
                applyNavTarget(HomeFocusNav.upFromBottom(dockIdx, Math.max(1, dock.size()),
                        visibleCards(), nowPlaying.isShown(), nowPlaying.focusTarget(), topIdx));
                break;
            case NOW:
                applyNavTarget(HomeFocusNav.upFromNow(visibleCards(), topIdx));
                break;
            case CARD:
                applyNavTarget(HomeFocusNav.upFromCard(cardIdx, visibleCards(),
                        nowPlaying.isShown(), nowPlaying.focusTarget(), topIdx));
                break;
            case TOP:
                moveFocus(UP, 0);
                break;
            case UP:
                if (upIdx > 0) moveFocus(UP, upIdx - 1);
                break;
            case GRID:
                if (gridIdx >= cols) moveFocus(GRID, gridIdx - cols);
                else if (!dock.isEmpty()) moveFocus(DOCK, Math.min(gridIdx, dock.size() - 1));
                else applyNavTarget(HomeFocusNav.upFromBottom(gridIdx % Math.max(1, cols), cols,
                        visibleCards(), nowPlaying.isShown(), nowPlaying.focusTarget(), topIdx));
                break;
            case MENU:
                if (menuIdx > 0) moveFocus(MENU, menuIdx - 1);
                else closeMenu();
                break;
            default:
                break;
        }
    }

    private void onDown() {
        if (editMode != EDIT_NONE) return;
        if (section == SETTINGS) {
            settingsScreen.down();
            return;
        }
        if (section == DETAIL) {
            detailScreen.down();
            return;
        }
        int n = apps.size();
        switch (section) {
            case TOP:
                applyNavTarget(HomeFocusNav.downFromTop(topIdx, visibleCards(),
                        nowPlaying.isShown(), nowPlaying.focusTarget(), dock.size(), dockIdx, n));
                break;
            case NOW:
                applyNavTarget(HomeFocusNav.downFromNow(dock.size(), dockIdx, n));
                break;
            case CARD:
                applyNavTarget(HomeFocusNav.downFromCard(cardIdx, visibleCards(),
                        nowPlaying.isShown(), nowPlaying.focusTarget(), dock.size(), dockIdx, n));
                break;
            case UP:
                if (upIdx < up.count() - 1) moveFocus(UP, upIdx + 1);
                else moveFocus(TOP, topIdx); // past the last app: back home
                break;
            case DOCK:
                if (n > 0) moveFocus(GRID, Math.min(dockIdx, Math.min(cols, n) - 1));
                break;
            case GRID:
                int next = gridIdx + cols;
                if (next < n) moveFocus(GRID, next);
                else if (gridIdx / cols < (n - 1) / cols) moveFocus(GRID, n - 1);
                break;
            case MENU:
                if (menuIdx < menuItems.size() - 1) moveFocus(MENU, menuIdx + 1);
                break;
        }
    }

    private void onSide(int dir) {
        if (section == SETTINGS) {
            if (dir < 0) settingsScreen.left();
            else settingsScreen.right();
            return;
        }
        if (section == DETAIL) {
            if (dir < 0) detailScreen.left();
            else detailScreen.right();
            return;
        }
        if (editMode == EDIT_MOVE) {
            shiftDockApp(dir);
            return;
        }
        switch (section) {
            case TOP: {
                int i = topIdx + dir;
                if (i >= 0 && i < pills.length) moveFocus(TOP, i);
                break;
            }
            case DOCK: {
                int i = dockIdx + dir;
                if (i >= 0 && i < dock.size()) moveFocus(DOCK, i);
                break;
            }
            case NOW: {
                // Skip buttons the session doesn't support (dimmed or hidden): focus must
                // only land where a press does something.
                int i = nowIdx;
                do {
                    i += dir;
                } while (i >= 0 && i < NowPlayingPanel.BUTTONS && !nowPlaying.focusable(i));
                if (i >= 0 && i < NowPlayingPanel.BUTTONS) moveFocus(NOW, i);
                else if (dir < 0) applyNavTarget(HomeFocusNav.leftFromNowEdge(visibleCards(), nowPlaying.focusTarget()));
                break;
            }
            case CARD: {
                // Cross horizontally between the left and right card columns.
                applyNavTarget(HomeFocusNav.sideFromCard(cardIdx, dir, visibleCards(),
                        nowPlaying.isShown(), nowPlaying.focusTarget()));
                break;
            }
            case GRID: {
                int col = gridIdx % cols, i = gridIdx + dir;
                if (dir < 0 ? col > 0 : col < cols - 1 && i < apps.size()) moveFocus(GRID, i);
                break;
            }
            default:
                break;
        }
    }

    private void onSelect() {
        if (editMode == EDIT_MOVE) {
            finishMove();
            return;
        }
        if (editMode == EDIT_REPLACE) {
            finishReplace();
            return;
        }
        switch (section) {
            case SETTINGS:
                settingsScreen.select();
                break;
            case DETAIL:
                detailScreen.select();
                break;
            case UP:
                int kind = up.kind(upIdx);
                if (kind == UpScreen.FOOTER) up.toggleHidden();
                else if (kind == UpScreen.HIDDEN) openUpMenu();
                else up.forceStop(upIdx);
                break;
            case TOP:
                if (topIdx == PILL_BELL) openBell();
                else if (topIdx == PILL_INPUTS) openMenu();
                else if (topIdx == PILL_WIFI) startSafely(new Intent(Settings.ACTION_WIFI_SETTINGS));
                else openSettings();
                break;
            case DOCK:
                if (dockIdx < dock.size()) launch(dock.get(dockIdx));
                break;
            case GRID:
                if (gridIdx < apps.size()) launch(apps.get(gridIdx));
                break;
            case NOW:
                nowPlaying.press(nowIdx);
                break;
            case CARD: {
                int c = currentCard();
                // The data cards open their full detail; System and Daily just refresh.
                if (c == CARD_PRAYER || c == CARD_WEATHER || c == CARD_SOCCER) openDetail(c);
                else refreshCard(c);
                break;
            }
            case MENU:
                if (menuIdx < menuItems.size()) {
                    Runnable action = menuItems.get(menuIdx).action;
                    closeMenu();
                    action.run();
                }
                break;
        }
    }

    private void onBack() {
        if (editMode == EDIT_MOVE) {
            finishMove();
            return;
        }
        if (editMode == EDIT_REPLACE) {
            editMode = EDIT_NONE;
            replaceWith = null;
            moveFocus(GRID, gridIdx); // back to the app that was going to be added
            return;
        }
        if (section == MENU) closeMenu();
        else if (section == SETTINGS) {
            if (settingsScreen.back()) moveFocus(TOP, PILL_SETTINGS);
        } else if (section == DETAIL) {
            if (detailScreen.back()) moveFocus(CARD, cardIdx);
        } else if (section == UP) moveFocus(TOP, topIdx);
        else if (section == GRID || section == NOW || section == CARD) {
            focusHomeAnchor();
        } else if (section == TOP && !dock.isEmpty()) {
            moveFocus(DOCK, dockIdx);
        }
    }

    private void focusHomeAnchor() {
        if (!dock.isEmpty()) moveFocus(DOCK, dockIdx);
        else moveFocus(TOP, topIdx);
    }

    private void cancelEditForIntent() {
        if (editMode == EDIT_MOVE) {
            finishMove();
        } else if (editMode == EDIT_REPLACE) {
            editMode = EDIT_NONE;
            replaceWith = null;
        }
        if (section == MENU) closeMenu();
    }

    private void startSafely(Intent intent) {
        try {
            startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException ex) {
            Toast.makeText(this, "Tidak tersedia di TV ini", Toast.LENGTH_SHORT).show();
        }
    }

    // ---------------------------------------------------------------- inputs

    /** Keeps the badge on the bell's top-right corner, following its zoom, page slides and fades. */
    private void placeBellBadge() {
        if (bellBadge.getVisibility() != View.VISIBLE) return;
        View bell = pills[PILL_BELL];
        if (bell.getWidth() == 0) return;
        bell.getLocationInWindow(loc);
        int bx = loc[0], by = loc[1];
        ((View) bellBadge.getParent()).getLocationInWindow(loc);
        float s = bell.getScaleX();
        // scaled bell's top-right corner (scale is about the centre)
        float right = bx - loc[0] + bell.getWidth() * (1 + s) / 2f;
        float top = by - loc[1] + bell.getHeight() * (1 - s) / 2f;
        float x = right - bellBadge.getWidth() + px(6), y = top - px(6);
        if (bellBadge.getTranslationX() != x) bellBadge.setTranslationX(x);
        if (bellBadge.getTranslationY() != y) bellBadge.setTranslationY(y);
        // The badge sits outside the home page (so the glass ring never covers it), so it fades
        // with both the top bar and the page around it (grid, Settings).
        float a = page.getAlpha() * findViewById(R.id.pills).getAlpha();
        if (bellBadge.getAlpha() != a) bellBadge.setAlpha(a);
    }

    /** Badge with the unread count; the bell turns amber while there's something new. */
    private void updateBell() {
        int n = Alerts.get().unread();
        bellBadge.setVisibility(n > 0 ? View.VISIBLE : View.GONE);
        bellBadge.setText(n > 9 ? "9+" : String.valueOf(n));
        bellBadge.post(this::placeBellBadge);
        ((ImageView) pills[PILL_BELL]).setImageTintList(android.content.res.ColorStateList.valueOf(
                n > 0 ? 0xFFFFB340 : 0xE6FFFFFF));
    }

    /** The bell's list: newest 5 alerts, OK opens one (and dismisses it), then Clear all. */
    private void openBell() {
        Alerts al = Alerts.get();
        List<Alerts.Alert> list = al.list();
        List<MenuItem> items = new ArrayList<>();
        for (int i = 0; i < Math.min(5, list.size()); i++) {
            Alerts.Alert a = list.get(i);
            int icon = a.type == Alerts.PLAY || a.type == Alerts.UPDATE ? R.drawable.ic_update
                    : a.type == Alerts.HDMI ? R.drawable.ic_input
                    : a.type == Alerts.BLUETOOTH ? R.drawable.ic_bluetooth : R.drawable.ic_ram;
            int color = a.type == Alerts.MEMORY ? 0xFFFFB340 : a.type == Alerts.PLAY ? 0xFF63A4FF : 0xFF63D489;
            String label = a.title + (a.text == null || a.text.isEmpty() ? "" : " — " + a.text) + "  ·  " + ago(a.time);
            items.add(new MenuItem(label, () -> {
                al.dismiss(a);
                if (a.action != null) startSafely(new Intent(a.action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            }, icon, color));
        }
        if (items.isEmpty()) items.add(new MenuItem("Tidak ada notifikasi", () -> { }, R.drawable.ic_bell, 0x8CFFFFFF));
        else items.add(new MenuItem("Hapus semua", al::clear));
        al.markAllSeen();
        View bell = pills[PILL_BELL];
        bell.getLocationInWindow(loc);
        int w = 420;
        showMenu(items, Math.min(loc[0], screenW - px(w + 24)), loc[1] + Math.round(bell.getHeight() * PILL_SCALE) + px(10), w);
    }

    private static String ago(long time) {
        long m = Math.max(0, System.currentTimeMillis() - time) / 60_000;
        return m < 1 ? "baru saja" : m < 60 ? m + " mnt" : m < 1440 ? (m / 60) + " jam" : (m / 1440) + " hari";
    }

    /** The Inputs pill: HDMI / AV / Live TV. */
    private void openMenu() {
        List<MenuItem> items = new ArrayList<>();
        for (TvInputs.Item in : TvInputs.load(this)) items.add(new MenuItem(in.label, () -> startSafely(in.intent)));
        if (items.isEmpty()) return;
        View pill = pills[PILL_INPUTS];
        pill.getLocationInWindow(loc);
        showMenu(items, Math.min(loc[0], screenW - px(240 + 24)), loc[1] + Math.round(pill.getHeight() * PILL_SCALE) + px(10));
    }

    /** Hold OK / Menu on a dock or grid tile: dock editing, Open and App info. */
    private void openAppMenu() {
        if (section == UP) {
            openUpMenu();
            return;
        }
        boolean inDock = section == DOCK;
        AppEntry e = inDock ? (dockIdx < dock.size() ? dock.get(dockIdx) : null)
                : (gridIdx < apps.size() ? apps.get(gridIdx) : null);
        if (e == null) return;
        List<MenuItem> items = new ArrayList<>();
        if (inDock) {
            if (dock.size() > 1) items.add(new MenuItem("Pindahkan", this::startMove));
            items.add(new MenuItem("Hapus dari dock", () -> {
                List<String> d = dockPkgs();
                d.remove(e.pkg);
                DockConfig.save(this, d);
            }));
        } else if (shownDock.contains(e.pkg)) {
            items.add(new MenuItem("Hapus dari dock", () -> {
                List<String> d = dockPkgs();
                d.remove(e.pkg);
                DockConfig.save(this, d);
            }));
        } else if (dock.size() < cols) {
            items.add(new MenuItem("Tambahkan ke dock", () -> {
                pendingDockFocus = e.pkg;
                List<String> d = dockPkgs();
                d.add(dock.size(), e.pkg); // last of the shown ones, before any hidden ones
                DockConfig.save(this, d);
            }));
        } else {
            items.add(new MenuItem("Ganti aplikasi dock…", () -> startReplace(e)));
        }
        items.add(new MenuItem("Buka " + e.label, () -> launch(e)));
        // The system's page for the app: storage, cache, permissions, force stop, disable.
        items.add(new MenuItem("Info aplikasi", () -> startSafely(
                new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", e.pkg, null))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))));

        View tile = inDock ? dockTiles.get(dockIdx) : focusedGridTile();
        int x = screenW / 2 - px(120), y = screenH / 2;
        int menuH = px(46) * items.size() + px(16);
        if (tile != null) {
            tile.getLocationInWindow(loc);
            int w = Math.round(tile.getWidth() * tile.getScaleX()), h = Math.round(tile.getHeight() * tile.getScaleY());
            x = Math.max(px(24), Math.min(screenW - px(264), loc[0] + w / 2 - px(120)));
            // Above the tile when there's room (always for the dock), else below it.
            y = loc[1] - menuH - px(14) >= px(24) ? loc[1] - menuH - px(14) : loc[1] + h + px(14);
        }
        showMenu(items, x, y);
    }

    /** Hold OK on a running app (or OK on a hidden one): hide / show it, force close, open. */
    private void openUpMenu() {
        RunningApps.App a = up.app(upIdx);
        View row = up.row(upIdx);
        if (a == null || row == null) return;
        int i = upIdx;
        List<MenuItem> items = new ArrayList<>();
        if (a.hidden) {
            items.add(new MenuItem("Tampilkan lagi di daftar", () -> up.setHidden(i, false)));
        } else {
            items.add(new MenuItem("Sembunyikan dari daftar ini", () -> up.setHidden(i, true)));
            items.add(new MenuItem("Tutup paksa", () -> up.forceStop(i)));
        }
        items.add(new MenuItem("Buka " + a.entry.label, () -> launch(a.entry)));
        // Beside the row, in the empty second column.
        row.getLocationInWindow(loc);
        int menuH = px(46) * items.size() + px(16);
        int x = Math.min(screenW - px(264), loc[0] + row.getWidth() + px(24));
        int y = Math.max(px(24), Math.min(screenH - menuH - px(24), loc[1] + row.getHeight() / 2 - menuH / 2));
        showMenu(items, x, y);
    }

    private View focusedGridTile() {
        RecyclerView.ViewHolder vh = grid.findViewHolderForAdapterPosition(gridIdx);
        return vh instanceof Holder ? ((Holder) vh).tile : null;
    }

    private void showMenu(List<MenuItem> items, int x, int y) {
        showMenu(items, x, y, 240);
    }

    private void showMenu(List<MenuItem> items, int x, int y, int widthDp) {
        showMenu(items, x, y, widthDp, null, 0);
    }

    /** {@code title}: a question above the choices (not a choice), or null; {@code focus}: the choice focused first. */
    private void showMenu(List<MenuItem> items, int x, int y, int widthDp, String title, int focus) {
        menuItems.clear();
        menuItems.addAll(items);
        // A menu opened from another menu (a submenu, a confirmation) goes back where the first one came from.
        if (section != MENU) {
            menuReturnSection = section;
            menuReturnIdx = indexIn(section);
        }
        menu.animate().cancel(); // a submenu replacing the menu: its closing fade mustn't hide this one
        menu.removeAllViews();
        menuTop = 0;
        if (title != null) {
            TextView t = new TextView(this);
            t.setText(title);
            t.setTextSize(13);
            t.setTypeface(Fonts.outfit(this, 500));
            t.setTextColor(0x8CFFFFFF);
            t.setGravity(Gravity.CENTER_VERTICAL);
            t.setPadding(px(16), 0, px(16), 0);
            menu.addView(t, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(40)));
            menuTop = 1;
        }
        for (MenuItem item : items) {
            TextView row = new TextView(this);
            row.setText(item.label);
            row.setTextSize(16);
            row.setTypeface(Fonts.outfit(this, 400));
            row.setTextColor(0xB3FFFFFF);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setSingleLine(true);
            row.setEllipsize(android.text.TextUtils.TruncateAt.END);
            row.setPadding(px(16), 0, px(16), 0);
            if (item.icon != 0) {
                Drawable d = getDrawable(item.icon).mutate();
                d.setTint(item.iconColor);
                d.setBounds(0, 0, px(20), px(20));
                row.setCompoundDrawablesRelative(d, null, null, null);
                row.setCompoundDrawablePadding(px(12));
            }
            menu.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(46)));
        }
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) menu.getLayoutParams();
        lp.width = px(widthDp);
        lp.leftMargin = x;
        lp.topMargin = y;
        menu.setLayoutParams(lp);
        menu.setVisibility(View.VISIBLE);
        menu.setAlpha(0f);
        menu.setTranslationY(-px(8));
        menu.animate().alpha(1f).translationY(0).setDuration(dur(160)).start();
        moveFocus(MENU, Math.max(0, Math.min(focus, items.size() - 1)));
    }

    /** Settings → Screen saver → Start now, and the quick actions' Start screen saver. */
    private void startScreenSaverNow() {
        Context ctx = MainActivity.this;
        android.content.ComponentName chosen = ScreenSaver.current(ctx);
        // SystemUI's "start screen saver now" (the dock shortcut) runs the chosen one, but
        // only while screen savers are on: switch them on for the start, then back off.
        boolean wasOff = !ScreenSaver.enabled(ctx);
        if (!wasOff || ScreenSaver.canSet(ctx)) {
            if (wasOff) ScreenSaver.setEnabled(ctx, true);
            if (ScreenSaver.startSystem(ctx)) {
                // Switching them off again ends a running screen saver, so that waits until the
                // preview is over and the launcher is back in front (onWindowFocusChanged).
                if (wasOff) previewStartedAt = SystemClock.uptimeMillis();
                return;
            }
            // Google TV has no such screen: SwadayaTV shows its own screen savers itself.
            if (wasOff) ScreenSaver.setEnabled(ctx, false);
        }
        Intent own = SaverActivity.intent(ctx, chosen);
        if (own != null) {
            startActivity(own);
        } else if (wasOff && !ScreenSaver.canSet(ctx)) {
            Toast.makeText(ctx, "Nyalakan penjaga layar dulu", Toast.LENGTH_SHORT).show();
        } else {
            Toast.makeText(ctx, "TV ini memulai " + ScreenSaver.label(ctx, chosen)
                    + " hanya dengan sendirinya, saat tidak dipakai", Toast.LENGTH_LONG).show();
        }
    }

    // ---------------------------------------------------------------- quick actions

    /** Hold OK (or Menu) on the Settings pill: screen saver, sleep timer, sleep, restart, shut down. */
    private void openQuickMenu() {
        List<MenuItem> items = new ArrayList<>();
        items.add(new MenuItem("Mulai penjaga layar", this::startScreenSaverNow, R.drawable.ic_screensaver, 0xB3FFFFFF));
        SleepTimer timer = SleepTimer.current();
        if (timer != null) {
            long left = timer.endsAt() - System.currentTimeMillis();
            String label = left > 0 ? "Timer tidur · " + Math.max(1, (left + 59_999) / 60_000) + " mnt lagi" : "Timer tidur";
            items.add(new MenuItem(label, () -> openSleepTimerMenu(timer), R.drawable.ic_uptime, 0xB3FFFFFF));
        }
        items.add(new MenuItem("Tidur sekarang", this::sleepNow,
                R.drawable.ic_crescent, 0xB3FFFFFF));
        items.add(new MenuItem("Nyalakan ulang…", () -> confirmPower("Nyalakan ulang TV?", "Nyalakan ulang", false, R.drawable.ic_restart),
                R.drawable.ic_restart, 0xB3FFFFFF));
        items.add(new MenuItem("Matikan…", () -> confirmPower("Matikan TV sepenuhnya?", "Matikan", true, R.drawable.ic_power),
                R.drawable.ic_power, 0xB3FFFFFF));
        showQuickMenu(items, null, 0);
    }

    private void openSleepTimerMenu(SleepTimer timer) {
        int[] minutes = {30, 60, 90, 120};
        List<MenuItem> items = new ArrayList<>();
        for (int m : minutes) items.add(new MenuItem(m + " menit lagi", () -> timer.set(m)));
        if (timer.endsAt() > 0) items.add(new MenuItem("Nonaktif", () -> timer.set(0)));
        showQuickMenu(items, "Matikan TV", 0);
    }

    /** Asks first; Cancel is focused, so a stray OK does nothing. */
    private void confirmPower(String question, String yes, boolean shutDown, int icon) {
        // Without ADB it opens the TV's own power menu, which is its own confirmation.
        if (AdbKeys.get(this).state() != AdbKeys.State.READY) {
            restartNow(shutDown);
            return;
        }
        List<MenuItem> items = new ArrayList<>();
        items.add(new MenuItem(yes, () -> restartNow(shutDown), icon, 0xFFFF8A80));
        items.add(new MenuItem("Batal", () -> { }));
        showQuickMenu(items, question, 1);
    }

    /** Under the Settings pill, its right edge on the pill's. */
    private void showQuickMenu(List<MenuItem> items, String title, int focus) {
        View pill = pills[PILL_SETTINGS];
        pill.getLocationInWindow(loc);
        int w = 260;
        int x = Math.max(px(24), Math.min(screenW - px(w + 24), loc[0] + Math.round(pill.getWidth() * PILL_SCALE) - px(w)));
        showMenu(items, x, loc[1] + Math.round(pill.getHeight() * PILL_SCALE) + px(10), w, title, focus);
    }

    /** Standby (Power: the accessibility service, else ADB). Off the main thread, after the menu closes. */
    private void sleepNow() {
        new Thread(() -> {
            SystemClock.sleep(300);
            if (!Power.sleep(this)) main.post(() -> Toast.makeText(this,
                    "Tidak bisa: nyalakan layanan aksesibilitas SwadayaTV atau debugging USB", Toast.LENGTH_LONG).show());
        }, "power").start();
    }

    /** Restart or shut down over ADB; without it, the TV's own power menu opens to choose there. */
    private void restartNow(boolean shutDown) {
        new Thread(() -> {
            SystemClock.sleep(300);
            if (Power.restart(this, shutDown) == Power.FAILED) main.post(() -> Toast.makeText(this,
                    "Tidak bisa: nyalakan debugging USB atau layanan aksesibilitas SwadayaTV", Toast.LENGTH_LONG).show());
        }, "power").start();
    }

    private void closeMenu() {
        menu.animate().alpha(0f).translationY(-px(8)).setDuration(dur(120))
                .withEndAction(() -> menu.setVisibility(View.GONE)).start();
        int sec = menuReturnSection, idx = menuReturnIdx;
        menuReturnSection = TOP;
        if (sec == GRID || sec == UP) {
            // Stay on the grid / running-apps page: switch section without the page slide.
            section = MENU;
            menuReturnSection = sec;
        }
        moveFocus(sec, idx);
        menuReturnSection = TOP;
    }

    // ---------------------------------------------------------------- settings

    /** Android's VPN approval (Net traffic → Start capture) came back. */
    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != REQUEST_VPN) return;
        if (result == RESULT_OK) startNetCapture();
        else TrafficMonitor.status = "Persetujuan VPN dibatalkan";
        settingsScreen.refreshRows();
    }

    private void startNetCapture() {
        TrafficMonitor.start(this);
        settingsScreen.refreshRows();
    }

    private void openSettings() {
        settingsScreen.open();
        moveFocus(SETTINGS, 0);
    }

    private void openSettingsAt(int cat) {
        settingsScreen.openAt(cat);
        moveFocus(SETTINGS, 0);
    }

    // ---------------------------------------------------------------- home cards

    /** Cards that can take focus right now, in reading order (left column down, then right). */
    private List<Integer> visibleCards() {
        List<Integer> out = new ArrayList<>();
        if (prayerCard != null && prayerCard.getVisibility() == View.VISIBLE) out.add(CARD_PRAYER);
        if (weatherCard != null && weatherCard.getVisibility() == View.VISIBLE) out.add(CARD_WEATHER);
        if (soccerCard != null && soccerCard.getVisibility() == View.VISIBLE) out.add(CARD_SOCCER);
        if (sysCardView != null && sysCardView.getVisibility() == View.VISIBLE && showSystem()) out.add(CARD_SYSTEM);
        if (dailyCardView != null && dailyCardView.getVisibility() == View.VISIBLE) out.add(CARD_DAILY);
        return out;
    }

    private View cardView(int card) {
        switch (card) {
            case CARD_PRAYER: return prayerCard;
            case CARD_WEATHER: return weatherCard;
            case CARD_SOCCER: return soccerCard;
            case CARD_SYSTEM: return sysCardView;
            default: return dailyCardView;
        }
    }

    /** The focused card's id, or -1 when no card is visible. */
    private int currentCard() {
        List<Integer> vc = visibleCards();
        if (vc.isEmpty()) return -1;
        return vc.get(clamp(cardIdx, vc.size()));
    }

    /** Entering the cards from the top bar: the card nearest the pills (System, else Daily, else first). */
    private int cardEntryFromTop() {
        List<Integer> vc = visibleCards();
        int i = vc.indexOf(CARD_SYSTEM);
        if (i < 0) i = vc.indexOf(CARD_DAILY);
        return i >= 0 ? i : 0;
    }

    /** Short OK on a data card: its full-screen detail (card ids match CardDetailScreen's). */
    private void openDetail(int card) {
        detailScreen.open(card);
        moveFocus(DETAIL, 0);
    }

    /** Short OK on a card: reload that card's data now, other cards untouched. */
    private void refreshCard(int card) {
        switch (card) {
            case CARD_PRAYER: prayer.refresh(); break;
            case CARD_WEATHER: weather.refresh(); break;
            case CARD_SOCCER: soccer.refresh(); break;
            case CARD_SYSTEM: system.refreshNow(); break;
            case CARD_DAILY: daily.refresh(); break;
            default: return;
        }
        Toast.makeText(this, "Memperbarui\u2026", Toast.LENGTH_SHORT).show();
    }

    /** Hold OK on a card: Settings, opened on the section that belongs to that card. */
    private void openCardSettings() {
        switch (currentCard()) {
            case CARD_PRAYER: openSettingsAt(SettingsScreen.PRAYER); break;
            case CARD_WEATHER: openSettingsAt(SettingsScreen.WEATHER); break;
            case CARD_SYSTEM: openSettingsAt(SettingsScreen.NET); break;
            case CARD_SOCCER:
            case CARD_DAILY:
                // The soccer league/team and the card switches live on the Home section.
                openSettingsAt(SettingsScreen.HOME);
                break;
            default: break;
        }
    }

    /** A setting changed (Settings page): apply it to what's on screen. */
    private final LauncherSettings.Listener settingsChanged = key -> {
        if (section == DETAIL) detailScreen.settingsChanged(key);
        switch (key) {
            case LauncherSettings.ZONE:
                prayer.setZone(LauncherSettings.zone(this));
                weather.settingsChanged(); // the weather's Auto city follows the prayer city
                if (section == SETTINGS) settingsScreen.refreshRows(); // "Auto (…)" once it's found
                break;
            case LauncherSettings.WEATHER_PLACE:
                weather.settingsChanged();
                break;
            case LauncherSettings.CLOCK:
                updateClock(); // also re-renders the prayer times
                break;
            case LauncherSettings.USER_NAME:
                updateGreeting(Calendar.getInstance());
                break;
            case LauncherSettings.SHOW_PRAYER:
            case LauncherSettings.AZAN:
            case LauncherSettings.PRAYER_REMINDER:
            case LauncherSettings.PRAYER_SUBUH_OFFSET:
                LauncherSettings.detectZone(this);
                prayer.refresh();
                applyCardSettings();
                break;
            case LauncherSettings.SHOW_SYSTEM:
            case LauncherSettings.SHOW_NOW:
            case LauncherSettings.SHOW_SOCCER:
            case LauncherSettings.SHOW_DAILY:
                applyCardSettings();
                break;
            case LauncherSettings.SOCCER_LEAGUE:
            case LauncherSettings.SOCCER_TEAM:
                if (soccer != null) soccer.load();
                break;
            case LauncherSettings.SHOW_WEATHER:
                LauncherSettings.detectZone(this);
                applyCardSettings();
                weather.settingsChanged(); // back on: show and fetch now, not at the next minute
                break;
            case LauncherSettings.WEATHER_FX:
                weather.settingsChanged();
                break;
            case LauncherSettings.LIGHT_MODE:
                applyLightMode();
                break;
            case LauncherSettings.WALL_DIM:
                applyWallpaperDim();
                break;
            case LauncherSettings.WALLPAPER:
                loadWallpaper();
                break;
            case LauncherSettings.USAGE_EXCLUDED:
            case LauncherSettings.WEEK_START:
                refreshUsage();
                break;
            case LauncherSettings.APPS_PER_ROW:
                onAppsPerRowChanged();
                break;
            default:
                break;
        }
    };

    /**
     * Shows or hides the home cards. Each column stacks what's left from the top: Weather moves
     * up when the prayer card is off; Now Playing and the Daily card (one spot, Now Playing while
     * something plays) move up when the System card is off.
     */
    private void applyCardSettings() {
        View prayerCard = findViewById(R.id.prayerPanel), weatherCard = findViewById(R.id.weatherPanel),
                soccerCard = findViewById(R.id.soccerPanel);
        boolean light = LauncherSettings.lightMode(this);
        boolean showPrayer = LauncherSettings.flag(this, LauncherSettings.SHOW_PRAYER);
        prayerCard.setVisibility(showPrayer ? View.VISIBLE : View.GONE);
        // Mode Enteng: the heavy cards are not loaded (weather fetch/render stops in
        // WeatherPanel.refresh, soccer polling in setSoccerVisible, system sampling in
        // showSystem). Prayer, Daily and Now Playing stay — music is never sacrificed.
        weatherCard.setVisibility(!light && LauncherSettings.flag(this, LauncherSettings.SHOW_WEATHER) ? View.VISIBLE : View.GONE);
        soccerCard.setVisibility(!light && LauncherSettings.flag(this, LauncherSettings.SHOW_SOCCER) ? View.VISIBLE : View.GONE);
        showDaily();
        findViewById(R.id.sysPanel).setVisibility(showSystem() ? View.VISIBLE : View.GONE);
        applyCompactCards(!dock.isEmpty());
        // A card that just got switched off mustn't keep the focus.
        if (section == CARD) {
            if (visibleCards().isEmpty()) moveFocus(!dock.isEmpty() ? DOCK : TOP, dockIdx);
            else cardIdx = clamp(cardIdx, visibleCards().size());
        }
        boolean homeOn = isHomeCardsOnScreen(section);
        setSystemVisible(homeOn);
        setSoccerVisible(homeOn);
        if (!LauncherSettings.flag(this, LauncherSettings.SHOW_NOW)) nowPlaying.disable();
        else if (live) nowPlaying.start();
        placeNowPlaying();
    }

    /** Animation length: 0 in Mode Enteng (every setDuration in this file goes through here,
     *  so transitions land instantly and end actions still fire), else as written. */
    private int dur(int ms) {
        return LauncherSettings.lightMode(this) ? 0 : ms;
    }

    /**
     * Mode Enteng on/off, applied live: animations stop (dur), heavy cards unload via
     * applyCardSettings, the wallpaper falls back to a still photo at half decode size,
     * weather effects stop. Turning it off restores everything from the saved choices —
     * nothing is overwritten.
     */
    private void applyLightMode() {
        boolean light = LauncherSettings.lightMode(this);
        if (light && weatherFx != null) weatherFx.pause();
        else if (live && weatherFx != null) weatherFx.resume();
        applyCardSettings();
        loadWallpaper();
        if (!light) weather.settingsChanged(); // fetch again now, not at the next minute
    }

    /** Small-RAM TV, never decided: offer Mode Enteng once. Declining is final; the
     *  switch stays in Settings → Beranda either way. */
    private void maybeOfferLightMode() {
        if (!LauncherSettings.lightOfferDue(this)) return;
        LauncherSettings.markLightOffered(this);
        new android.app.AlertDialog.Builder(this)
                .setTitle("Mode Enteng")
                .setMessage("RAM TV ini kecil. Mode Enteng mematikan kartu cuaca, sepak bola, "
                        + "dan sistem, efek cuaca, wallpaper video, dan animasi supaya beranda "
                        + "lebih ringan. Musik latar tetap jalan. Bisa diubah kapan saja di "
                        + "Pengaturan → Beranda.")
                .setPositiveButton("Aktifkan", (d, w) ->
                        LauncherSettings.setFlag(this, LauncherSettings.LIGHT_MODE, true))
                .setNegativeButton("Tidak usah", null)
                .show();
    }

    private boolean isHomeCardsOnScreen(int sec) {
        return !onGridPage(sec) && !onUpPage(sec) && sec != SETTINGS && sec != DETAIL;
    }

    /** The Daily card: switched on, and Now Playing isn't in its spot. */
    private void showDaily() {
        boolean on = LauncherSettings.flag(this, LauncherSettings.SHOW_DAILY) && !nowPlaying.isShown();
        findViewById(R.id.dailyPanel).setVisibility(on ? View.VISIBLE : View.GONE);
    }

    private boolean showSystem() {
        return !LauncherSettings.lightMode(this)
                && LauncherSettings.flag(this, LauncherSettings.SHOW_SYSTEM);
    }

    /** The System card only samples while it's on screen and switched on. */
    private void setSystemVisible(boolean onScreen) {
        system.setVisible(onScreen && showSystem());
    }

    /** The Soccer card only polls while Home is live, on screen, and switched on. */
    private void setSoccerVisible(boolean onScreen) {
        if (soccer != null) {
            soccer.setVisible(live && onScreen && !LauncherSettings.lightMode(this)
                    && LauncherSettings.flag(this, LauncherSettings.SHOW_SOCCER));
        }
    }

    // ---------------------------------------------------------------- dock editing

    /**
     * The dock as shown. Edits save this, so entries for apps that aren't installed or are
     * disabled (skipped on screen) are dropped instead of silently taking a slot.
     */
    /** The dock to save: what it shows, then the apps a lower "apps per row" hides (kept). */
    private List<String> dockPkgs() {
        List<String> d = new ArrayList<>();
        for (AppEntry a : dock) d.add(a.pkg);
        return DockConfig.keepHidden(d, savedDock, shownDock, installedPkgs);
    }

    private void startMove() {
        if (dockIdx >= dock.size()) return;
        editMode = EDIT_MOVE;
        startWiggle(dockTiles.get(dockIdx));
        updateHero(true);
    }

    /** Swaps the moving app with its neighbour (images swap, focus follows). */
    private void shiftDockApp(int dir) {
        int to = dockIdx + dir;
        if (to < 0 || to >= dock.size()) return;
        AppEntry a = dock.get(dockIdx), b = dock.get(to);
        dock.set(dockIdx, b);
        dock.set(to, a);
        dockTiles.get(dockIdx).setImageBitmap(b.tile);
        dockTiles.get(to).setImageBitmap(a.tile);
        stopWiggle();
        moveFocus(DOCK, to);
        startWiggle(dockTiles.get(to));
    }

    private void finishMove() {
        editMode = EDIT_NONE;
        stopWiggle();
        List<String> order = dockPkgs();
        if (dockIdx < dock.size()) pendingDockFocus = dock.get(dockIdx).pkg;
        DockConfig.save(this, order); // reloads through dockChanged
        updateHero(true);
    }

    private void startReplace(AppEntry e) {
        editMode = EDIT_REPLACE;
        replaceWith = e;
        moveFocus(DOCK, Math.min(dockIdx, dock.size() - 1));
    }

    private void finishReplace() {
        editMode = EDIT_NONE;
        AppEntry with = replaceWith;
        replaceWith = null;
        if (with != null && dockIdx < dock.size()) {
            pendingDockFocus = with.pkg;
            List<String> d = dockPkgs();
            d.set(dockIdx, with.pkg);
            DockConfig.save(this, d);
        }
        updateHero(true);
    }

    private void startWiggle(View v) {
        stopWiggle();
        if (LauncherSettings.lightMode(this)) return; // no wiggle; a 0 ms infinite repeat would spin
        wiggle = ValueAnimator.ofFloat(-1.6f, 1.6f);
        wiggle.setDuration(dur(140));
        wiggle.setRepeatCount(ValueAnimator.INFINITE);
        wiggle.setRepeatMode(ValueAnimator.REVERSE);
        wiggle.addUpdateListener(a -> v.setRotation((float) a.getAnimatedValue()));
        wiggle.start();
        wiggle.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override
            public void onAnimationCancel(android.animation.Animator animation) {
                v.setRotation(0f);
            }
        });
    }

    private void stopWiggle() {
        if (wiggle != null) {
            wiggle.cancel();
            wiggle = null;
        }
    }

    // ---------------------------------------------------------------- status

    private void updateClock() {
        Calendar c = Calendar.getInstance();
        clock.setText(DateFormat.format(LauncherSettings.use24h(this) ? "HH:mm" : "h:mm", c));
        java.time.LocalDate today = java.time.LocalDate.now();
        date.setText(DATE_FMT_ID.format(today));
        updateGreeting(c);
        updateHolidayCountdown(today);
        prayer.refresh();
        weather.refresh();
        if (daily != null) daily.refreshIfNewDay();
        // After midnight, pick up the new Bing photo of the day even if left on the home screen.
        if (!today.equals(lastWallpaperDay)) {
            lastWallpaperDay = today;
            loadWallpaper();
        }
        // "Ikut cuaca" re-picks on the minute: the fase turns here, and the weather the card
        // just refreshed (weather.refresh above) lands here too. An unchanged pick is a no-op.
        if (wallpaperPreview == null && LiveWallpapers.AUTO.equals(LauncherSettings.wallpaper(this))) {
            loadWallpaper();
        }
    }

    /** Greeting near the clock, based on the time of day. */
    private void updateGreeting(Calendar c) {
        if (greeting == null) return;
        int h = c.get(Calendar.HOUR_OF_DAY);
        String waktu;
        if (h >= 4 && h <= 10) waktu = "Selamat Pagi";
        else if (h >= 11 && h <= 14) waktu = "Selamat Siang";
        else if (h >= 15 && h <= 17) waktu = "Selamat Sore";
        else waktu = "Selamat Malam";
        String name = LauncherSettings.userName(this);
        greeting.setText(name.isEmpty() ? waktu : waktu + ", " + name);
    }

    /** Countdown to the next major Islamic holiday (pre-parsed static dates; zero per-minute parsing). */
    private void updateHolidayCountdown(java.time.LocalDate today) {
        if (holidayCountdown == null) return;
        if (today == null || today.getYear() < 2025) {
            holidayCountdown.setText("");
            holidayCountdown.setVisibility(View.GONE);
            return;
        }
        java.time.LocalDate next = null;
        String name = null;
        for (int i = 0; i < HOLIDAY_DATES.length; i++) {
            java.time.LocalDate d = HOLIDAY_DATES[i];
            if (!d.isBefore(today)) {
                if (next == null || d.isBefore(next)) { next = d; name = HOLIDAY_NAMES[i]; }
            }
        }
        if (next == null) {
            holidayCountdown.setText("");
            holidayCountdown.setVisibility(View.GONE);
            return;
        }
        holidayCountdown.setVisibility(View.VISIBLE);
        long days = java.time.temporal.ChronoUnit.DAYS.between(today, next);
        if (days == 0) holidayCountdown.setText("Selamat Hari Raya " + name);
        else holidayCountdown.setText(days + " hari menuju " + name);
    }

    private int netShown = -1;

    private int netIconShown;
    // Network callbacks fire while Android still reports the old network (e.g. onLost before the
    // active network is cleared), so look again shortly after the last one.
    private final Runnable netRecheck = this::updateNetwork;

    /** Wi-Fi pill: network name, icon and colour for connected / no internet / disconnected. */
    /** Wi-Fi button: icon and colour show connected / no internet / disconnected. */
    private void updateNetwork() {
        NetState st = NetState.read(this);
        // Auto zone not found yet (a boot can start before the network): look again once online.
        if (st.state == NetState.CONNECTED && netShown != NetState.CONNECTED
                && LauncherSettings.zoneAuto(this) && !LauncherSettings.zoneFound(this)) {
            LauncherSettings.detectZone(this);
        }
        if (st.state != netShown || st.icon() != netIconShown) { // Wi-Fi ↔ Ethernet changes the icon only
            netShown = st.state;
            netIconShown = st.icon();
            ImageView wifi = (ImageView) pills[PILL_WIFI];
            wifi.setImageResource(st.icon());
            wifi.setImageTintList(android.content.res.ColorStateList.valueOf(st.color()));
        }
        pills[PILL_WIFI].setContentDescription(st.pillLabel());
        system.refreshNetwork();
        prayer.onNetworkAvailable();
        weather.onNetworkAvailable();
        loadWallpaper(); // a built-in that couldn't download yet gets another try
    }

    /** Settings → Home screen → Wallpaper dim. */
    private void applyWallpaperDim() {
        int a = LauncherSettings.DIM_ALPHA[Math.max(0, Math.min(3, LauncherSettings.choice(this, LauncherSettings.WALL_DIM)))];
        wallpaper.setColorFilter(Color.argb(a, 0, 0, 0), PorterDuff.Mode.SRC_ATOP);
        if (videoDim != null) videoDim.setBackgroundColor(Color.argb(a, 0, 0, 0));
        weatherFx.wallpaperChanged();
    }

    /** The wallpaper chosen in Settings: a photo (below) or a live video (further below). */
    private void loadWallpaper() {
        String choice = wallpaperPreview != null ? wallpaperPreview : LauncherSettings.wallpaper(this);
        // Mode Enteng: never a video (or the daily Bing fetch) — the last still photo the
        // user chose, decoded at half size below. Their saved choice is untouched.
        if (wallpaperPreview == null && LauncherSettings.lightMode(this)
                && (LiveWallpapers.isVideo(choice) || Wallpapers.BING.equals(choice))) {
            choice = LauncherSettings.wallpaperPhoto(this);
            if (Wallpapers.BING.equals(choice)) choice = Wallpapers.DEFAULT;
        }
        if (LiveWallpapers.isVideo(choice)) {
            loadVideoWallpaper(choice);
            return;
        }
        stopVideo();
        loadPhotoWallpaper(choice);
    }

    /**
     * A photo wallpaper: a built-in photo (downloaded once, then cached), the picture pushed
     * over ADB, or none. A built-in that isn't cached yet is fetched in the background and
     * shown when it lands; until then home stays black.
     */
    private void loadPhotoWallpaper(String choice) {
        File found = Wallpapers.file(this, choice);
        // Bing "photo of the day": refresh at most once a day (and no more than once a minute
        // when it keeps failing, e.g. offline); a new day's picture then swaps in via the stamp.
        if (Wallpapers.BING.equals(choice) && Bing.due(this) && !wallpaperFetching
                && System.currentTimeMillis() - bingAttemptAt > 60_000) {
            wallpaperFetching = true;
            bingAttemptAt = System.currentTimeMillis();
            new Thread(() -> {
                boolean ok = Bing.refresh(this);
                main.post(() -> {
                    wallpaperFetching = false;
                    if (ok) loadWallpaper();
                });
            }, "bing-fetch").start();
        }
        // Previewing one that's still downloading: keep what's showing until it lands.
        if (found == null && wallpaperPreview != null && !Wallpapers.NONE.equals(choice)) return;
        if (found == null && Wallpapers.photo(choice) != null && !wallpaperFetching) {
            wallpaperFetching = true;
            new Thread(() -> {
                boolean ok = Wallpapers.fetch(this, choice);
                main.post(() -> {
                    wallpaperFetching = false;
                    if (ok) loadWallpaper();
                });
            }, "wallpaper-fetch").start();
        }
        // The light decode is a different bitmap of the same file: stamp it apart so toggling
        // Mode Enteng actually reloads instead of keeping the full-size one (or vice versa).
        long stamp = found == null ? 0 : found.getPath().hashCode() * 31L ^ found.lastModified() ^ found.length()
                ^ (LauncherSettings.lightMode(this) && wallpaperPreview == null ? 0x11E57L : 0);
        if (stamp == wallpaperStamp) return;
        wallpaperStamp = stamp;
        // Over a wallpaper the peek shadow is light; on plain black it fades to near-black.
        findViewById(R.id.peekFade).setBackgroundResource(found != null ? R.drawable.peek_fade_soft : R.drawable.peek_fade);
        if (found == null) {
            wallpaperGen++; // drop a decode still in flight
            wallpaper.setImageDrawable(null);
            wallpaper.setVisibility(View.GONE);
            weatherFx.wallpaperChanged();
            return;
        }
        File file = found;
        int gen = ++wallpaperGen; // quick scrolling through previews: only the last one is shown
        worker.execute(() -> {
            if (gen != wallpaperGen) return;
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(file.getPath(), o);
            o.inSampleSize = 1;
            // Mode Enteng decodes at half the screen: a quarter of the bitmap memory, and
            // under the dim scrim nobody can tell on a small TV.
            int wantW = LauncherSettings.lightMode(this) && wallpaperPreview == null ? screenW / 2 : screenW;
            int wantH = LauncherSettings.lightMode(this) && wallpaperPreview == null ? screenH / 2 : screenH;
            while (o.outWidth / (o.inSampleSize * 2) >= wantW && o.outHeight / (o.inSampleSize * 2) >= wantH) {
                o.inSampleSize *= 2;
            }
            o.inJustDecodeBounds = false;
            o.inPreferredConfig = Bitmap.Config.RGB_565;
            Bitmap bmp = BitmapFactory.decodeFile(file.getPath(), o);
            main.post(() -> {
                if (bmp == null || gen != wallpaperGen) return;
                wallpaper.setImageBitmap(bmp);
                // Dim it so text and tiles stay readable.
                applyWallpaperDim();
                wallpaper.setVisibility(View.VISIBLE);
            });
        });
    }

    // ---------------------------------------------------------------- live wallpaper

    /**
     * A video wallpaper: a catalogue video picked by hand, one of your own files, or "Ikut
     * cuaca" — the catalogue video whose tags match the weather on the card (BMKG's code, read
     * from the panel: no fetch of its own) and the time of day. A video that isn't cached yet
     * downloads in the background while the fallback photo shows; one that can't play gives
     * the screen back to that photo for good (this session).
     */
    private void loadVideoWallpaper(String choice) {
        LiveWallpapers.Entry entry = null;
        String identity = choice;
        List<LiveWallpapers.Entry> katalog = null;
        String kondisi = null, fase = null;
        int benih = 0;
        if (LiveWallpapers.AUTO.equals(choice)) {
            katalog = LiveWallpapers.katalogCache(this);
            if (katalog.isEmpty()) {
                fetchLiveCatalog();
                if (wallpaperPreview == null) tampilCadangan();
                return;
            }
            kondisi = LiveWallpapers.kondisiUntukKode(weather != null ? weather.kodeCuaca() : -1);
            fase = LiveWallpapers.faseUntukJam(Calendar.getInstance().get(Calendar.HOUR_OF_DAY));
            benih = (int) java.time.LocalDate.now().toEpochDay();
            entry = LiveWallpapers.pilih(katalog, kondisi, fase, benih);
            if (entry == null) return; // nothing fits: keep whatever is on screen
            identity = LiveWallpapers.AUTO + "#" + entry.id;
        } else if (LiveWallpapers.liveId(choice) != null) {
            entry = LiveWallpapers.entry(LiveWallpapers.katalogCache(this), LiveWallpapers.liveId(choice));
            if (entry == null) { // catalogue never fetched (or the video left it): learn it first
                fetchLiveCatalog();
                if (wallpaperPreview == null) tampilCadangan();
                return;
            }
        }
        File f = entry != null
                ? (LiveWallpapers.isCached(this, entry) ? LiveWallpapers.videoFile(this, entry) : null)
                : LiveWallpapers.file(this, choice);
        if (f == null) {
            if (entry != null) unduhVideo(entry, identity);
            if (wallpaperPreview == null) tampilCadangan();
            return;
        }
        if (videoGagal.contains(identity)) { // here, with the file present, it failed to play
            if (wallpaperPreview == null) tampilCadangan();
            return;
        }
        if (katalog != null) prefetchBerikutnya(katalog, kondisi, fase, benih);
        putarVideo(f, identity, entry != null ? LiveWallpapers.thumbFile(this, entry) : null);
    }

    /** The photo home falls back to while a video downloads, and when one can't play. */
    private void tampilCadangan() {
        stopVideo();
        loadPhotoWallpaper(LauncherSettings.wallpaperPhoto(this));
    }

    private void fetchLiveCatalog() {
        if (videoFetching) return;
        videoFetching = true;
        new Thread(() -> {
            LiveWallpapers.fetchCatalog(this);
            main.post(() -> {
                videoFetching = false;
                loadWallpaper();
            });
        }, "live-catalog").start();
    }

    /** Downloads a picked catalogue video, then shows it; the fallback photo stays up meanwhile. */
    private void unduhVideo(LiveWallpapers.Entry entry, String identity) {
        if (videoFetching) return;
        videoFetching = true;
        new Thread(() -> {
            boolean ok = LiveWallpapers.downloadVideo(this, entry, null);
            if (ok) LiveWallpapers.fetchThumb(this, entry);
            main.post(() -> {
                videoFetching = false;
                if (ok) {
                    videoGagal.remove(identity); // a fresh copy may well play
                    loadWallpaper();
                }
            });
        }, "live-download").start();
    }

    /**
     * Downloads the next fase's auto pick in the background (same one-download-at-a-time gate),
     * so when the fase turns the switch doesn't wait for the network.
     */
    private void prefetchBerikutnya(List<LiveWallpapers.Entry> katalog, String kondisi,
                                    String fase, int benih) {
        LiveWallpapers.Entry next = LiveWallpapers.pilih(katalog, kondisi,
                LiveWallpapers.faseBerikut(fase), benih);
        if (next == null || LiveWallpapers.isCached(this, next) || videoFetching) return;
        videoFetching = true;
        new Thread(() -> {
            LiveWallpapers.downloadVideo(this, next, null);
            main.post(() -> videoFetching = false);
        }, "live-prefetch").start();
    }

    /**
     * Puts a video under home: muted, looping, centre-cropped. The photo layer shows the
     * video's own still (or whatever photo is up) until the first frame, then the video fades
     * in over it — the same fade carries a switch between two videos.
     */
    private void putarVideo(File f, String identity, File poster) {
        if (identity.equals(videoShown) && videoPlayer != null) {
            sinkronPutar();
            return;
        }
        videoWanted = identity;
        videoWantedFile = f;
        if (poster != null && poster.isFile()) tampilPoster(poster);
        applyWallpaperDim(); // the scrim over the video follows the same setting
        videoDim.setVisibility(View.VISIBLE);
        videoView.setVisibility(View.VISIBLE);
        wallpaperStamp = -1; // coming back to a photo later must really reload it
        if (videoSurfaceReady) mulaiPlayer();
    }

    /** The video's still on the photo layer, decoded off the UI thread at sampled RGB_565. */
    private void tampilPoster(File poster) {
        String identity = videoWanted;
        int gen = ++wallpaperGen;
        worker.execute(() -> {
            if (gen != wallpaperGen || identity == null || !identity.equals(videoWanted)) return;
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(poster.getPath(), o);
            o.inSampleSize = 1;
            while (o.outWidth / (o.inSampleSize * 2) >= screenW && o.outHeight / (o.inSampleSize * 2) >= screenH) {
                o.inSampleSize *= 2;
            }
            o.inJustDecodeBounds = false;
            o.inPreferredConfig = Bitmap.Config.RGB_565;
            Bitmap bmp = BitmapFactory.decodeFile(poster.getPath(), o);
            main.post(() -> {
                if (bmp == null || gen != wallpaperGen || !identity.equals(videoWanted)) return;
                // Only show the poster while the video has not finished fading in over it.
                if (identity.equals(videoShown) && videoView.getAlpha() >= 1f) return;
                wallpaper.setImageBitmap(bmp);
                applyWallpaperDim();
                wallpaper.setVisibility(View.VISIBLE);
                findViewById(R.id.peekFade).setBackgroundResource(R.drawable.peek_fade_soft);
            });
        });
    }

    private Surface videoSurface;

    private void mulaiPlayer() {
        File f = videoWantedFile;
        String identity = videoWanted;
        if (f == null || identity == null || !videoSurfaceReady || videoView.getSurfaceTexture() == null) return;
        lepasPlayer();
        MediaPlayer mp = new MediaPlayer();
        videoPlayer = mp;
        try {
            videoSurface = new Surface(videoView.getSurfaceTexture());
            mp.setSurface(videoSurface);
            mp.setDataSource(f.getPath());
            mp.setLooping(true);
            mp.setVolume(0f, 0f); // a wallpaper never makes a sound
            mp.setOnPreparedListener(p -> {
                if (p != videoPlayer || !identity.equals(videoWanted)) return;
                videoPrepared = true;
                videoShown = identity;
                aturSkalaVideo(p);
                videoView.setAlpha(0f);
                if (live) p.start();
                videoView.animate().alpha(1f).setDuration(dur(400)).withEndAction(() -> {
                    if (identity.equals(videoShown) && identity.equals(videoWanted)) {
                        wallpaper.setVisibility(View.GONE);
                    }
                }).start();
            });
            mp.setOnVideoSizeChangedListener((p, w, h) -> aturSkalaVideo(p));
            mp.setOnErrorListener((p, what, extra) -> {
                videoGagal(identity, f);
                return true;
            });
            mp.prepareAsync();
        } catch (Exception e) {
            videoGagal(identity, f);
        }
    }

    /** Centre-crop: the video fills the screen, its overflow cut evenly on both sides. */
    private void aturSkalaVideo(MediaPlayer p) {
        int vw = p.getVideoWidth(), vh = p.getVideoHeight();
        if (vw <= 0 || vh <= 0 || screenW <= 0 || screenH <= 0) return;
        float videoAspect = (float) vw / vh, viewAspect = (float) screenW / screenH;
        Matrix m = new Matrix();
        if (videoAspect > viewAspect) {
            m.setScale(videoAspect / viewAspect, 1f, screenW / 2f, screenH / 2f);
        } else {
            m.setScale(1f, viewAspect / videoAspect, screenW / 2f, screenH / 2f);
        }
        videoView.setTransform(m);
    }

    /** A video that won't play: not retried this session; the photo takes the screen back. */
    private void videoGagal(String identity, File f) {
        videoGagal.add(identity);
        lepasPlayer();
        videoShown = null;
        videoWanted = null;
        videoWantedFile = null;
        videoView.animate().cancel();
        videoView.setVisibility(View.GONE);
        videoDim.setVisibility(View.GONE);
        // A catalogue file that can't play is corrupt: drop it, so picking it again downloads a
        // fresh copy. Your own files are never deleted.
        if (f != null && f.getPath().startsWith(LiveWallpapers.dir(this).getPath())) f.delete();
        if (wallpaperPreview == null) tampilCadangan();
    }

    /** Plays the video while home is live, pauses it the moment home isn't. */
    private void sinkronPutar() {
        if (videoPlayer == null || !videoPrepared) return;
        try {
            if (live) {
                if (!videoPlayer.isPlaying()) videoPlayer.start();
            } else if (videoPlayer.isPlaying()) {
                videoPlayer.pause();
            }
        } catch (IllegalStateException ignored) {
            // the player was released under us (surface gone): the next load starts it again
        }
    }

    private void stopVideo() {
        videoWanted = null;
        videoWantedFile = null;
        videoShown = null;
        lepasPlayer();
        if (videoView != null) {
            videoView.animate().cancel();
            videoView.setVisibility(View.GONE);
            videoDim.setVisibility(View.GONE);
        }
    }

    private void lepasPlayer() {
        if (videoPlayer != null) {
            try {
                videoPlayer.release();
            } catch (Exception ignored) {}
            videoPlayer = null;
        }
        if (videoSurface != null) {
            try {
                videoSurface.release();
            } catch (Exception ignored) {}
            videoSurface = null;
        }
        videoPrepared = false;
    }

    // ---------------------------------------------------------------- lifecycle

    @Override
    protected void onStart() {
        super.onStart();
        main.removeCallbacks(dropTiles);
        ConnectivityManager cm = getSystemService(ConnectivityManager.class);
        if (cm != null) {
            netCallback = new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(@NonNull Network network) {
                    main.post(MainActivity.this::updateNetwork);
                    main.removeCallbacks(netRecheck);
                    main.postDelayed(netRecheck, 1500);
                }

                @Override
                public void onLost(@NonNull Network network) {
                    main.post(MainActivity.this::updateNetwork);
                    main.removeCallbacks(netRecheck);
                    main.postDelayed(netRecheck, 1500);
                }

                @Override
                public void onCapabilitiesChanged(@NonNull Network network, @NonNull NetworkCapabilities caps) {
                    main.post(MainActivity.this::updateNetwork);
                }

                @Override
                public void onLinkPropertiesChanged(@NonNull Network network, @NonNull android.net.LinkProperties lp) {
                    main.post(MainActivity.this::updateNetwork);
                }
            };
            try {
                cm.registerDefaultNetworkCallback(netCallback);
            } catch (RuntimeException e) {
                netCallback = null;
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (wantInputs) {
            wantInputs = false;
            main.postDelayed(() -> {
                if (!resumed || isFinishing() || isDestroyed()) return;
                cancelEditForIntent();
                if (section == SETTINGS || section == DETAIL || section == UP || section == GRID) {
                    moveFocus(TOP, PILL_INPUTS);
                }
                openMenu();
            }, 400);
        }
        if (wantQuickMenu) {
            wantQuickMenu = false;
            main.postDelayed(() -> {
                if (!resumed || isFinishing() || isDestroyed()) return;
                cancelEditForIntent();
                if (section == SETTINGS || section == DETAIL || section == UP || section == GRID) {
                    moveFocus(TOP, PILL_SETTINGS);
                }
                openQuickMenu();
            }, 400);
        }
        if (wantSettings) {
            wantSettings = false;
            main.postDelayed(() -> {
                if (!resumed || isFinishing() || isDestroyed()) return;
                cancelEditForIntent();
                if (section == SETTINGS) return; // already open
                settingsScreen.open();
                moveFocus(SETTINGS, 0);
            }, 400);
        }
        if (wantNetTraffic) {
            wantNetTraffic = false;
            main.postDelayed(() -> {
                if (!resumed || isFinishing() || isDestroyed()) return;
                cancelEditForIntent();
                settingsScreen.openNetTraffic();
                moveFocus(SETTINGS, 0);
            }, 400);
        }
        resumed = true;
        if (section == SETTINGS) settingsScreen.onResume(); // settings may have changed while away
        hiddenSinceResume = false;
        IntentFilter tf = new IntentFilter(Intent.ACTION_TIME_TICK);
        tf.addAction(Intent.ACTION_TIME_CHANGED);
        tf.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        ContextCompat.registerReceiver(this, timeReceiver, tf, ContextCompat.RECEIVER_EXPORTED);
        updateClock();
        updateNetwork();
        loadWallpaper();
        updateLive();
        if (appsLoaded && DockConfig.stamp(this) != dockStamp) {
            tilesDropped = false;
            loadApps(); // dock.txt changed (ADB push, another writer): never edit a stale dock
        } else if (tilesDropped) {
            tilesDropped = false;
            loadApps(); // re-renders the tiles dropped by onTrimMemory
        }
        // Back from an app (e.g. after "Open app"): the dock, not the card's buttons.
        if (section == NOW) focusHomeAnchor();
        refreshUsage();
        RemoteBridge.attach(remoteKeys);
        // One-time Mode Enteng offer on a small-RAM TV, once home is actually in front.
        main.postDelayed(() -> {
            if (resumed && !isFinishing() && !isDestroyed()) maybeOfferLightMode();
        }, 1200);
    }

    /**
     * Another app has been in front for a while: drop the grid's tile images (the 5 dock tiles
     * stay, so home looks the same on return). They're re-rendered off the main thread when home
     * comes back. Run from onStop + delay: Android doesn't send this process TRIM_MEMORY_UI_HIDDEN
     * because RemoteService keeps it in the foreground-service state.
     */
    private final Runnable dropTiles = this::dropGridTiles;

    private void dropGridTiles() {
        if (resumed || !appsLoaded || tilesDropped) return;
        java.util.Set<Bitmap> free = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        for (AppEntry e : apps) {
            if (dock.contains(e) || e.tile == null) continue;
            free.add(e.tile);
            e.tile = null;
            AppEntry r = rendered.remove(e.cacheKey);
            if (r != null) r.tile = null;
        }
        // Detach the images from every grid view (on screen, off-screen mCachedViews, and the
        // recycle pool) BEFORE recycling bitmaps so no cached Holder retains a recycled Bitmap.
        for (int i = 0; i < grid.getChildCount(); i++) {
            RecyclerView.ViewHolder vh = grid.getChildViewHolder(grid.getChildAt(i));
            if (vh instanceof Holder) ((Holder) vh).tile.setImageDrawable(null);
        }
        adapter.notifyDataSetChanged();
        grid.getRecycledViewPool().clear();
        for (Bitmap b : free) b.recycle();
        tilesDropped = true;
    }

    /**
     * The system is short on memory: drop the grid tiles now instead of waiting out the onStop timer,
     * so a slow TV gets the RAM back when it actually needs it. dropGridTiles() returns at once while
     * Home is on screen (its {@code resumed} guard), so a RUNNING_LOW/CRITICAL that arrives while Home
     * is still visible — RemoteService keeps the process foreground, so these do arrive — never blanks
     * the screen the owner is looking at.
     */
    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= TRIM_MEMORY_BACKGROUND || level == TRIM_MEMORY_RUNNING_LOW
                || level == TRIM_MEMORY_RUNNING_CRITICAL) {
            main.removeCallbacks(dropTiles);
            dropGridTiles();
            if (settingsScreen != null) settingsScreen.trimMemory();
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        updateLive();
        if (hasFocus && previewStartedAt != 0) {
            main.removeCallbacks(endPreview);
            main.postDelayed(endPreview, 600);
        }
    }

    // Settings → Screen saver → Start now while screen savers were off: when they went back on
    // (0: no preview running that needs it).
    private long previewStartedAt;

    /**
     * Back in front after a preview: screen savers off again, as they were. Checked a moment
     * later and only after the preview could have run, because the launcher briefly regains focus
     * between the start shortcut closing and the screen saver appearing.
     */
    private final Runnable endPreview = () -> {
        if (previewStartedAt == 0 || !hasWindowFocus() || SystemClock.uptimeMillis() - previewStartedAt < 2_000) return;
        previewStartedAt = 0;
        ScreenSaver.setEnabled(this, false);
        settingsScreen.refreshRows();
    };

    private void updateLive() {
        boolean want = resumed && hasWindowFocus();
        if (want == live) return;
        live = want;
        if (want) {
            if (!LauncherSettings.lightMode(this)) weatherFx.resume();
            system.onResume();
            if (LauncherSettings.flag(this, LauncherSettings.SHOW_NOW)) nowPlaying.start();
        } else {
            weatherFx.pause();
            system.onPause();
            nowPlaying.stop();
        }
        setSoccerVisible(isHomeCardsOnScreen(section));
        sinkronPutar(); // the live wallpaper only moves while home is live
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (ACTION_INPUTS.equals(intent.getAction())) { // opened in onResume, once laid out
            wantInputs = true;
            return;
        }
        if (ACTION_NET_TRAFFIC.equals(intent.getAction())) {
            wantNetTraffic = true;
            return;
        }
        if (ACTION_QUICK_MENU.equals(intent.getAction())) {
            wantQuickMenu = true;
            return;
        }
        if (ACTION_SETTINGS.equals(intent.getAction())) {
            wantSettings = true;
            return;
        }
        // A Home-mapped button pressed while the launcher is in front (isHome() is true, so it's
        // resumed): go back to the dock unconditionally, the way the real Home key does.
        if (ACTION_GO_HOME.equals(intent.getAction())) {
            if (editMode != EDIT_NONE) return; // finish (OK) or cancel (Back) an edit first
            if (section == MENU) closeMenu();
            if (!dock.isEmpty()) moveFocus(DOCK, dockIdx);
            else moveFocus(TOP, topIdx);
            return;
        }
        // Home pressed while already home: close the menu and go back to the dock (or top bar if dock is empty).
        if (!hiddenSinceResume) {
            if (section == MENU) closeMenu();
            int anchor = dock.isEmpty() ? TOP : DOCK;
            if (section != anchor) focusHomeAnchor();
        }
    }

    @Override
    protected void onPause() {
        resumed = false;
        RemoteBridge.detach(remoteKeys);
        try {
            unregisterReceiver(timeReceiver);
        } catch (RuntimeException ignored) {
        }
        if (settingsScreen != null) settingsScreen.onPause();
        updateLive();
        saveFocus();
        super.onPause();
    }

    @Override
    protected void onStop() {
        hiddenSinceResume = true;
        main.postDelayed(dropTiles, 30_000);
        if (netCallback != null) {
            ConnectivityManager cm = getSystemService(ConnectivityManager.class);
            if (cm != null) {
                try {
                    cm.unregisterNetworkCallback(netCallback);
                } catch (RuntimeException ignored) {
                }
            }
            netCallback = null;
        }
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        // Nothing queued may run against a destroyed Activity: dropTiles, saveFocus, reloadApps
        // and netRecheck all touch views. onStop normally unregisters the network callback; be
        // defensive for the paths where destroy arrives without it.
        main.removeCallbacksAndMessages(null);
        stopWiggle();
        if (glowAnim != null) {
            glowAnim.cancel();
            glowAnim = null;
        }
        if (netCallback != null) {
            ConnectivityManager cm = getSystemService(ConnectivityManager.class);
            if (cm != null) {
                try {
                    cm.unregisterNetworkCallback(netCallback);
                } catch (RuntimeException ignored) {
                }
            }
            netCallback = null;
        }
        DockConfig.removeListener(dockChanged);
        LauncherSettings.removeListener(settingsChanged);
        Alerts.get().removeListener(alertsChanged);
        try {
            unregisterReceiver(packageReceiver);
        } catch (RuntimeException ignored) {
        }
        if (settingsScreen != null) settingsScreen.hidden();
        if (detailScreen != null) detailScreen.hidden();
        if (up != null) up.resetStatus();
        if (nowPlaying != null) nowPlaying.stop();
        if (system != null) system.onPause();
        if (soccer != null) soccer.stop();
        lepasPlayer();
        worker.shutdownNow();
        super.onDestroy();
    }

    // ---------------------------------------------------------------- grid adapter

    private static final class Holder extends RecyclerView.ViewHolder {
        final ImageView tile;
        final TextView name;

        Holder(View v) {
            super(v);
            tile = v.findViewById(R.id.tile);
            name = v.findViewById(R.id.name);
            tile.setClipToOutline(true);
        }
    }

    /** A grid cell at the current tile size (item_tile.xml holds the 5-per-row size). */
    private void sizeHolder(Holder h) {
        ViewGroup.LayoutParams root = h.itemView.getLayoutParams();
        if (root.height != px(rowPitch)) {
            root.height = px(rowPitch);
            h.itemView.setLayoutParams(root);
        }
        FrameLayout.LayoutParams t = (FrameLayout.LayoutParams) h.tile.getLayoutParams();
        if (t.width != px(tileW) || t.height != px(tileH)) {
            t.width = px(tileW);
            t.height = px(tileH);
            h.tile.setLayoutParams(t);
        }
        FrameLayout.LayoutParams n = (FrameLayout.LayoutParams) h.name.getLayoutParams();
        if (n.width != px(colW - 2) || n.topMargin != px(tileH + LABEL_GAP)) {
            n.width = px(colW - 2);
            n.topMargin = px(tileH + LABEL_GAP);
            h.name.setLayoutParams(n);
        }
    }

    private final class GridAdapter extends RecyclerView.Adapter<Holder> {
        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            Holder h = new Holder(LayoutInflater.from(parent.getContext()).inflate(R.layout.item_tile, parent, false));
            h.name.setTypeface(Fonts.outfit(MainActivity.this, 500));
            return h;
        }

        @Override
        public void onBindViewHolder(@NonNull Holder h, int position, @NonNull List<Object> payloads) {
            if (payloads.contains(PAYLOAD_TILE)) {
                h.tile.setImageBitmap(apps.get(position).tile);
            } else {
                onBindViewHolder(h, position);
            }
        }

        @Override
        public void onBindViewHolder(@NonNull Holder h, int position) {
            AppEntry e = apps.get(position);
            sizeHolder(h);
            h.tile.setImageBitmap(e.tile);
            h.name.setText(e.label);
            boolean on = section == GRID && position == gridIdx;
            h.tile.animate().cancel();
            h.tile.setScaleX(on ? GRID_TILE_SCALE : 1f);
            h.tile.setScaleY(on ? GRID_TILE_SCALE : 1f);
            h.name.animate().cancel();
            h.name.setTextColor(on ? 0xFFFFFBF7 : 0xD9FFEAD6);
            h.name.setAlpha(on ? 1f : GRID_LABEL_IDLE_ALPHA);
        }

        @Override
        public int getItemCount() {
            return apps.size();
        }
    }
}
