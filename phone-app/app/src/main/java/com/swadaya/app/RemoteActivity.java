package com.swadaya.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Remote SwadayaTV lewat ADB Wi-Fi:
 * - Tab Remote: D-pad ergonomis (tahan-untuk-ulang), tombol Bahasa Indonesia lengkap, perintah suara
 *   ("buka YouTube", "beranda", "kembali", atau pencarian YouTube otomatis), slider volume, ketik cepat,
 *   serta jalan pintas aplikasi favorit.
 * - Tab Aplikasi & Dock: membuka aplikasi Android TV (Leanback + reguler) dan menyusun urutan aplikasi
 *   pada Dock Beranda SwadayaTV (dock.txt) secara langsung.
 * - Tab Perangkat: pindai mDNS otomatis atau masukkan IP/port ADB TV.
 */
public class RemoteActivity extends Activity {

    /** Set briefly by MainActivity before startActivity so the remote shares the active Dadb session. */
    static Tv sharedTv;

    private static final int REQ_AUDIO = 77;
    private static final int DOCK_DISPLAY_LIMIT = 5;
    private static final Locale LOCALE_ID = new Locale("id", "ID");

    // Warm Twilight palette matching SwadayaTV v1.2.30 & MainActivity (WCAG AA/AAA verified).
    private static final int PANEL = 0xFF1F1928;
    private static final int PANEL_SOFT = 0xFF2A2236;
    private static final int INPUT_BG = 0xFF15101D;
    private static final int STROKE = 0x36FFE2C4;
    private static final int ACCENT = 0xFFFF9F1C;
    private static final int ACCENT_LIGHT = 0xFFFFD166;
    private static final int ACCENT_DARK = 0xFF1A1106;
    private static final int TEXT = 0xFFFFFBF7;
    private static final int MUTED = 0xFFD8C5B4;
    private static final int SUBTLE = 0xFFA89688;
    private static final int OK_GREEN = 0xFF5CE6AA;
    private static final int DANGER = 0xFFFF7B6E;

    private static final int KEY_UP = 19, KEY_DOWN = 20, KEY_LEFT = 21, KEY_RIGHT = 22;
    private static final int KEY_OK = 23, KEY_BACK = 4, KEY_HOME = 3, KEY_MENU = 82;
    private static final int KEY_POWER = 26, KEY_VOL_UP = 24, KEY_VOL_DOWN = 25, KEY_MUTE = 164;
    private static final int KEY_ENTER = 66, KEY_MEDIA_PLAY_PAUSE = 85, KEY_MEDIA_NEXT = 87, KEY_MEDIA_PREV = 88;

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Handler repeater = new Handler(Looper.getMainLooper());
    private Runnable repeatTask;

    private Tv tv;
    private boolean ownTv;
    private SpeechRecognizer recognizer;
    private boolean listening;

    private TextView statusPill, heardLine, actionLine, deviceStatus;
    private TextView infoLine, volPct, dockHint;
    private SeekBar volSeek;
    private boolean volDragging;
    private EditText qInput;
    private LinearLayout scutBox, dockList, appsList, foundDevicesBox;
    private TextView tabRemoteBtn, tabAppsBtn, tabDeviceBtn;
    private View panelRemote, panelApps, panelDevice;
    private Button voiceBtn, connectBtn, findDeviceBtn;
    private EditText ketikInput, devHost, devPort;
    private LinearLayout ketikRow;

    private List<String> appsCache = new ArrayList<>();
    private List<String> dockCache = new ArrayList<>();
    private boolean appsLoaded;

    // ------------------------------------------------------------------ UI helpers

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

