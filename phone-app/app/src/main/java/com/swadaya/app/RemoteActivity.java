package com.swadaya.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.widget.ImageView;
import android.widget.SeekBar;
import android.widget.Toast;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Remote TV ala GERUAX: D-pad + tombol lengkap lewat ADB (mode jaringan, koneksi dadb yang sama
 * seperti layar utama), tab Aplikasi buat membuka aplikasi di TV, tab Perangkat buat menyambung,
 * dan tombol suara besar — tekan, bicara, perintahnya jalan di TV ("buka Netflix", atau frasa
 * apa pun jadi pencarian YouTube, mis. "lagu Meggy Z").
 */
public class RemoteActivity extends Activity {

    /** Set by MainActivity before launching, so the remote reuses the live connection. */
    public static Tv sharedTv;

    private static final int REQ_AUDIO = 77;

    // Swadaya palette: black + orange (hitam-oranye khas SwadayaTV).
    private static final int BG = Color.rgb(10, 10, 12);
    private static final int PANEL = Color.rgb(22, 22, 26);
    private static final int PANEL_LIGHT = Color.rgb(34, 34, 40);
    private static final int STROKE = Color.rgb(54, 54, 62);
    private static final int ACCENT = Color.rgb(255, 138, 0);
    private static final int ACCENT2 = Color.rgb(255, 179, 64);
    private static final int TEXT = Color.rgb(245, 244, 242);
    private static final int MUTED = Color.rgb(168, 164, 158);
    private static final int OK_GREEN = Color.rgb(87, 199, 133);
    private static final int DANGER = Color.rgb(224, 96, 63);

    private static final int KEY_UP = 19, KEY_DOWN = 20, KEY_LEFT = 21, KEY_RIGHT = 22;
    private static final int KEY_OK = 23, KEY_BACK = 4, KEY_HOME = 3, KEY_MENU = 82;
    private static final int KEY_POWER = 26, KEY_VOL_UP = 24, KEY_VOL_DOWN = 25, KEY_MUTE = 164;
    private static final int KEY_ENTER = 66;

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Handler repeater = new Handler(Looper.getMainLooper());
    private Runnable repeatTask;

    private Tv tv;
    private boolean ownTv;
    private SpeechRecognizer recognizer;
    private boolean listening;

    private TextView statusPill, heardLine, actionLine, deviceStatus;
    private TextView infoLine, volPct;
    private SeekBar volSeek;
    private boolean volDragging;
    private EditText qInput;
    private LinearLayout scutBox;
    private TextView tabRemoteBtn, tabAppsBtn, tabDeviceBtn;
    private View panelRemote, panelApps, panelDevice;
    private Button voiceBtn, connectBtn;
    private LinearLayout appsList;
    private EditText ketikInput, devHost, devPort;
    private LinearLayout ketikRow;

    private List<String> appsCache = new ArrayList<>();
    private boolean appsLoaded;