    private GradientDrawable amberGradient(float radiusDp) {
        GradientDrawable d = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0xFFFFB84D, 0xFFFF8A1E});
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    private TextView label(String text, float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) {
            t.setTypeface(Typeface.DEFAULT_BOLD);
        }
        return t;
    }

    private Button panelButton(String text, float sp) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(sp);
        b.setTextColor(TEXT);
        b.setAllCaps(false);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setMinHeight(dp(48));
        b.setMinimumHeight(dp(48));
        b.setBackground(roundRect(PANEL_SOFT, 14, STROKE));
        b.setPadding(dp(8), dp(10), dp(8), dp(10));
        return b;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        if (sharedTv != null) {
            tv = sharedTv;
            sharedTv = null; // consume handoff immediately so no static leak remains
            ownTv = false;
        } else {
            tv = new Tv(this);
            ownTv = true;
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setFitsSystemWindows(true);
        root.setFocusable(true);
        root.setFocusableInTouchMode(true);
        root.setBackgroundResource(R.drawable.bg_screen);
        root.setPadding(dp(16), dp(12), dp(16), dp(12));
        setContentView(root);

        // Header: Back button (48dp) + Swadaya brand mark + title + live status pill.
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        ImageButton backBtn = new ImageButton(this);
        backBtn.setImageResource(R.drawable.ic_back);
        backBtn.setBackground(roundRect(PANEL_SOFT, 14, STROKE));
        backBtn.setContentDescription("Kembali");
        backBtn.setOnClickListener(v -> finish());
        LinearLayout.LayoutParams backLp = new LinearLayout.LayoutParams(dp(48), dp(48));
        backLp.rightMargin = dp(10);
        header.addView(backBtn, backLp);

        ImageView mark = new ImageView(this);
        mark.setImageResource(R.drawable.ic_launcher);
        LinearLayout.LayoutParams markLp = new LinearLayout.LayoutParams(dp(34), dp(34));
        markLp.rightMargin = dp(10);
        header.addView(mark, markLp);

        LinearLayout titleBox = new LinearLayout(this);
        titleBox.setOrientation(LinearLayout.VERTICAL);
        TextView title = label("Remote SwadayaTV", 17.5f, TEXT, true);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        titleBox.addView(title);

        statusPill = label("Belum tersambung ke TV", 12, DANGER, false);
        statusPill.setSingleLine(true);
        statusPill.setEllipsize(TextUtils.TruncateAt.END);
        statusPill.setOnClickListener(v -> showTab(2));
        titleBox.addView(statusPill);

        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        titleLp.rightMargin = dp(8);
        header.addView(titleBox, titleLp);

        Button devPill = panelButton("Atur TV", 12);
        devPill.setPadding(dp(12), dp(8), dp(12), dp(8));
        devPill.setOnClickListener(v -> showTab(2));
        header.addView(devPill);
        root.addView(header);

        // Tab bar (Remote / Aplikasi & Dock / Perangkat) with 48dp accessible touch height.
        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.setBackground(roundRect(PANEL, 18, STROKE));
        tabs.setPadding(dp(4), dp(4), dp(4), dp(4));
        tabRemoteBtn = tabButton("Remote");
        tabAppsBtn = tabButton("Aplikasi & Dock");
        tabDeviceBtn = tabButton("Perangkat");
        tabs.addView(tabRemoteBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        tabs.addView(tabAppsBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.15f));
        tabs.addView(tabDeviceBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        LinearLayout.LayoutParams tabsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tabsLp.topMargin = dp(12);
        root.addView(tabs, tabsLp);
        tabRemoteBtn.setOnClickListener(v -> showTab(0));
        tabAppsBtn.setOnClickListener(v -> showTab(1));
        tabDeviceBtn.setOnClickListener(v -> showTab(2));

        // Live action feedback line right below tabs so feedback is visible across all 3 tabs!
        actionLine = label("", 12, ACCENT_LIGHT, false);
        actionLine.setGravity(Gravity.CENTER);
        actionLine.setVisibility(View.GONE);
        LinearLayout.LayoutParams actLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        actLp.topMargin = dp(6);
        root.addView(actionLine, actLp);

        FrameLayout content = new FrameLayout(this);
        LinearLayout.LayoutParams contentLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1);
        contentLp.topMargin = dp(10);
        root.addView(content, contentLp);

        panelRemote = buildRemotePanel();
        panelApps = buildAppsPanel();
        panelDevice = buildDevicePanel();
        content.addView(panelRemote);
        content.addView(panelApps);
        content.addView(panelDevice);
        showTab(0);

        // Seed IP/port from shared prefs, falling back to intent extras.
        SharedPreferences shared = getSharedPreferences(MainActivity.SHARED_PREFS, MODE_PRIVATE);
        String seedHost = shared.getString("host", getPreferences(MODE_PRIVATE).getString("host", ""));
        int seedPort = shared.getInt("port", getPreferences(MODE_PRIVATE).getInt("port", 0));
        Intent in = getIntent();
        if (seedHost.isEmpty() && in != null && in.getStringExtra("host") != null) {
            seedHost = in.getStringExtra("host").trim();
        }
        if (seedPort <= 0 && in != null) {
            int parsed = Tv.parsePort(in.getStringExtra("port"));
            seedPort = parsed > 0 ? parsed : 5555;
        }
        if (seedPort <= 0) {
            seedPort = 5555;
        }
        devHost.setText(seedHost);
        devPort.setText(String.valueOf(seedPort));

        refreshStatus();
        renderShortcuts();
        if (!tv.connected() && !seedHost.isEmpty()) {
            connectDevice(seedHost, seedPort);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshStatus();
        ui.removeCallbacks(infoTask);
        ui.post(infoTask);
    }

    @Override
    protected void onPause() {
        ui.removeCallbacks(infoTask);
        stopRepeat();
        super.onPause();
    }

    private TextView tabButton(String text) {
        TextView t = label(text, 13, MUTED, true);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(dp(44));
        t.setMinimumHeight(dp(44));
        t.setPadding(dp(6), dp(10), dp(6), dp(10));
        return t;
    }

    private void hideKeyboard() {
        View focus = getCurrentFocus();
        if (focus != null) {
            focus.clearFocus();
        }
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null && getWindow() != null) {
            imm.hideSoftInputFromWindow(getWindow().getDecorView().getWindowToken(), 0);
        }
    }

    private void showTab(int which) {
        hideKeyboard();
        panelRemote.setVisibility(which == 0 ? View.VISIBLE : View.GONE);
        panelApps.setVisibility(which == 1 ? View.VISIBLE : View.GONE);
        panelDevice.setVisibility(which == 2 ? View.VISIBLE : View.GONE);
        styleTab(tabRemoteBtn, which == 0);
        styleTab(tabAppsBtn, which == 1);
        styleTab(tabDeviceBtn, which == 2);
        if (which == 1) {
            loadAppsAndDock(false);
        }
    }

    private void styleTab(TextView t, boolean on) {
        if (on) {
            t.setBackground(amberGradient(14));
            t.setTextColor(ACCENT_DARK);
        } else {
            t.setBackground(null);
            t.setTextColor(MUTED);
        }
    }

    // ------------------------------------------------------------------ Remote tab

    private View buildRemotePanel() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(0, 0, 0, dp(16));

        voiceBtn = new Button(this);
        voiceBtn.setText("Tekan & Bicara");
        voiceBtn.setTextSize(15);
        voiceBtn.setTextColor(ACCENT_DARK);
        voiceBtn.setAllCaps(false);
        voiceBtn.setTypeface(Typeface.DEFAULT_BOLD);
        voiceBtn.setMinHeight(dp(52));
        voiceBtn.setBackground(amberGradient(16));
        Drawable mic = getDrawable(R.drawable.ic_mic);
        if (mic != null) {
            mic = mic.mutate();
            mic.setBounds(0, 0, dp(20), dp(20));
            voiceBtn.setCompoundDrawables(mic, null, null, null);
            voiceBtn.setCompoundDrawablePadding(dp(8));
        }
        voiceBtn.setPadding(dp(18), dp(14), dp(18), dp(14));
        col.addView(voiceBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        voiceBtn.setOnClickListener(v -> startVoice());

        heardLine = label("Suara: \"—\" · ucapkan mis. \"buka YouTube\" atau judul video", 12, MUTED, false);
        heardLine.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams heardLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        heardLp.topMargin = dp(8);
        col.addView(heardLine, heardLp);

        infoLine = label("TV belum tersambung", 12, ACCENT_LIGHT, false);
        infoLine.setGravity(Gravity.CENTER);
        infoLine.setBackground(roundRect(PANEL, 12, STROKE));
        infoLine.setPadding(dp(12), dp(8), dp(12), dp(8));
        LinearLayout.LayoutParams infoLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        infoLp.topMargin = dp(8);
        col.addView(infoLine, infoLp);

        // D-pad panel.
        LinearLayout pad = new LinearLayout(this);
        pad.setOrientation(LinearLayout.VERTICAL);
        pad.setBackground(roundRect(PANEL, 20, STROKE));
        pad.setPadding(dp(16), dp(14), dp(16), dp(14));
        LinearLayout.LayoutParams padLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        padLp.topMargin = dp(10);
        col.addView(pad, padLp);

        pad.addView(padRow(null, dirButton("▲", "Atas", KEY_UP), null));
        LinearLayout midRow = padRow(dirButton("◀", "Kiri", KEY_LEFT), okButton(), dirButton("▶", "Kanan", KEY_RIGHT));
        LinearLayout.LayoutParams midLp = (LinearLayout.LayoutParams) midRow.getLayoutParams();
        midLp.topMargin = dp(6);
        midLp.bottomMargin = dp(6);
        pad.addView(midRow);
        pad.addView(padRow(null, dirButton("▼", "Bawah", KEY_DOWN), null));

        // Navigation & Power Row (100% Bahasa Indonesia, 6dp gaps, 48dp touch targets).
        LinearLayout row1 = keyRow();
        addSpacedButton(row1, smallKey("Kembali", KEY_BACK), false);
        addSpacedButton(row1, smallKey("Beranda", KEY_HOME), true);
        Button ketikBtn = panelButton("Ketik", 12);
        ketikBtn.setOnClickListener(v -> {
            ketikRow.setVisibility(ketikRow.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
            if (ketikRow.getVisibility() == View.VISIBLE) {
                ketikInput.requestFocus();
            }
        });
        addSpacedButton(row1, ketikBtn, true);
        addSpacedButton(row1, smallKey("Menu", KEY_MENU), true);
        addSpacedButton(row1, smallKey("Daya", KEY_POWER), true);
        col.addView(row1);

        // Ketik row (hidden until "Ketik" is tapped).
        ketikRow = new LinearLayout(this);
        ketikRow.setOrientation(LinearLayout.HORIZONTAL);
        ketikRow.setGravity(Gravity.CENTER_VERTICAL);
        ketikRow.setVisibility(View.GONE);
        ketikInput = new EditText(this);
        ketikInput.setHint("Ketik teks untuk dikirim ke TV…");
        ketikInput.setTextColor(TEXT);
        ketikInput.setHintTextColor(SUBTLE);
        ketikInput.setTextSize(14);
        ketikInput.setSingleLine(true);
        ketikInput.setMinHeight(dp(48));
        ketikInput.setBackground(roundRect(INPUT_BG, 12, STROKE));
        ketikInput.setPadding(dp(12), dp(10), dp(12), dp(10));
        ketikRow.addView(ketikInput, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Button sendBtn = panelButton("Kirim", 13);
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sLp.leftMargin = dp(6);
        sendBtn.setOnClickListener(v -> sendTypedText());
        ketikRow.addView(sendBtn, sLp);
        Button enterBtn = panelButton("Enter", 13);
        LinearLayout.LayoutParams eLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        eLp.leftMargin = dp(6);
        enterBtn.setOnClickListener(v -> sendKey(KEY_ENTER));
        ketikRow.addView(enterBtn, eLp);
        LinearLayout.LayoutParams ketikLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ketikLp.topMargin = dp(8);
        col.addView(ketikRow, ketikLp);

        // Volume & Media rows (spaced cleanly).
        LinearLayout row2 = keyRow();
        Button volDown = panelButton("Vol −", 13);
        bindRepeat(volDown, KEY_VOL_DOWN);
        addSpacedButton(row2, volDown, false);
        addSpacedButton(row2, smallKey("Bisu", KEY_MUTE), true);
        Button volUp = panelButton("Vol +", 13);
        bindRepeat(volUp, KEY_VOL_UP);
        addSpacedButton(row2, volUp, true);
        col.addView(row2);

        LinearLayout row3 = keyRow();
        addSpacedButton(row3, smallKey("Sebelumnya", KEY_MEDIA_PREV), false);
        addSpacedButton(row3, smallKey("Putar / Jeda", KEY_MEDIA_PLAY_PAUSE), true);
        addSpacedButton(row3, smallKey("Berikutnya", KEY_MEDIA_NEXT), true);
        col.addView(row3);

        // Volume slider.
        LinearLayout volRow = new LinearLayout(this);
        volRow.setOrientation(LinearLayout.HORIZONTAL);
        volRow.setGravity(Gravity.CENTER_VERTICAL);
        volRow.setBackground(roundRect(PANEL, 14, STROKE));
        volRow.setPadding(dp(14), dp(8), dp(14), dp(8));
        volRow.addView(label("Volume", 12, MUTED, true));
        volSeek = new SeekBar(this);
        volSeek.setMax(100);
        volSeek.setProgressTintList(ColorStateList.valueOf(ACCENT));
        volSeek.setThumbTintList(ColorStateList.valueOf(ACCENT_LIGHT));
        volRow.addView(volSeek, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        volPct = label("—", 13, ACCENT_LIGHT, true);
        volRow.addView(volPct);
        LinearLayout.LayoutParams volRowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        volRowLp.topMargin = dp(10);
        col.addView(volRow, volRowLp);
        volSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                if (fromUser && sb.getMax() > 0) {
                    volPct.setText(Math.round(100f * progress / sb.getMax()) + "%");
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar sb) {
                volDragging = true;
            }

            @Override
            public void onStopTrackingTouch(SeekBar sb) {
                volDragging = false;
                final int v = sb.getProgress();
                io.execute(() -> {
                    try {
                        tv.volumeSet(v);
                    } catch (Exception ignored) {
                    }
                });
            }
        });

        // Inline type / YouTube search row.
        LinearLayout qRow = new LinearLayout(this);
        qRow.setOrientation(LinearLayout.HORIZONTAL);
        qRow.setGravity(Gravity.CENTER_VERTICAL);
        qInput = new EditText(this);
        qInput.setHint("Teks / cari YouTube…");
        qInput.setTextColor(TEXT);
        qInput.setHintTextColor(SUBTLE);
        qInput.setTextSize(13.5f);
        qInput.setSingleLine(true);
        qInput.setMinHeight(dp(48));
        qInput.setBackground(roundRect(INPUT_BG, 12, STROKE));
        qInput.setPadding(dp(12), dp(10), dp(12), dp(10));
        qRow.addView(qInput, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Button qType = panelButton("Ketik", 12);
        LinearLayout.LayoutParams qtLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        qtLp.leftMargin = dp(6);
        qType.setOnClickListener(v -> sendQuickText());
        qRow.addView(qType, qtLp);
        Button qYt = panelButton("YouTube", 12);
        qYt.setTextColor(ACCENT_LIGHT);
        LinearLayout.LayoutParams qyLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        qyLp.leftMargin = dp(6);
        qYt.setOnClickListener(v -> sendQuickYoutube());
        qRow.addView(qYt, qyLp);
        LinearLayout.LayoutParams qLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        qLp.topMargin = dp(10);
        col.addView(qRow, qLp);

        // Custom app shortcuts, up to 6.
        LinearLayout scutHead = new LinearLayout(this);
        scutHead.setOrientation(LinearLayout.HORIZONTAL);
        scutHead.setGravity(Gravity.CENTER_VERTICAL);
        TextView scutTitle = label("JALAN PINTAS FAVORIT", 11, ACCENT_LIGHT, true);
        scutTitle.setLetterSpacing(0.08f);
        scutHead.addView(scutTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Button scutEdit = panelButton("Atur Pintasan", 12);
        scutEdit.setTextColor(ACCENT_LIGHT);
        scutEdit.setOnClickListener(v -> editShortcuts());
        scutHead.addView(scutEdit);
        LinearLayout.LayoutParams scutHeadLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        scutHeadLp.topMargin = dp(14);
        col.addView(scutHead, scutHeadLp);

        scutBox = new LinearLayout(this);
        scutBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams scutBoxLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        scutBoxLp.topMargin = dp(6);
        col.addView(scutBox, scutBoxLp);

        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(col);
        return scroll;
    }

    private void addSpacedButton(LinearLayout row, View btn, boolean addLeftGap) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        if (addLeftGap) {
            lp.leftMargin = dp(6);
        }
        row.addView(btn, lp);
    }

    private LinearLayout padRow(View left, View center, View right) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        row.addView(padCell(left), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        row.addView(padCell(center), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        row.addView(padCell(right), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        return row;
    }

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

    private Button dirButton(String arrow, String desc, int keyCode) {
        Button b = panelButton(arrow, 19);
        b.setContentDescription(desc);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(64), dp(58));
        lp.gravity = Gravity.CENTER;
        b.setLayoutParams(lp);
        bindRepeat(b, keyCode);
        return b;
    }

    private Button okButton() {
        Button b = new Button(this);
        b.setText("OK");
        b.setContentDescription("Pilih OK");
        b.setTextSize(17);
        b.setTextColor(ACCENT_DARK);
        b.setAllCaps(false);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        GradientDrawable circle = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{ACCENT_LIGHT, ACCENT});
        circle.setShape(GradientDrawable.OVAL);
        b.setBackground(circle);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(78), dp(78));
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
        lp.topMargin = dp(8);
        row.setLayoutParams(lp);
        return row;
    }

    private Button smallKey(String text, int keyCode) {
        Button b = panelButton(text, 12);
        b.setOnClickListener(v -> sendKey(keyCode));
        return b;
    }

    // ------------------------------------------------------------------ Apps & Dock tab

    private View buildAppsPanel() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(0, 0, 0, dp(16));

        // SwadayaTV Dock Editor Card
        LinearLayout dockCard = new LinearLayout(this);
        dockCard.setOrientation(LinearLayout.VERTICAL);
        dockCard.setBackground(roundRect(PANEL, 18, STROKE));
        dockCard.setPadding(dp(14), dp(14), dp(14), dp(14));

        TextView dockSec = label("DOCK BERANDA SWADAYATV", 11, ACCENT_LIGHT, true);
        dockSec.setLetterSpacing(0.08f);
        dockCard.addView(dockSec);

        dockHint = label("Susun hingga 5 aplikasi favorit di baris bawah layar Beranda TV.", 13, MUTED, false);
        LinearLayout.LayoutParams dhLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dhLp.topMargin = dp(4);
        dockCard.addView(dockHint, dhLp);

        dockList = new LinearLayout(this);
        dockList.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams dlLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlLp.topMargin = dp(10);
        dockCard.addView(dockList, dlLp);
        col.addView(dockCard);

        // Reload + All TV Apps header
        LinearLayout appsHead = new LinearLayout(this);
        appsHead.setOrientation(LinearLayout.HORIZONTAL);
        appsHead.setGravity(Gravity.CENTER_VERTICAL);
        TextView allLabel = label("Semua Aplikasi di TV", 15, TEXT, true);
        appsHead.addView(allLabel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Button reload = panelButton("Muat Ulang", 12);
        reload.setOnClickListener(v -> loadAppsAndDock(true));
        appsHead.addView(reload);
        LinearLayout.LayoutParams ahLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ahLp.topMargin = dp(14);
        col.addView(appsHead, ahLp);

        appsList = new LinearLayout(this);
        appsList.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams listLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        listLp.topMargin = dp(8);
        col.addView(appsList, listLp);

        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(col);
        return scroll;
    }

    private void loadAppsAndDock(boolean force) {
        if (appsLoaded && !force) {
            renderAppsAndDock();
            return;
        }
        if (tv == null || !tv.connected()) {
            renderDisconnectedApps();
            return;
        }
        feedback("Membaca daftar aplikasi & Dock di TV…");
        io.execute(() -> {
            try {
                List<String> pkgs = tv.launcherPackages();
                pkgs.remove(Tv.SWADAYA_TV); // launcher itself is Home, not a dockable tile
                Collections.sort(pkgs, (a, b) -> friendlyName(a).compareToIgnoreCase(friendlyName(b)));
                List<String> dock = tv.readDock();
                ui.post(() -> {
                    appsCache = pkgs;
                    dockCache = dock;
                    appsLoaded = true;
                    renderAppsAndDock();
                    feedback(pkgs.size() + " aplikasi ditemukan di TV.");
                });
            } catch (Exception e) {
                ui.post(() -> feedback("Gagal membaca aplikasi TV: " + msg(e)));
            }
        });
    }

    private void renderDisconnectedApps() {
        dockList.removeAllViews();
        dockHint.setText("Sambungkan HP ke TV pada tab Perangkat untuk mengatur urutan Dock dan membuka aplikasi TV.");
        appsList.removeAllViews();
        TextView empty = label("Belum tersambung ke TV. Buka tab Perangkat untuk menyambungkan.", 13, MUTED, false);
        empty.setBackground(roundRect(PANEL, 14, STROKE));
        empty.setPadding(dp(14), dp(14), dp(14), dp(14));
        appsList.addView(empty);
    }

    private void renderAppsAndDock() {
        renderShortcuts();
        dockList.removeAllViews();
        if (dockCache.isEmpty()) {
            dockHint.setText("Dock di TV saat ini kosong. Ketuk “+ Dock” pada aplikasi di bawah untuk menampilkannya di Beranda TV.");
        } else {
            dockHint.setText(dockCache.size() + " aplikasi di Dock Beranda TV · gunakan ▲ ▼ untuk menggeser urutan.");
            for (int i = 0; i < dockCache.size(); i++) {
                final int idx = i;
                final String pkg = dockCache.get(i);
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setBackground(roundRect(PANEL_SOFT, 12, STROKE));
                row.setPadding(dp(12), dp(6), dp(8), dp(6));

                TextView title = label((i + 1) + ". " + friendlyName(pkg), 14, TEXT, true);
                title.setSingleLine(true);
                title.setEllipsize(TextUtils.TruncateAt.END);
                row.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

                Button upBtn = dockActionBtn("▲", "Geser ke kiri");
                upBtn.setEnabled(i > 0);
                upBtn.setAlpha(i > 0 ? 1f : 0.35f);
                upBtn.setOnClickListener(v -> moveDockItem(idx, -1));
                row.addView(upBtn);

                Button downBtn = dockActionBtn("▼", "Geser ke kanan");
                downBtn.setEnabled(i < dockCache.size() - 1);
                downBtn.setAlpha(i < dockCache.size() - 1 ? 1f : 0.35f);
                downBtn.setOnClickListener(v -> moveDockItem(idx, 1));
                row.addView(downBtn);

                Button delBtn = dockActionBtn("✕", "Hapus dari Dock");
                delBtn.setTextColor(DANGER);
                delBtn.setOnClickListener(v -> toggleDockItem(pkg));
                row.addView(delBtn);

                LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (i > 0) rLp.topMargin = dp(6);
                dockList.addView(row, rLp);
            }
        }

        appsList.removeAllViews();
        for (String pkg : appsCache) {
            final boolean inDock = dockCache.contains(pkg);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackground(roundRect(PANEL, 14, STROKE));
            row.setMinimumHeight(dp(58));
            row.setPadding(dp(14), dp(10), dp(10), dp(10));

            LinearLayout texts = new LinearLayout(this);
            texts.setOrientation(LinearLayout.VERTICAL);
            texts.addView(label(friendlyName(pkg), 15, TEXT, true));
            texts.addView(label(pkg, 11, SUBTLE, false));
            row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

            row.setOnClickListener(v -> {
                feedback("Membuka " + friendlyName(pkg) + " di TV…");
                io.execute(() -> {
                    try {
                        tv.launch(pkg);
                        ui.post(() -> feedback(friendlyName(pkg) + " dibuka di TV."));
                    } catch (Exception e) {
                        ui.post(() -> feedback("Gagal membuka aplikasi: " + msg(e)));
                    }
                });
            });

            Button dockBtn = panelButton(inDock ? "✓ Dock" : "+ Dock", 12);
            dockBtn.setTextColor(inDock ? OK_GREEN : ACCENT_LIGHT);
            LinearLayout.LayoutParams dbLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            dbLp.leftMargin = dp(8);
            dockBtn.setOnClickListener(v -> toggleDockItem(pkg));
            row.addView(dockBtn, dbLp);

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(8);
            row.setLayoutParams(lp);
            appsList.addView(row);
        }
    }

    private Button dockActionBtn(String symbol, String desc) {
        Button b = panelButton(symbol, 13);
        b.setContentDescription(desc);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(48), dp(48));
        lp.leftMargin = dp(4);
        b.setLayoutParams(lp);
        b.setPadding(0, 0, 0, 0);
        return b;
    }

    private void moveDockItem(int idx, int delta) {
        int target = idx + delta;
        if (target < 0 || target >= dockCache.size()) {
            return;
        }
        List<String> updated = new ArrayList<>(dockCache);
        Collections.swap(updated, idx, target);
        persistDock(updated, "Urutan Dock diperbarui di TV.");
    }

    private void toggleDockItem(String pkg) {
        List<String> updated = new ArrayList<>(dockCache);
        if (updated.contains(pkg)) {
            updated.remove(pkg);
            persistDock(updated, friendlyName(pkg) + " dihapus dari Dock TV.");
        } else {
            if (updated.size() >= DOCK_DISPLAY_LIMIT) {
                feedback("Dock sudah berisi " + DOCK_DISPLAY_LIMIT + " aplikasi. Hapus satu aplikasi terlebih dulu.");
                return;
            }
            updated.add(pkg);
            persistDock(updated, friendlyName(pkg) + " ditambahkan ke Dock TV.");
        }
    }

    private void persistDock(final List<String> updated, final String okMsg) {
        if (tv == null || !tv.connected()) {
            feedback("Sambungkan ke TV terlebih dulu.");
            return;
        }
        dockCache = updated;
        renderAppsAndDock();
        io.execute(() -> {
            try {
                tv.writeDock(updated);
                ui.post(() -> feedback(okMsg));
            } catch (Exception e) {
                ui.post(() -> feedback("Gagal menyimpan Dock ke TV: " + msg(e)));
            }
        });
    }

    // ------------------------------------------------------------------ Device tab

    private View buildDevicePanel() {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(0, 0, 0, dp(16));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setBackground(roundRect(PANEL, 18, STROKE));
        col.setPadding(dp(16), dp(16), dp(16), dp(16));

        TextView head = label("SAMBUNGAN PERANGKAT TV (ADB WI-FI)", 11, ACCENT_LIGHT, true);
        head.setLetterSpacing(0.08f);
        col.addView(head);

        deviceStatus = label("Status: Belum tersambung", 15, TEXT, true);
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stLp.topMargin = dp(8);
        col.addView(deviceStatus, stLp);

        TextView ipLabel = label("Alamat IP TV", 13, MUTED, true);
        LinearLayout.LayoutParams ipLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ipLp.topMargin = dp(14);
        col.addView(ipLabel, ipLp);
        devHost = deviceInput("192.168.1.50");
        col.addView(devHost);

        TextView portLabel = label("Port ADB", 13, MUTED, true);
        LinearLayout.LayoutParams portLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        portLp.topMargin = dp(12);
        col.addView(portLabel, portLp);
        devPort = deviceInput("5555");
        devPort.setInputType(InputType.TYPE_CLASS_NUMBER);
        col.addView(devPort);

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams brLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        brLp.topMargin = dp(16);
        btnRow.setLayoutParams(brLp);

        findDeviceBtn = panelButton("Cari TV", 14);
        btnRow.addView(findDeviceBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        findDeviceBtn.setOnClickListener(v -> discoverDevices());

        connectBtn = new Button(this);
        connectBtn.setText("Simpan & Sambungkan");
        connectBtn.setTextSize(14);
        connectBtn.setTextColor(ACCENT_DARK);
        connectBtn.setAllCaps(false);
        connectBtn.setTypeface(Typeface.DEFAULT_BOLD);
        connectBtn.setMinHeight(dp(48));
        connectBtn.setBackground(amberGradient(14));
        connectBtn.setPadding(dp(12), dp(12), dp(12), dp(12));
        LinearLayout.LayoutParams cbLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.35f);
        cbLp.leftMargin = dp(8);
        btnRow.addView(connectBtn, cbLp);

        connectBtn.setOnClickListener(v -> {
            String h = devHost.getText().toString().trim();
            if (h.isEmpty()) {
                feedback("Isi alamat IP TV terlebih dulu.");
                devHost.requestFocus();
                return;
            }
            int p = Tv.parsePort(devPort.getText().toString());
            if (p < 0) {
                feedback("Port ADB harus di antara 1 sampai 65535.");
                devPort.requestFocus();
                return;
            }
            hideKeyboard();
            connectDevice(h, p);
        });
        col.addView(btnRow);

        TextView note = label("Pastikan HP dan TV berada di jaringan Wi-Fi yang sama. Saat pertama menyambung, centang “Selalu izinkan” pada layar TV lalu tekan OK.", 12, MUTED, false);
        LinearLayout.LayoutParams noteLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        noteLp.topMargin = dp(14);
        col.addView(note, noteLp);
        wrap.addView(col);

        foundDevicesBox = new LinearLayout(this);
        foundDevicesBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams fdLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fdLp.topMargin = dp(10);
        wrap.addView(foundDevicesBox, fdLp);

        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(wrap);
        return scroll;
    }

    private EditText deviceInput(String hint) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setTextColor(TEXT);
        e.setHintTextColor(SUBTLE);
        e.setTextSize(16);
        e.setSingleLine(true);
        e.setMinHeight(dp(48));
        e.setBackground(roundRect(INPUT_BG, 12, STROKE));
        e.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(6);
        e.setLayoutParams(lp);
        return e;
    }

    private void discoverDevices() {
        hideKeyboard();
        findDeviceBtn.setEnabled(false);
        findDeviceBtn.setText("Mencari…");
        foundDevicesBox.removeAllViews();
        feedback("Memindai TV di jaringan Wi-Fi…");
        TvFinder.discover(this, new TvFinder.Listener() {
            @Override
            public void onFound(String name, String hostAddr, int port) {
                ui.post(() -> {
                    View row = getLayoutInflater().inflate(R.layout.row_device, foundDevicesBox, false);
                    ((TextView) row.findViewById(R.id.name)).setText(name);
                    ((TextView) row.findViewById(R.id.addr)).setText(hostAddr + ":" + port);
                    row.setOnClickListener(v -> {
                        devHost.setText(hostAddr);
                        devPort.setText(String.valueOf(port));
                        connectDevice(hostAddr, port);
                    });
                    foundDevicesBox.addView(row);
                });
            }

            @Override
            public void onFinished() {
                ui.post(() -> {
                    findDeviceBtn.setEnabled(true);
                    findDeviceBtn.setText("Cari TV");
                    if (foundDevicesBox.getChildCount() == 0) {
                        feedback("Belum ada TV yang mengumumkan ADB otomatis. Masukkan alamat IP TV secara manual.");
                    } else {
                        feedback("Ketuk perangkat TV yang ditemukan untuk menyambung.");
                    }
                });
            }
        });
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
                appsLoaded = false;
                getPreferences(MODE_PRIVATE).edit().putString("host", host).putInt("port", port).apply();
                getSharedPreferences(MainActivity.SHARED_PREFS, MODE_PRIVATE).edit()
                        .putString("host", host).putInt("port", port).apply();
                ui.post(() -> {
                    connectBtn.setEnabled(true);
                    refreshStatus();
                    refreshInfo();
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
            feedback("Belum tersambung — sambungkan TV terlebih dulu di tab Perangkat.");
            showTab(2);
            return;
        }
        io.execute(() -> {
            try {
                tv.key(keyCode);
            } catch (Exception e) {
                ui.post(() -> feedback("Gagal mengirim tombol: " + msg(e)));
            }
        });
    }

    private void bindRepeat(View v, int keyCode) {
        v.setOnTouchListener((view, ev) -> {
            switch (ev.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    view.setPressed(true);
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
                    view.setPressed(false);
                    view.performClick();
                    stopRepeat();
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    view.setPressed(false);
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
            feedback("Belum tersambung — sambungkan TV terlebih dulu di tab Perangkat.");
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
                ui.post(() -> feedback("Gagal mengirim teks: " + msg(e)));
            }
        });
    }

    // ------------------------------------------------------------------ Voice

    private void startVoice() {
        if (tv == null || !tv.connected()) {
            feedback("Sambungkan ke TV terlebih dulu di tab Perangkat.");
            showTab(2);
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_AUDIO);
            return;
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            feedback("Layanan pengenalan suara tidak tersedia di HP ini.");
            return;
        }
        if (recognizer == null) {
            recognizer = SpeechRecognizer.createSpeechRecognizer(this);
            recognizer.setRecognitionListener(new RecognitionListener() {
                @Override
                public void onReadyForSpeech(Bundle params) {
                    voiceBtn.setText("Mendengarkan… Bicara Sekarang");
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
                            ? "Suara belum terdengar jelas — coba lagi."
                            : "Pengenalan suara gagal (kode " + error + ") — coba lagi.");
                }

                @Override
                public void onResults(Bundle results) {
                    resetVoiceBtn();
                    listening = false;
                    ArrayList<String> all = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    if (all != null && !all.isEmpty()) {
                        executeVoice(all.get(0));
                    } else {
                        feedback("Suara belum terdengar jelas — coba lagi.");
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
        voiceBtn.setText("Tekan & Bicara");
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_AUDIO) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                startVoice();
            } else {
                feedback("Izin mikrofon diperlukan untuk fitur perintah suara.");
            }
        }
    }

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
                } else if (low.startsWith("buka ") || low.startsWith("jalankan ")) {
                    String target = low.startsWith("buka ")
                            ? low.substring("buka ".length()).trim()
                            : low.substring("jalankan ".length()).trim();
                    String pkg = findApp(target);
                    if (pkg == null) {
                        done("Aplikasi \"" + target + "\" belum ditemukan di TV.");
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
                    done("Mencari di YouTube TV: \"" + q + "\"");
                }
            } catch (Exception e) {
                done("Gagal menjalankan perintah: " + msg(e));
            }
        });
    }

    private String findApp(String target) throws IOException {
        if (!appsLoaded) {
            List<String> pkgs = tv.launcherPackages();
            pkgs.remove(Tv.SWADAYA_TV);
            Collections.sort(pkgs, (a, b) -> friendlyName(a).compareToIgnoreCase(friendlyName(b)));
            List<String> dock = tv.readDock();
            appsCache = pkgs;
            dockCache = dock;
            appsLoaded = true;
            ui.post(this::renderAppsAndDock);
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
        if (pkg == null) return "";
        switch (pkg) {
            case "com.swadaya.tv":
                return "SwadayaTV";
            case "com.android.tv.settings":
            case "com.android.settings":
                return "Pengaturan TV";
            case "com.android.vending":
                return "Play Store";
            case "com.google.android.play.games":
                return "Play Games";
            case "com.google.android.tv":
            case "com.mediatek.wwtv.tvcenter":
                return "TV Langsung";
            case "io.gh.reisxd.tizentube.cobalt":
            case "com.google.android.youtube.tv":
                return "YouTube TV";
            case "com.google.android.youtube":
                return "YouTube";
            case "com.google.android.youtube.tvmusic":
            case "com.google.android.apps.youtube.music":
                return "YouTube Music";
            case "com.google.android.apps.youtube.kids":
            case "com.google.android.youtube.tvkids":
                return "YouTube Kids";
            case "com.teamsmart.videomanager.tv":
            case "com.smarttube.beta":
                return "SmartTube";
            case "com.netflix.ninja":
            case "com.netflix.mediaclient":
                return "Netflix";
            case "com.disney.disneyplus":
            case "in.startv.hotstar":
            case "in.startv.hotstar.dplus.tv":
                return "Disney+ Hotstar";
            case "com.amazon.amazonvideo.livingroom":
                return "Prime Video";
            case "com.vidio.android.tv":
            case "com.vidio.android":
                return "Vidio";
            case "com.visionplus.tv":
                return "Vision+";
            case "com.rctiplus.atv":
                return "RCTI+";
            case "com.viu.tv":
            case "com.vuclip.viu":
                return "Viu";
            case "com.iqiyi.i18n.tv":
                return "iQIYI";
            case "com.wetv.atv":
                return "WeTV";
            case "com.spotify.tv.android":
            case "com.spotify.music":
                return "Spotify";
            case "org.xbmc.kodi":
                return "Kodi";
            case "org.videolan.vlc":
                return "VLC";
            case "com.apple.android.music":
                return "Apple Music";
            case "com.apple.atve.androidtv.appletv":
                return "Apple TV";
            case "com.google.android.videos":
                return "Google TV";
            default:
                break;
        }
        String[] parts = pkg.split("\\.");
        for (int i = parts.length - 1; i >= 0; i--) {
            String s = parts[i];
            if (s.length() < 2 || s.equals("android") || s.equals("tv") || s.equals("app")
                    || s.equals("apps") || s.equals("google") || s.equals("mediaclient")
                    || s.equals("mobile") || s.equals("client") || s.equals("atv")) {
                continue;
            }
            return Character.toUpperCase(s.charAt(0)) + s.substring(1);
        }
        return pkg;
    }

    // ------------------------------------------------------------ Live status & shortcuts

    private final Runnable infoTask = new Runnable() {
        @Override
        public void run() {
            refreshInfo();
            ui.postDelayed(this, 5000);
        }
    };

    private void refreshInfo() {
        if (infoLine == null) return;
        if (tv == null || !tv.connected()) {
            infoLine.setText("TV belum tersambung · ketuk status di kanan atas untuk menyambung");
            return;
        }
        io.execute(() -> {
            String fg = "";
            int[] vol = null;
            try {
                fg = tv.foregroundPackage();
            } catch (Exception ignored) {
            }
            try {
                vol = tv.volume();
            } catch (Exception ignored) {
            }
            final String f = fg;
            final int[] v = vol;
            ui.post(() -> {
                if (infoLine == null) return;
                String clock = new SimpleDateFormat("HH:mm", LOCALE_ID).format(new Date());
                String name = (f == null || f.isEmpty()) ? "TV menyala"
                        : f.equals(Tv.SWADAYA_TV) ? "Beranda SwadayaTV" : friendlyName(f);
                StringBuilder sb = new StringBuilder(name);
                if (v != null && v[1] > 0) {
                    sb.append("  ·  Volume ").append(Math.round(100f * v[0] / v[1])).append("%");
                }
                sb.append("  ·  ").append(clock);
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
        hideKeyboard();
        if (tv == null || !tv.connected()) {
            feedback("Sambungkan ke TV terlebih dulu di tab Perangkat.");
            showTab(2);
            return;
        }
        io.execute(() -> {
            try {
                tv.inputText(t);
                ui.post(() -> {
                    qInput.setText("");
                    feedback("Teks terkirim ke TV.");
                });
            } catch (IOException e) {
                ui.post(() -> feedback("Gagal mengirim teks: " + e.getMessage()));
            }
        });
    }

    private void sendQuickYoutube() {
        final String t = qInput.getText().toString().trim();
        if (t.isEmpty()) return;
        hideKeyboard();
        if (tv == null || !tv.connected()) {
            feedback("Sambungkan ke TV terlebih dulu di tab Perangkat.");
            showTab(2);
            return;
        }
        io.execute(() -> {
            try {
                tv.youtubeSearch(t);
                ui.post(() -> {
                    qInput.setText("");
                    feedback("Mencari di YouTube TV: " + t);
                });
            } catch (IOException e) {
                ui.post(() -> feedback("Gagal membuka YouTube: " + e.getMessage()));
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
            TextView hint = label("Belum ada pintasan. Ketuk “Atur Pintasan” untuk memilih hingga 6 aplikasi favorit di TV.", 12, SUBTLE, false);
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
            b.setOnClickListener(v -> {
                if (tv == null || !tv.connected()) {
                    feedback("Sambungkan ke TV terlebih dulu.");
                    showTab(2);
                    return;
                }
                io.execute(() -> {
                    try {
                        tv.launch(pkg);
                        ui.post(() -> feedback("Membuka " + friendlyName(pkg) + " di TV…"));
                    } catch (IOException e) {
                        ui.post(() -> feedback("Gagal membuka: " + e.getMessage()));
                    }
                });
            });
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            if (i % 3 > 0) blp.leftMargin = dp(6);
            row.addView(b, blp);
        }
    }

    private void editShortcuts() {
        if (appsCache == null || appsCache.isEmpty()) {
            if (tv == null || !tv.connected()) {
                feedback("Sambungkan ke TV terlebih dulu untuk memuat daftar aplikasi.");
                showTab(2);
                return;
            }
            feedback("Memuat daftar aplikasi dari TV…");
            loadAppsAndDock(true);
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
                .setTitle("Pilih Pintasan Aplikasi (maks. 6)")
                .setMultiChoiceItems(labels, checked, (dialog, which, isChecked) -> {
                    if (isChecked) {
                        if (sel.size() >= 6) {
                            Toast.makeText(this, "Maksimal 6 pintasan aplikasi", Toast.LENGTH_SHORT).show();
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
                    feedback("Pintasan aplikasi disimpan.");
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    private void refreshStatus() {
        if (tv != null && tv.connected()) {
            statusPill.setText("Terhubung · " + tv.host);
            statusPill.setTextColor(OK_GREEN);
            deviceStatus.setText("Status: Terhubung ke " + tv.model + " (Android " + tv.androidVersion + ")");
            deviceStatus.setTextColor(OK_GREEN);
        } else {
            statusPill.setText("Belum tersambung ke TV");
            statusPill.setTextColor(DANGER);
            deviceStatus.setText("Status: Belum tersambung ke TV");
            deviceStatus.setTextColor(MUTED);
        }
    }

    private void feedback(String s) {
        if (s == null || s.isEmpty()) {
            actionLine.setText("");
            actionLine.setVisibility(View.GONE);
        } else {
            actionLine.setText(s);
            actionLine.setVisibility(View.VISIBLE);
        }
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
        ui.removeCallbacksAndMessages(null);
        if (recognizer != null) {
            recognizer.destroy();
            recognizer = null;
        }
        if (ownTv && tv != null) {
            tv.close();
        }
        io.shutdownNow();
        super.onDestroy();
    }
}