    // ------------------------------------------------------------------ UI construction

    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private GradientDrawable roundRect(int color, float radiusDp, int strokeColor) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setColor(color);
        d.setCornerRadius(dp(radiusDp));
        if (strokeColor != 0) {
            d.setStroke(dp(1), strokeColor);
        }
        return d;
    }

    private GradientDrawable gradient(float radiusDp) {
        GradientDrawable d = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{ACCENT, ACCENT2});
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    private TextView label(String text, float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) {
            t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        }
        return t;
    }

    private Button panelButton(String text, float sp) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(sp);
        b.setTextColor(TEXT);
        b.setAllCaps(false);
        b.setBackground(roundRect(PANEL_LIGHT, 14, STROKE));
        b.setPadding(dp(4), dp(10), dp(4), dp(10));
        return b;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        if (sharedTv != null) {
            tv = sharedTv;
            ownTv = false;
        } else {
            tv = new Tv(this);
            ownTv = true;
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setPadding(dp(18), dp(16), dp(18), dp(18));
        setContentView(root);

        // Header: title + connection pill.
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        ImageView bot = new ImageView(this);
        bot.setImageResource(R.drawable.ic_android);
        LinearLayout.LayoutParams botLp = new LinearLayout.LayoutParams(dp(26), dp(26));
        botLp.rightMargin = dp(8);
        header.addView(bot, botLp);
        TextView title = label("SWADAYA REMOTE", 20, TEXT, true);
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        statusPill = label("Belum terhubung", 11, MUTED, false);
        statusPill.setBackground(roundRect(PANEL, 20, STROKE));
        statusPill.setPadding(dp(12), dp(6), dp(12), dp(6));
        header.addView(statusPill);
        root.addView(header);

        // Tab bar (Remote / Aplikasi / Perangkat), GERUAX style.
        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.setBackground(roundRect(PANEL, 22, STROKE));
        tabs.setPadding(dp(4), dp(4), dp(4), dp(4));
        LinearLayout.LayoutParams tabLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        tabRemoteBtn = tabButton("Remote");
        tabAppsBtn = tabButton("Aplikasi");
        tabDeviceBtn = tabButton("Perangkat");
        tabs.addView(tabRemoteBtn, tabLp);
        tabs.addView(tabAppsBtn, tabLp);
        tabs.addView(tabDeviceBtn, tabLp);
        LinearLayout.LayoutParams tabsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tabsLp.topMargin = dp(16);
        root.addView(tabs, tabsLp);
        tabRemoteBtn.setOnClickListener(v -> showTab(0));
        tabAppsBtn.setOnClickListener(v -> showTab(1));
        tabDeviceBtn.setOnClickListener(v -> showTab(2));

        FrameLayout content = new FrameLayout(this);
        LinearLayout.LayoutParams contentLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1);
        contentLp.topMargin = dp(14);
        root.addView(content, contentLp);

        panelRemote = buildRemotePanel();
        panelApps = buildAppsPanel();
        panelDevice = buildDevicePanel();
        content.addView(panelRemote);
        content.addView(panelApps);
        content.addView(panelDevice);
        showTab(0);

        // Seed the device fields: this screen's saved address wins, then the one from the main screen.
        String seedHost = getPreferences(MODE_PRIVATE).getString("host", "");
        int seedPort = getPreferences(MODE_PRIVATE).getInt("port", 0);
        Intent in = getIntent();
        if (seedHost.isEmpty() && in != null) {
            seedHost = in.getStringExtra("host") == null ? "" : in.getStringExtra("host");
        }
        if (seedPort == 0 && in != null) {
            try {
                seedPort = Integer.parseInt(in.getStringExtra("port"));
            } catch (Exception ignored) {
                seedPort = 5555;
            }
        }
        if (seedPort == 0) {
            seedPort = 5555;
        }
        devHost.setText(seedHost);
        devPort.setText(String.valueOf(seedPort));

        refreshStatus();
        renderShortcuts();
        ui.post(infoTask);
        if (!tv.connected() && !seedHost.isEmpty()) {
            connectDevice(seedHost, seedPort);
        }
    }

    private TextView tabButton(String text) {
        TextView t = label(text, 14, MUTED, false);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(8), dp(10), dp(8), dp(10));
        return t;
    }

    private void showTab(int which) {
        panelRemote.setVisibility(which == 0 ? View.VISIBLE : View.GONE);
        panelApps.setVisibility(which == 1 ? View.VISIBLE : View.GONE);
        panelDevice.setVisibility(which == 2 ? View.VISIBLE : View.GONE);
        styleTab(tabRemoteBtn, which == 0);
        styleTab(tabAppsBtn, which == 1);
        styleTab(tabDeviceBtn, which == 2);
        if (which == 1) {
            loadApps(false);
        }
    }

    private void styleTab(TextView t, boolean on) {
        if (on) {
            t.setBackground(roundRect(ACCENT, 18, 0));
            t.setTextColor(Color.WHITE);
        } else {
            t.setBackground(null);
            t.setTextColor(MUTED);
        }
    }

    // ------------------------------------------------------------------ Remote tab

    private View buildRemotePanel() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);

        voiceBtn = new Button(this);
        voiceBtn.setText("🎤  TEKAN & BICARA (VOICE)");
        voiceBtn.setTextSize(16);
        voiceBtn.setTextColor(Color.WHITE);
        voiceBtn.setAllCaps(false);
        voiceBtn.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        voiceBtn.setBackground(gradient(18));
        voiceBtn.setPadding(dp(12), dp(16), dp(12), dp(16));
        col.addView(voiceBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        voiceBtn.setOnClickListener(v -> startVoice());

        heardLine = label("Suara: \"—\"", 13, MUTED, false);
        heardLine.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams heardLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        heardLp.topMargin = dp(10);
        col.addView(heardLine, heardLp);

        actionLine = label("", 12, ACCENT2, false);
        actionLine.setGravity(Gravity.CENTER);
        col.addView(actionLine, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        infoLine = label("📺 —", 12, MUTED, false);
        infoLine.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams infoLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        infoLp.topMargin = dp(6);
        col.addView(infoLine, infoLp);

        // D-pad panel.
        LinearLayout pad = new LinearLayout(this);
        pad.setOrientation(LinearLayout.VERTICAL);
        pad.setBackground(roundRect(PANEL, 20, STROKE));
        pad.setPadding(dp(18), dp(16), dp(18), dp(16));
        LinearLayout.LayoutParams padLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        padLp.topMargin = dp(14);
        col.addView(pad, padLp);

        pad.addView(padRow(null, dirButton("▲", KEY_UP), null));
        pad.addView(padRow(dirButton("◀", KEY_LEFT), okButton(), dirButton("▶", KEY_RIGHT)));
        pad.addView(padRow(null, dirButton("▼", KEY_DOWN), null));

        // Button rows, GERUAX order.
        LinearLayout row1 = keyRow();
        row1.addView(smallKey("Back", KEY_BACK));
        row1.addView(smallKey("Home", KEY_HOME));
        Button ketikBtn = panelButton("Ketik", 13);
        ketikBtn.setOnClickListener(v -> {
            ketikRow.setVisibility(ketikRow.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
            if (ketikRow.getVisibility() == View.VISIBLE) {
                ketikInput.requestFocus();
            }
        });
        row1.addView(ketikBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        row1.addView(smallKey("Menu", KEY_MENU));
        row1.addView(smallKey("Power", KEY_POWER));
        col.addView(row1);

        LinearLayout row2 = keyRow();
        Button volDown = panelButton("Vol −", 13);
        bindRepeat(volDown, KEY_VOL_DOWN);
        row2.addView(volDown, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        row2.addView(smallKey("Mute", KEY_MUTE));
        Button volUp = panelButton("Vol +", 13);
        bindRepeat(volUp, KEY_VOL_UP);
        row2.addView(volUp, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        col.addView(row2);

        // Ketik row (hidden until "Ketik" is tapped).
        ketikRow = new LinearLayout(this);
        ketikRow.setOrientation(LinearLayout.HORIZONTAL);
        ketikRow.setGravity(Gravity.CENTER_VERTICAL);
        ketikRow.setVisibility(View.GONE);
        ketikInput = new EditText(this);
        ketikInput.setHint("Ketik di sini, teksnya muncul di TV");
        ketikInput.setTextColor(TEXT);
        ketikInput.setHintTextColor(MUTED);
        ketikInput.setTextSize(15);
        ketikInput.setSingleLine(true);
        ketikInput.setBackground(roundRect(PANEL, 12, STROKE));
        ketikInput.setPadding(dp(12), dp(10), dp(12), dp(10));
        ketikRow.addView(ketikInput, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Button sendBtn = panelButton("Kirim", 13);
        sendBtn.setOnClickListener(v -> sendTypedText());
        ketikRow.addView(sendBtn);
        Button enterBtn = panelButton("↵", 15);
        enterBtn.setOnClickListener(v -> sendKey(KEY_ENTER));
        ketikRow.addView(enterBtn);
        LinearLayout.LayoutParams ketikLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ketikLp.topMargin = dp(10);
        col.addView(ketikRow, ketikLp);

        // Volume slider (Remote+).
        TextView volLabel = label("VOLUME", 11, MUTED, true);
        LinearLayout.LayoutParams volLabelLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        volLabelLp.topMargin = dp(16);
        col.addView(volLabel, volLabelLp);
        LinearLayout volRow = new LinearLayout(this);
        volRow.setOrientation(LinearLayout.HORIZONTAL);
        volRow.setGravity(Gravity.CENTER_VERTICAL);
        volRow.setBackground(roundRect(PANEL, 14, STROKE));
        volRow.setPadding(dp(12), dp(4), dp(12), dp(4));
        volSeek = new SeekBar(this);
        volSeek.setMax(100);
        volSeek.setProgressTintList(ColorStateList.valueOf(ACCENT));
        volSeek.setThumbTintList(ColorStateList.valueOf(ACCENT2));
        volRow.addView(volSeek, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        volPct = label("—", 13, ACCENT, true);
        volRow.addView(volPct);
        LinearLayout.LayoutParams volRowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        volRowLp.topMargin = dp(6);
        col.addView(volRow, volRowLp);
        volSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                if (fromUser && sb.getMax() > 0) {
                    volPct.setText(Math.round(100f * progress / sb.getMax()) + "%");
                }
            }
            @Override public void onStartTrackingTouch(SeekBar sb) { volDragging = true; }
            @Override public void onStopTrackingTouch(SeekBar sb) {
                volDragging = false;
                final int v = sb.getProgress();
                io.execute(() -> { try { tv.volumeSet(v); } catch (Exception ignored) {} });
            }
        });

        // Inline type / YouTube search row (Remote+).
        LinearLayout qRow = new LinearLayout(this);
        qRow.setOrientation(LinearLayout.HORIZONTAL);
        qRow.setGravity(Gravity.CENTER_VERTICAL);
        qInput = new EditText(this);
        qInput.setHint("Ketik atau cari di YouTube…");
        qInput.setTextColor(TEXT);
        qInput.setHintTextColor(MUTED);
        qInput.setTextSize(14);
        qInput.setSingleLine(true);
        qInput.setBackground(roundRect(PANEL, 12, STROKE));
        qInput.setPadding(dp(12), dp(10), dp(12), dp(10));
        qRow.addView(qInput, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Button qType = panelButton("Ketik", 13);
        qType.setOnClickListener(v -> sendQuickText());
        qRow.addView(qType);
        Button qYt = panelButton("YouTube", 13);
        qYt.setTextColor(Color.rgb(255, 120, 120));
        qYt.setOnClickListener(v -> sendQuickYoutube());
        qRow.addView(qYt);
        LinearLayout.LayoutParams qLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        qLp.topMargin = dp(12);
        col.addView(qRow, qLp);

        // Custom app shortcuts, up to 6 (Remote+).
        LinearLayout scutHead = new LinearLayout(this);
        scutHead.setOrientation(LinearLayout.HORIZONTAL);
        scutHead.setGravity(Gravity.CENTER_VERTICAL);
        TextView scutTitle = label("JALAN PINTAS", 11, MUTED, true);
        scutHead.addView(scutTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Button scutEdit = panelButton("Ubah", 12);
        scutEdit.setTextColor(ACCENT);
        scutEdit.setOnClickListener(v -> editShortcuts());
        scutHead.addView(scutEdit);
        LinearLayout.LayoutParams scutHeadLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        scutHeadLp.topMargin = dp(16);
        col.addView(scutHead, scutHeadLp);
        scutBox = new LinearLayout(this);
        scutBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams scutBoxLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        scutBoxLp.topMargin = dp(6);
        col.addView(scutBox, scutBoxLp);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(col);
        return scroll;
    }

    private LinearLayout padRow(View left, View center, View right) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        row.addView(padCell(left), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        row.addView(padCell(center), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        row.addView(padCell(right), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        return row;
    }

    /** A weight-1 cell that centers the button inside it, keeping the button's own size. */
    private FrameLayout padCell(View child) {
        FrameLayout cell = new FrameLayout(this);
        if (child != null) {
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.gravity = Gravity.CENTER;
            cell.addView(child, lp);
        }
        return cell;
    }

    private Button dirButton(String arrow, int keyCode) {
        Button b = panelButton(arrow, 20);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(64), dp(64));
        lp.gravity = Gravity.CENTER;
        b.setLayoutParams(lp);
        bindRepeat(b, keyCode);
        return b;
    }

    private Button okButton() {
        Button b = new Button(this);
        b.setText("OK");
        b.setTextSize(17);
        b.setTextColor(Color.WHITE);
        b.setAllCaps(false);
        b.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColors(new int[]{ACCENT2, Color.rgb(242, 92, 0)});
        b.setBackground(circle);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(78), dp(78));
        lp.gravity = Gravity.CENTER;
        b.setLayoutParams(lp);
        b.setOnClickListener(v -> sendKey(KEY_OK));
        return b;
    }

    private LinearLayout keyRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        row.setLayoutParams(lp);
        return row;
    }

    private Button smallKey(String text, int keyCode) {
        Button b = panelButton(text, 13);
        b.setOnClickListener(v -> sendKey(keyCode));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        b.setLayoutParams(lp);
        return b;
    }

    // ------------------------------------------------------------------ Apps tab

    private View buildAppsPanel() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        Button reload = panelButton("Muat ulang daftar aplikasi", 13);
        reload.setOnClickListener(v -> loadApps(true));
        col.addView(reload, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        appsList = new LinearLayout(this);
        appsList.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams listLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        listLp.topMargin = dp(10);
        col.addView(appsList, listLp);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(col);
        return scroll;
    }

    private void loadApps(boolean force) {
        if (appsLoaded && !force) {
            renderApps();
            return;
        }
        if (!tv.connected()) {
            feedback("Sambungkan ke TV dulu di tab Perangkat.");
            return;
        }
        feedback("Membaca daftar aplikasi di TV…");
        io.execute(() -> {
            try {
                List<String> pkgs = tv.launcherPackages();
                Collections.sort(pkgs, (a, b) -> friendlyName(a).compareToIgnoreCase(friendlyName(b)));
                ui.post(() -> {
                    appsCache = pkgs;
                    appsLoaded = true;
                    renderApps();
                    feedback(pkgs.size() + " aplikasi di TV.");
                });
            } catch (Exception e) {
                ui.post(() -> feedback("Gagal membaca aplikasi: " + msg(e)));
            }
        });
    }

    private void renderApps() {
        renderShortcuts();
        appsList.removeAllViews();
        for (String pkg : appsCache) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setBackground(roundRect(PANEL, 12, STROKE));
            row.setPadding(dp(14), dp(10), dp(14), dp(10));
            TextView name = label(friendlyName(pkg), 16, TEXT, false);
            TextView sub = label(pkg, 11, MUTED, false);
            row.addView(name);
            row.addView(sub);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(8);
            row.setLayoutParams(lp);
            row.setOnClickListener(v -> {
                feedback("Membuka " + friendlyName(pkg) + "…");
                io.execute(() -> {
                    try {
                        tv.launch(pkg);
                        ui.post(() -> feedback(friendlyName(pkg) + " dibuka di TV."));
                    } catch (Exception e) {
                        ui.post(() -> feedback("Gagal membuka: " + msg(e)));
                    }
                });
            });
            appsList.addView(row);
        }
    }

    // ------------------------------------------------------------------ Device tab

    private View buildDevicePanel() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setBackground(roundRect(PANEL, 16, STROKE));
        col.setPadding(dp(16), dp(16), dp(16), dp(16));

        col.addView(label("PERANGKAT TV (ADB WIFI :5555)", 13, ACCENT, true));
        deviceStatus = label("Status: Belum terhubung", 15, TEXT, false);
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stLp.topMargin = dp(10);
        col.addView(deviceStatus, stLp);

        TextView ipLabel = label("IP ADB TV", 12, MUTED, false);
        LinearLayout.LayoutParams ipLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ipLp.topMargin = dp(16);
        col.addView(ipLabel, ipLp);
        devHost = deviceInput("192.168.100.8");
        col.addView(devHost);
        TextView portLabel = label("Port ADB", 12, MUTED, false);
        LinearLayout.LayoutParams portLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        portLp.topMargin = dp(16);
        col.addView(portLabel, portLp);
        devPort = deviceInput("5555");
        devPort.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        col.addView(devPort);

        connectBtn = new Button(this);
        connectBtn.setText("Simpan IP & Hubungkan");
        connectBtn.setTextSize(15);
        connectBtn.setTextColor(Color.rgb(20, 16, 40));
        connectBtn.setAllCaps(false);
        connectBtn.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        connectBtn.setBackground(gradient(14));
        connectBtn.setPadding(dp(12), dp(14), dp(12), dp(14));
        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        btnLp.topMargin = dp(18);
        col.addView(connectBtn, btnLp);
        connectBtn.setOnClickListener(v -> {
            String h = devHost.getText().toString().trim();
            int p = 5555;
            try {
                p = Integer.parseInt(devPort.getText().toString().trim());
            } catch (Exception ignored) {
            }
            if (h.isEmpty()) {
                feedback("Isi IP TV dulu.");
                return;
            }
            connectDevice(h, p);
        });

        TextView note = label("Catatan: Pastikan HP dan TV terhubung di WiFi yang sama. "
                + "Saat pertama kali menghubungkan, jika muncul pop-up 'Izinkan debugging USB?' "
                + "di TV, centang 'Selalu izinkan' lalu tekan OK.", 12, MUTED, false);
        LinearLayout.LayoutParams noteLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        noteLp.topMargin = dp(16);
        col.addView(note, noteLp);

        ScrollView scroll = new ScrollView(this);
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.addView(col);
        scroll.addView(wrap);
        return scroll;
    }

    private EditText deviceInput(String hint) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setTextColor(TEXT);
        e.setHintTextColor(MUTED);
        e.setTextSize(17);
        e.setSingleLine(true);
        e.setBackground(roundRect(Color.rgb(10, 8, 22), 12, STROKE));
        e.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(6);
        e.setLayoutParams(lp);
        return e;
    }

    private void connectDevice(String host, int port) {
        feedback("Menyambungkan ke " + host + ":" + port + "…");
        connectBtn.setEnabled(false);
        io.execute(() -> {
            try {
                if (tv == null) {
                    tv = new Tv(RemoteActivity.this);
                    ownTv = true;
                }
                tv.connect(host, port);
                getPreferences(MODE_PRIVATE).edit().putString("host", host).putInt("port", port).apply();
                ui.post(() -> {
                    connectBtn.setEnabled(true);
                    refreshStatus();
                    feedback("Terhubung ke " + tv.model + ".");
                });
            } catch (Exception e) {
                ui.post(() -> {
                    connectBtn.setEnabled(true);
                    refreshStatus();
                    feedback("Gagal menyambung: " + msg(e));
                });
            }
        });
    }

    // ------------------------------------------------------------------ Sending keys & text

    private void sendKey(int keyCode) {
        if (tv == null || !tv.connected()) {
            feedback("Belum tersambung — sambungkan dulu di tab Perangkat.");
            showTab(2);
            return;
        }
        io.execute(() -> {
            try {
                tv.key(keyCode);
            } catch (Exception e) {
                ui.post(() -> feedback("Gagal kirim tombol: " + msg(e)));
            }
        });
    }

    /** Tap sends once; holding repeats (D-pad directions and volume). */
    private void bindRepeat(View v, int keyCode) {
        v.setOnTouchListener((view, ev) -> {
            switch (ev.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    sendKey(keyCode);
                    stopRepeat();
                    repeatTask = new Runnable() {
                        @Override
                        public void run() {
                            sendKey(keyCode);
                            repeater.postDelayed(this, 150);
                        }
                    };
                    repeater.postDelayed(repeatTask, 450);
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    stopRepeat();
                    return true;
                default:
                    return false;
            }
        });
    }

    private void stopRepeat() {
        if (repeatTask != null) {
            repeater.removeCallbacks(repeatTask);
            repeatTask = null;
        }
    }

    private void sendTypedText() {
        String t = ketikInput.getText().toString();
        if (t.isEmpty()) {
            return;
        }
        if (tv == null || !tv.connected()) {
            feedback("Belum tersambung — sambungkan dulu di tab Perangkat.");
            showTab(2);
            return;
        }
        io.execute(() -> {
            try {
                tv.inputText(t);
                ui.post(() -> {
                    ketikInput.setText("");
                    feedback("Teks terkirim ke TV.");
                });
            } catch (Exception e) {
                ui.post(() -> feedback("Gagal kirim teks: " + msg(e)));
            }
        });
    }

    // ------------------------------------------------------------------ Voice

    private void startVoice() {
        if (tv == null || !tv.connected()) {
            feedback("Sambungkan ke TV dulu di tab Perangkat.");
            showTab(2);
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_AUDIO);
            return;
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            feedback("Pengenalan suara tidak tersedia di HP ini.");
            return;
        }
        if (recognizer == null) {
            recognizer = SpeechRecognizer.createSpeechRecognizer(this);
            recognizer.setRecognitionListener(new RecognitionListener() {
                @Override
                public void onReadyForSpeech(Bundle params) {
                    voiceBtn.setText("🎤  MENDENGARKAN… BICARA SEKARANG");
                }

                @Override
                public void onBeginningOfSpeech() {
                }

                @Override
                public void onRmsChanged(float rmsdB) {
                }

                @Override
                public void onBufferReceived(byte[] buffer) {
                }

                @Override
                public void onEndOfSpeech() {
                    resetVoiceBtn();
                }

                @Override
                public void onError(int error) {
                    resetVoiceBtn();
                    listening = false;
                    feedback(error == SpeechRecognizer.ERROR_NO_MATCH
                            || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                            ? "Tidak terdengar jelas — coba lagi."
                            : "Suara gagal (kode " + error + ") — coba lagi.");
                }

                @Override
                public void onResults(Bundle results) {
                    resetVoiceBtn();
                    listening = false;
                    ArrayList<String> all = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    if (all != null && !all.isEmpty()) {
                        executeVoice(all.get(0));
                    } else {
                        feedback("Tidak terdengar jelas — coba lagi.");
                    }
                }

                @Override
                public void onPartialResults(Bundle partialResults) {
                    ArrayList<String> all = partialResults.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    if (all != null && !all.isEmpty()) {
                        heardLine.setText("Suara: \"" + all.get(0) + "…\"");
                    }
                }

                @Override
                public void onEvent(int eventType, Bundle params) {
                }
            });
        }
        if (listening) {
            recognizer.stopListening();
            listening = false;
            resetVoiceBtn();
            return;
        }
        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "id-ID");
        intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
        intent.putExtra(RecognizerIntent.EXTRA_PROMPT, "Bicara sekarang…");
        listening = true;
        recognizer.startListening(intent);
    }

    private void resetVoiceBtn() {
        voiceBtn.setText("🎤  TEKAN & BICARA (VOICE)");
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_AUDIO) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                startVoice();
            } else {
                feedback("Izin mikrofon ditolak — suara butuh izin itu.");
            }
        }
    }

    /**
     * Runs one spoken phrase on the TV: "buka &lt;app&gt;" opens that app, a bare "beranda"/"kembali"
     * presses that key, and anything else becomes a YouTube search — so "lagu Meggy Z" just works.
     */
    private void executeVoice(String raw) {
        final String phrase = raw == null ? "" : raw.trim();
        if (phrase.isEmpty()) {
            return;
        }
        heardLine.setText("Suara: \"" + phrase + "\"");
        final String low = phrase.toLowerCase(Locale.ROOT);
        io.execute(() -> {
            try {
                if (low.equals("beranda") || low.equals("home")) {
                    tv.key(KEY_HOME);
                    done("Perintah suara: Beranda.");
                } else if (low.equals("kembali") || low.equals("back")) {
                    tv.key(KEY_BACK);
                    done("Perintah suara: Kembali.");
                } else if (low.startsWith("buka ")) {
                    String target = low.substring("buka ".length()).trim();
                    String pkg = findApp(target);
                    if (pkg == null) {
                        done("Aplikasi \"" + target + "\" tidak ketemu di TV.");
                    } else {
                        tv.launch(pkg);
                        done("Membuka " + friendlyName(pkg) + " di TV.");
                    }
                } else {
                    String q = phrase;
                    for (String prefix : new String[]{"cari ", "putar ", "mainkan ", "dengarkan ", "nyanyikan "}) {
                        if (low.startsWith(prefix)) {
                            q = phrase.substring(prefix.length());
                            break;
                        }
                    }
                    tv.youtubeSearch(q);
                    done("Mencari di YouTube: \"" + q + "\"");
                }
            } catch (Exception e) {
                done("Gagal: " + msg(e));
            }
        });
    }

    /** Finds a launcher package for a spoken app name; loads the list on this io thread if needed. */
    private String findApp(String target) throws IOException {
        if (!appsLoaded) {
            List<String> pkgs = tv.launcherPackages();
            Collections.sort(pkgs, (a, b) -> friendlyName(a).compareToIgnoreCase(friendlyName(b)));
            appsCache = pkgs;
            appsLoaded = true;
            ui.post(this::renderApps);
        }
        String want = normalize(target);
        String best = null;
        for (String pkg : appsCache) {
            if (normalize(friendlyName(pkg)).equals(want) || normalize(pkg).endsWith(want)) {
                return pkg;
            }
            if (best == null && normalize(friendlyName(pkg)).contains(want)) {
                best = pkg;
            }
        }
        return best;
    }

    private static String normalize(String s) {
        return s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    static String friendlyName(String pkg) {
        switch (pkg) {
            case "com.swadaya.tv":
                return "SwadayaTV";
            case "io.gh.reisxd.tizentube.cobalt":
            case "com.google.android.youtube.tv":
                return "YouTube TV";
            case "com.google.android.youtube":
                return "YouTube";
            case "com.netflix.mediaclient":
                return "Netflix";
            case "com.disney.disneyplus":
                return "Disney+";
            case "com.spotify.tv.android":
            case "com.spotify.music":
                return "Spotify";
            case "org.xbmc.kodi":
                return "Kodi";
            case "com.apple.android.music":
                return "Apple Music";
            case "com.google.android.videos":
                return "Google TV";
            default:
                break;
        }
        String[] parts = pkg.split("\\.");
        for (int i = parts.length - 1; i >= 0; i--) {
            String s = parts[i];
            if (s.length() < 2 || s.equals("android") || s.equals("tv") || s.equals("app")
                    || s.equals("mediaclient") || s.equals("mobile") || s.equals("client")) {
                continue;
            }
            return Character.toUpperCase(s.charAt(0)) + s.substring(1);
        }
        return pkg;
    }

    // ------------------------------------------------------------------ Helpers

    // ------------------------------------------------------------ Remote+ helpers

    private final Runnable infoTask = new Runnable() {
        @Override public void run() {
            refreshInfo();
            ui.postDelayed(this, 5000);
        }
    };

    private void refreshInfo() {
        if (infoLine == null) return;
        if (tv == null || !tv.connected()) {
            infoLine.setText("📺 TV belum terhubung");
            return;
        }
        io.execute(() -> {
            String fg = "";
            int[] vol = null;
            try { fg = tv.foregroundPackage(); } catch (Exception ignored) {}
            try { vol = tv.volume(); } catch (Exception ignored) {}
            final String f = fg;
            final int[] v = vol;
            ui.post(() -> {
                if (infoLine == null) return;
                String clock = new java.text.SimpleDateFormat("HH:mm", Locale.getDefault())
                        .format(new java.util.Date());
                String name = (f == null || f.isEmpty()) ? "TV menyala"
                        : f.equals("com.swadaya.tv") ? "Layar Beranda" : friendlyName(f);
                StringBuilder sb = new StringBuilder("📺 ").append(name);
                if (v != null && v[1] > 0) {
                    sb.append(" • 🔊 ").append(Math.round(100f * v[0] / v[1])).append("%");
                }
                sb.append(" • 🕘 ").append(clock);
                infoLine.setText(sb.toString());
                if (v != null && v[1] > 0 && volSeek != null && !volDragging) {
                    volSeek.setMax(v[1]);
                    volSeek.setProgress(v[0]);
                    volPct.setText(Math.round(100f * v[0] / v[1]) + "%");
                }
            });
        });
    }

    private void sendQuickText() {
        final String t = qInput.getText().toString().trim();
        if (t.isEmpty()) return;
        io.execute(() -> {
            try {
                tv.inputText(t);
                ui.post(() -> { qInput.setText(""); feedback("Terkirim ke TV"); });
            } catch (IOException e) {
                ui.post(() -> feedback("Gagal: " + e.getMessage()));
            }
        });
    }

    private void sendQuickYoutube() {
        final String t = qInput.getText().toString().trim();
        if (t.isEmpty()) return;
        io.execute(() -> {
            try {
                tv.youtubeSearch(t);
                ui.post(() -> { qInput.setText(""); feedback("Mencari di YouTube: " + t); });
            } catch (IOException e) {
                ui.post(() -> feedback("Gagal: " + e.getMessage()));
            }
        });
    }

    private List<String> shortcutPkgs() {
        String saved = getPreferences(MODE_PRIVATE).getString("scuts", "");
        List<String> out = new ArrayList<>();
        if (saved != null && !saved.isEmpty()) {
            for (String p : saved.split(",")) {
                if (!p.trim().isEmpty()) out.add(p.trim());
            }
        }
        return out;
    }

    private void saveShortcuts(List<String> pkgs) {
        StringBuilder sb = new StringBuilder();
        for (String p : pkgs) {
            if (sb.length() > 0) sb.append(',');
            sb.append(p);
        }
        getPreferences(MODE_PRIVATE).edit().putString("scuts", sb.toString()).apply();
    }

    private void renderShortcuts() {
        if (scutBox == null) return;
        scutBox.removeAllViews();
        List<String> pkgs = shortcutPkgs();
        if (pkgs.isEmpty()) {
            TextView hint = label("Belum ada jalan pintas. Tap Ubah buat milih sampai 6 aplikasi favoritmu.", 12, MUTED, false);
            scutBox.addView(hint);
            return;
        }
        LinearLayout row = null;
        for (int i = 0; i < pkgs.size(); i++) {
            if (i % 3 == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (i > 0) rlp.topMargin = dp(8);
                scutBox.addView(row, rlp);
            }
            final String pkg = pkgs.get(i);
            Button b = panelButton(friendlyName(pkg), 12);
            b.setOnClickListener(v -> io.execute(() -> {
                try {
                    tv.launch(pkg);
                    ui.post(() -> feedback("Membuka " + friendlyName(pkg) + "…"));
                } catch (IOException e) {
                    ui.post(() -> feedback("Gagal: " + e.getMessage()));
                }
            }));
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            blp.rightMargin = dp(8);
            row.addView(b, blp);
        }
    }

    private void editShortcuts() {
        if (appsCache == null || appsCache.isEmpty()) {
            feedback("Daftar aplikasi belum termuat — buka tab Aplikasi sebentar");
            loadApps(true);
            return;
        }
        final List<String> sel = shortcutPkgs();
        String[] labels = new String[appsCache.size()];
        boolean[] checked = new boolean[appsCache.size()];
        for (int i = 0; i < appsCache.size(); i++) {
            labels[i] = friendlyName(appsCache.get(i));
            checked[i] = sel.contains(appsCache.get(i));
        }
        new AlertDialog.Builder(this)
                .setTitle("Pilih jalan pintas (maks 6)")
                .setMultiChoiceItems(labels, checked, (dialog, which, isChecked) -> {
                    if (isChecked) {
                        if (sel.size() >= 6) {
                            Toast.makeText(this, "Maksimal 6 jalan pintas", Toast.LENGTH_SHORT).show();
                            ((AlertDialog) dialog).getListView().setItemChecked(which, false);
                            return;
                        }
                        sel.add(appsCache.get(which));
                    } else {
                        sel.remove(appsCache.get(which));
                    }
                })
                .setPositiveButton("Simpan", (dialog, w) -> {
                    saveShortcuts(sel);
                    renderShortcuts();
                    feedback("Jalan pintas disimpan");
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    private void refreshStatus() {
        if (tv != null && tv.connected()) {
            statusPill.setText("Terhubung • " + tv.host);
            statusPill.setTextColor(OK_GREEN);
            deviceStatus.setText("Status: Terhubung (" + tv.model + " · Android " + tv.androidVersion + ")");
        } else {
            statusPill.setText("Belum terhubung");
            statusPill.setTextColor(DANGER);
            deviceStatus.setText("Status: Belum terhubung");
        }
    }

    private void feedback(String s) {
        actionLine.setText(s);
    }

    private void done(String s) {
        ui.post(() -> feedback(s));
    }

    private static String msg(Throwable e) {
        String m = e.getMessage();
        return m == null || m.isEmpty() ? e.getClass().getSimpleName() : m;
    }

    @Override
    protected void onDestroy() {
        stopRepeat();
        if (recognizer != null) {
            recognizer.destroy();
            recognizer = null;
        }
        if (ownTv && tv != null) {
            tv.close();
        }
        super.onDestroy();
    }
}
