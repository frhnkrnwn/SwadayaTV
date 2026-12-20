package com.swadaya.app;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Pasang SwadayaTV & bersihkan TV dari HP: sambung lewat ADB Wi-Fi, baca isi TV, pasang launcher
 * resmi terbaru, lalu nonaktifkan bloatware yang dipilih dengan aman. Semua perubahan memakai
 * pm disable-user, tercatat di HP, dan 100% bisa dipulihkan kapan saja.
 */
public class MainActivity extends Activity {

    static final String SHARED_PREFS = "swadaya_prefs";
    private static final int REQ_APK = 41;
    private static final int STEP_CONNECT = 0;
    private static final int STEP_PLAN = 1;
    private static final int STEP_CLEAN = 2;
    private static final int STEP_RESTORE = 3;

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());

    private Tv tv;
    private Catalog catalog;
    private Planner plan;
    private final Set<String> selectedPkgs = new LinkedHashSet<>();
    private final Set<String> seenPkgs = new LinkedHashSet<>();
    private final List<GroupUi> groupUis = new ArrayList<>();
    private boolean syncingChecks;
    private Runnable cancelDiscovery;
    private AlertDialog activeDialog;

    /** The Analisa widgets of one category card, so a single tap can refresh counts and ticks. */
    private static final class GroupUi {
        Catalog.Group group;
        List<Planner.Item> items;
        CheckBox groupCheck;
        TextView desc;
        final List<CheckBox> itemChecks = new ArrayList<>();
    }

    private TextView tvStatus, appVersionInfo, updateBannerText;
    private View updateBanner;
    private TextView step0, step1, step2, step3;
    private View screenConnect, screenPlan, screenClean, screenRestore;
    private EditText host, port;
    private Button btnReconnect, btnFind, btnConnect, btnRemote, btnCheckAppUpdate;
    private Button btnDownloadLauncher, btnInstallApk, btnSelectRecommended, btnClean, btnRefresh;
    private Button btnCleanNow, btnBackToPlan, btnGoRestore;
    private Button btnEnableAll, btnExport, btnRestoreBackPlan;
    private ProgressBar connectProgress, cleanProgress;
    private TextView connectState, deviceInfo, planSummary, installState, keptTitle, cleanBody, cleanLog;
    private TextView cleanSelectedTitle, cleanSelectedBody;
    private TextView restoreInfo;
    private LinearLayout foundList, groupList, keptList, restoreList;

    private int currentStep = STEP_CONNECT;
    private Object backCallback33;
    private boolean backCallbackRegistered;

    private final Runnable connectWaitHint = () -> {
        if (isAlive() && connectProgress != null && connectProgress.getVisibility() == View.VISIBLE) {
            showConnectMessage("Menunggu persetujuan di TV. Bila muncul jendela “Izinkan debugging USB?”, centang “Selalu izinkan” lalu tekan OK di remote TV.");
        }
    };

    private boolean isAlive() {
        return !isFinishing() && !isDestroyed();
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        tv = new Tv(this);

        tvStatus = findViewById(R.id.tvStatus);
        btnReconnect = findViewById(R.id.btnReconnect);
        updateBanner = findViewById(R.id.updateBanner);
        updateBannerText = findViewById(R.id.updateBannerText);
        appVersionInfo = findViewById(R.id.appVersionInfo);
        btnCheckAppUpdate = findViewById(R.id.btnCheckAppUpdate);
        step0 = findViewById(R.id.step0);
        step1 = findViewById(R.id.step1);
        step2 = findViewById(R.id.step2);
        step3 = findViewById(R.id.step3);
        screenConnect = findViewById(R.id.screenConnect);
        screenPlan = findViewById(R.id.screenPlan);
        screenClean = findViewById(R.id.screenClean);
        screenRestore = findViewById(R.id.screenRestore);
        host = findViewById(R.id.host);
        port = findViewById(R.id.port);
        btnFind = findViewById(R.id.btnFind);
        btnConnect = findViewById(R.id.btnConnect);
        btnRemote = findViewById(R.id.btnRemote);
        btnDownloadLauncher = findViewById(R.id.btnDownloadLauncher);
        btnInstallApk = findViewById(R.id.btnInstallApk);
        btnSelectRecommended = findViewById(R.id.btnSelectRecommended);
        btnClean = findViewById(R.id.btnClean);
        btnRefresh = findViewById(R.id.btnRefresh);
        btnCleanNow = findViewById(R.id.btnCleanNow);
        btnBackToPlan = findViewById(R.id.btnBackToPlan);
        btnGoRestore = findViewById(R.id.btnGoRestore);
        btnEnableAll = findViewById(R.id.btnEnableAll);
        btnExport = findViewById(R.id.btnExport);
        btnRestoreBackPlan = findViewById(R.id.btnRestoreBackPlan);
        connectProgress = findViewById(R.id.connectProgress);
        cleanProgress = findViewById(R.id.cleanProgress);
        connectState = findViewById(R.id.connectState);
        deviceInfo = findViewById(R.id.deviceInfo);
        planSummary = findViewById(R.id.planSummary);
        installState = findViewById(R.id.installState);
        keptTitle = findViewById(R.id.keptTitle);
        cleanBody = findViewById(R.id.cleanBody);
        cleanLog = findViewById(R.id.cleanLog);
        cleanSelectedTitle = findViewById(R.id.cleanSelectedTitle);
        cleanSelectedBody = findViewById(R.id.cleanSelectedBody);
        restoreInfo = findViewById(R.id.restoreInfo);
        foundList = findViewById(R.id.foundList);
        groupList = findViewById(R.id.groupList);
        keptList = findViewById(R.id.keptList);
        restoreList = findViewById(R.id.restoreList);

        loadSavedTarget();
        renderOwnVersion();

        step0.setOnClickListener(v -> showStep(STEP_CONNECT));
        step1.setOnClickListener(v -> showStep(STEP_PLAN));
        step2.setOnClickListener(v -> showStep(STEP_CLEAN));
        step3.setOnClickListener(v -> showStep(STEP_RESTORE));

        btnConnect.setOnClickListener(v -> connect());
        btnRemote.setOnClickListener(v -> {
            // Hand the remote a ref-counted handle to the live connection when there is one; it
            // reconnects on its own Perangkat tab otherwise, seeded with the address typed here.
            RemoteActivity.sharedTv = tv.acquire();
            Intent i = new Intent(this, RemoteActivity.class);
            i.putExtra("host", host.getText().toString().trim());
            i.putExtra("port", port.getText().toString().trim());
            startActivity(i);
        });
        btnReconnect.setOnClickListener(v -> showStep(STEP_CONNECT));
        btnFind.setOnClickListener(v -> findTvs());
        btnCheckAppUpdate.setOnClickListener(v -> checkOwnUpdate(true));
        btnRefresh.setOnClickListener(v -> analyse());
        btnSelectRecommended.setOnClickListener(v -> selectRecommendedOnly());
        btnClean.setOnClickListener(v -> showStep(STEP_CLEAN));
        btnBackToPlan.setOnClickListener(v -> showStep(STEP_PLAN));
        btnGoRestore.setOnClickListener(v -> showStep(STEP_RESTORE));
        btnCleanNow.setOnClickListener(v -> confirmClean());
        btnDownloadLauncher.setOnClickListener(v -> installLauncherFromReleases());
        btnInstallApk.setOnClickListener(v -> pickApk());
        btnEnableAll.setOnClickListener(v -> restoreAll());
        btnExport.setOnClickListener(v -> shareScript());
        btnRestoreBackPlan.setOnClickListener(v -> showStep(STEP_PLAN));

        showStep(STEP_CONNECT);
        checkOwnUpdate(false);

        io.execute(() -> {
            try {
                Catalog c = Catalog.load(this);
                ui.post(() -> {
                    if (!isAlive()) return;
                    catalog = c;
                    if (currentStep == STEP_PLAN && tv.connected() && plan == null) {
                        analyse();
                    }
                });
            } catch (Throwable e) {
                ui.post(() -> {
                    if (isAlive()) toast("Daftar paket gagal dimuat: " + e.getMessage());
                });
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        syncConnectionHeader();
    }

    @Override
    protected void onDestroy() {
        unregisterBackCallback33();
        stopDiscovery();
        dismissActiveDialog();
        ui.removeCallbacksAndMessages(null);
        if (RemoteActivity.sharedTv == tv) {
            RemoteActivity.sharedTv = null;
            tv.release();
        }
        tv.release();
        io.shutdownNow();
        super.onDestroy();
    }

    private void stopDiscovery() {
        if (cancelDiscovery != null) {
            cancelDiscovery.run();
            cancelDiscovery = null;
        }
    }

    private void dismissActiveDialog() {
        if (activeDialog != null) {
            try {
                activeDialog.dismiss();
            } catch (Throwable ignored) {
            }
            activeDialog = null;
        }
    }

    private void loadSavedTarget() {
        SharedPreferences shared = getSharedPreferences(SHARED_PREFS, MODE_PRIVATE);
        SharedPreferences legacy = getPreferences(MODE_PRIVATE);
        String savedHost = shared.getString("host", "");
        if (savedHost.isEmpty()) {
            savedHost = legacy.getString("host", "");
        }
        int savedPort = shared.getInt("port", 5555);
        if (!savedHost.isEmpty()) {
            host.setText(savedHost);
        }
        port.setText(String.valueOf(savedPort > 0 ? savedPort : 5555));
    }

    private void saveTarget(String h, int p) {
        getPreferences(MODE_PRIVATE).edit().putString("host", h).apply();
        getSharedPreferences(SHARED_PREFS, MODE_PRIVATE).edit()
                .putString("host", h)
                .putInt("port", p)
                .apply();
    }

    /** Shortens the header model token so "Android 14" never clips on narrow 320–360dp headers. */
    static String compactHeaderStatus(String model, String androidVer) {
        String name = (model == null || model.isEmpty()) ? "TV Android" : model;
        if ("TV Android (Emulator)".equals(name)) {
            name = "TV Emulator";
        } else if (name.length() > 18) {
            name = name.substring(0, 17).trim() + "…";
        }
        String ver = (androidVer == null || androidVer.isEmpty()) ? "" : " · Android " + androidVer;
        return "● " + name + ver;
    }

    /** Full card device summary without redundant "Google" brand on generic Android TV / Emulator. */
    private String fullDeviceSummary() {
        String name = tv.model.isEmpty() ? "TV Android" : tv.model;
        String brand = tv.brandDisplay;
        boolean skipBrand = brand.isEmpty()
                || name.contains("Emulator")
                || "Google".equalsIgnoreCase(brand)
                || name.toLowerCase(Locale.ROOT).contains(brand.toLowerCase(Locale.ROOT));
        StringBuilder sb = new StringBuilder(name);
        if (!skipBrand) {
            sb.append(" · ").append(brand);
        }
        if (!tv.androidVersion.isEmpty()) {
            sb.append(" · Android ").append(tv.androidVersion);
        }
        return sb.toString();
    }

    private static String humanizeStoredTv(String stored) {
        if (stored == null || stored.isEmpty()) {
            return "";
        }
        return Tv.formatDeviceDisplayName("", "", stored, "");
    }

    private static String groupHumanSubtitle(String groupId) {
        if ("ads".equals(groupId)) return "Iklan & saran sponsor Beranda · Aman dinonaktifkan";
        if ("tracking".equals(groupId)) return "Analitik & telemetri latar · Aman dinonaktifkan";
        if ("extra".equals(groupId)) return "Aplikasi tambahan opsional · Nonaktifkan bila tak dipakai";
        return "Komponen bawaan jarang dipakai · Aman dinonaktifkan";
    }

    private void syncConnectionHeader() {
        if (tv != null && tv.connected()) {
            tvStatus.setText(compactHeaderStatus(tv.model, tv.androidVersion));
            tvStatus.setTextColor(getColor(R.color.ok));
            btnReconnect.setVisibility(View.VISIBLE);
            if (!tv.host.isEmpty() && host.getText().toString().trim().isEmpty()) {
                host.setText(tv.host);
                port.setText(String.valueOf(tv.port));
            }
        } else {
            tvStatus.setText("Belum tersambung ke TV");
            tvStatus.setTextColor(getColor(R.color.muted));
            btnReconnect.setVisibility(View.GONE);
        }
    }

    // --------------------------------------------------------- self-update check

    private Tv.AppVersion ownVersion() {
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            long code = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                    ? pi.getLongVersionCode() : pi.versionCode;
            return new Tv.AppVersion(pi.versionName, code);
        } catch (Throwable e) {
            return new Tv.AppVersion("1.4.0", 5);
        }
    }

    private void renderOwnVersion() {
        Tv.AppVersion v = ownVersion();
        appVersionInfo.setText("Swadaya App v" + v.name + " (build " + v.code + ")");
    }

    private void checkOwnUpdate(boolean manual) {
        if (manual) {
            btnCheckAppUpdate.setEnabled(false);
            btnCheckAppUpdate.setText("Memeriksa…");
        }
        final Tv.AppVersion current = ownVersion();
        io.execute(() -> {
            try {
                final AppUpdateCheck.Update upd = AppUpdateCheck.check(current.code, current.name);
                ui.post(() -> {
                    if (!isAlive()) return;
                    if (manual) {
                        btnCheckAppUpdate.setEnabled(true);
                        btnCheckAppUpdate.setText("Cek Pembaruan App");
                    }
                    if (upd != null) {
                        String sizePart = upd.apkSize > 0
                                ? " (" + LauncherApk.sizeText(upd.apkSize) + ")" : "";
                        updateBannerText.setText("Pembaruan Swadaya App v" + upd.versionName
                                + sizePart + " tersedia");
                        updateBanner.setVisibility(View.VISIBLE);
                        updateBanner.setOnClickListener(v -> openBrowser(upd.apkUrl));
                        if (manual) {
                            toast("Tersedia Swadaya App v" + upd.versionName + " — ketuk pengumuman di atas untuk mengunduh.");
                        }
                    } else {
                        updateBanner.setVisibility(View.GONE);
                        if (manual) {
                            toast("Swadaya App sudah memakai versi terbaru (v" + current.name + ").");
                        }
                    }
                });
            } catch (Throwable e) {
                ui.post(() -> {
                    if (!isAlive()) return;
                    if (manual) {
                        btnCheckAppUpdate.setEnabled(true);
                        btnCheckAppUpdate.setText("Cek Pembaruan App");
                        toast("Belum bisa memeriksa pembaruan: periksa koneksi internet HP.");
                    }
                });
            }
        });
    }

    private void openBrowser(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Throwable e) {
            toast("Buka di peramban: " + url);
        }
    }

    // ---------------------------------------------------------------- steps

    private void showStep(int step) {
        hideKeyboard();
        currentStep = step;
        screenConnect.setVisibility(step == STEP_CONNECT ? View.VISIBLE : View.GONE);
        screenPlan.setVisibility(step == STEP_PLAN ? View.VISIBLE : View.GONE);
        screenClean.setVisibility(step == STEP_CLEAN ? View.VISIBLE : View.GONE);
        screenRestore.setVisibility(step == STEP_RESTORE ? View.VISIBLE : View.GONE);
        TextView[] steps = {step0, step1, step2, step3};
        for (int i = 0; i < steps.length; i++) {
            boolean active = i == step;
            steps[i].setBackgroundResource(active ? R.drawable.bg_step_active : R.drawable.bg_step_idle);
            steps[i].setTextColor(getColor(active ? R.color.accent_light : R.color.muted));
            steps[i].setTypeface(null, active ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
        }
        if (step == STEP_PLAN) {
            if (tv.connected()) {
                analyse();
            } else {
                renderDisconnectedPlan();
            }
        } else if (step == STEP_RESTORE) {
            loadRestore();
        } else if (step == STEP_CLEAN) {
            renderCleanIntro();
        }
        syncBackCallback33();
    }

    private void syncBackCallback33() {
        if (Build.VERSION.SDK_INT < 33) {
            return;
        }
        boolean needCustomBack = currentStep > STEP_CONNECT;
        if (needCustomBack && !backCallbackRegistered) {
            if (backCallback33 == null) {
                backCallback33 = (OnBackInvokedCallback) () -> {
                    if (currentStep > STEP_CONNECT) {
                        showStep(currentStep - 1);
                    }
                };
            }
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT, (OnBackInvokedCallback) backCallback33);
            backCallbackRegistered = true;
        } else if (!needCustomBack && backCallbackRegistered) {
            unregisterBackCallback33();
        }
    }

    private void unregisterBackCallback33() {
        if (Build.VERSION.SDK_INT >= 33 && backCallbackRegistered && backCallback33 != null) {
            getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback((OnBackInvokedCallback) backCallback33);
            backCallbackRegistered = false;
        }
    }

    @Override
    @SuppressLint("GestureBackNavigation")
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (Build.VERSION.SDK_INT < 33 && currentStep > STEP_CONNECT) {
            showStep(currentStep - 1);
            return;
        }
        super.onBackPressed();
    }

    // ------------------------------------------------------------- connect

    private void showConnectMessage(String msg) {
        if (msg == null || msg.isEmpty()) {
            connectState.setText("");
            connectState.setVisibility(View.GONE);
        } else {
            connectState.setText(msg);
            connectState.setVisibility(View.VISIBLE);
        }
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

    private void connect() {
        String h = host.getText().toString().trim();
        if (h.isEmpty()) {
            toast("Isi alamat IP TV terlebih dulu.");
            host.requestFocus();
            return;
        }
        hideKeyboard();
        int portNo = Tv.parsePort(port.getText().toString());
        if (portNo < 0) {
            toast("Port ADB harus berupa angka antara 1 sampai 65535 (umumnya 5555).");
            port.requestFocus();
            return;
        }
        ui.removeCallbacks(connectWaitHint);
        btnConnect.setEnabled(false);
        connectProgress.setVisibility(View.VISIBLE);
        showConnectMessage("Menyambungkan ke " + h + ":" + portNo + "…");
        ui.postDelayed(connectWaitHint, 8000);

        io.execute(() -> {
            try {
                tv.connect(h, portNo);
                saveTarget(h, portNo);
                final String model = tv.model;
                ui.post(() -> {
                    if (!isAlive()) return;
                    ui.removeCallbacks(connectWaitHint);
                    syncConnectionHeader();
                    btnConnect.setEnabled(true);
                    connectProgress.setVisibility(View.GONE);
                    showConnectMessage("Tersambung ke " + model + ".");
                    toast("Tersambung ke " + model);
                    showStep(STEP_PLAN);
                });
            } catch (Throwable e) {
                final String why = explainConnect(e, portNo);
                tv.close();
                ui.post(() -> {
                    if (!isAlive()) return;
                    ui.removeCallbacks(connectWaitHint);
                    syncConnectionHeader();
                    btnConnect.setEnabled(true);
                    connectProgress.setVisibility(View.GONE);
                    showConnectMessage(why);
                });
            }
        });
    }

    private String explainConnect(Throwable e, int portNo) {
        String m = e.getMessage() == null ? e.toString() : e.getMessage();
        String low = m.toLowerCase(Locale.ROOT);
        if (low.contains("refused") || low.contains("econnrefused")) {
            return "Port " + portNo + " tertutup di TV. Buka Opsi Pengembang di TV, nyalakan Debugging USB serta Debugging jaringan (ADB over network), lalu coba lagi.";
        }
        if (low.contains("timeout") || low.contains("timed out")) {
            return "TV tidak merespons. Pastikan HP dan TV berada di jaringan Wi-Fi yang sama, alamat IP benar, dan layar TV menyala untuk menerima izin debugging.";
        }
        if (low.contains("auth") || low.contains("unable to authenticate")) {
            return "Kunci ADB ditolak oleh TV. Di TV, buka Opsi Pengembang → Cabut otorisasi debugging USB (Revoke USB debugging authorizations), lalu sambungkan kembali.";
        }
        return "Gagal menyambung: " + m;
    }

    private void findTvs() {
        hideKeyboard();
        stopDiscovery();
        btnFind.setEnabled(false);
        btnFind.setText("Mencari…");
        foundList.removeAllViews();
        TextView searching = new TextView(this);
        searching.setText("Memindai perangkat Android TV di jaringan Wi-Fi ini…");
        searching.setTextColor(getColor(R.color.muted));
        searching.setTextSize(13f);
        searching.setPadding(8, 4, 8, 8);
        foundList.addView(searching);
        cancelDiscovery = TvFinder.discover(this, new TvFinder.Listener() {
            @Override
            public void onFound(String name, String hostAddr, int p) {
                ui.post(() -> {
                    if (!isAlive()) return;
                    if (foundList.getChildCount() == 1 && foundList.getChildAt(0) == searching) {
                        foundList.removeAllViews();
                    }
                    View row = getLayoutInflater().inflate(R.layout.row_device, foundList, false);
                    TextView n = row.findViewById(R.id.name);
                    TextView a = row.findViewById(R.id.addr);
                    n.setText(Tv.formatDeviceDisplayName("", name, "", ""));
                    a.setText(hostAddr + ":" + p);
                    row.setOnClickListener(v -> {
                        host.setText(hostAddr);
                        port.setText(String.valueOf(p));
                        toast("Alamat TV dipilih — menyambungkan…");
                        connect();
                    });
                    foundList.addView(row);
                });
            }

            @Override
            public void onFinished() {
                ui.post(() -> {
                    if (!isAlive()) return;
                    cancelDiscovery = null;
                    btnFind.setEnabled(true);
                    btnFind.setText("Cari TV");
                    if (foundList.getChildCount() == 0
                            || (foundList.getChildCount() == 1 && foundList.getChildAt(0) == searching)) {
                        foundList.removeAllViews();
                        TextView none = new TextView(MainActivity.this);
                        none.setText("Belum ada TV yang mengumumkan layanan ADB otomatis di Wi-Fi ini. Ketik alamat IPv4 TV secara manual (lihat Pengaturan → Jaringan & Internet di TV).");
                        none.setTextColor(getColor(R.color.muted));
                        none.setTextSize(13f);
                        none.setPadding(8, 4, 8, 8);
                        foundList.addView(none);
                    }
                });
            }
        });
    }

    // -------------------------------------------------------------- analyse

    private void renderDisconnectedPlan() {
        deviceInfo.setText("Belum tersambung ke TV");
        planSummary.setText("Sambungkan HP ke TV pada langkah 1 (Sambung) agar aplikasi dapat membaca paket bawaan dan menyiapkan rencana yang aman.");
        btnSelectRecommended.setEnabled(false);
        btnClean.setEnabled(false);
    }

    /** True for conservative categories safe to pre-check; false for optional "extra" apps. */
    static boolean isRecommendedGroup(String groupId) {
        return !"extra".equals(groupId);
    }

    private void selectRecommendedOnly() {
        if (plan == null) {
            return;
        }
        selectedPkgs.clear();
        for (Planner.Item item : plan.items) {
            if (isRecommendedGroup(item.group)) {
                selectedPkgs.add(item.pkg);
            }
        }
        for (GroupUi gui : groupUis) {
            syncGroupUi(gui);
        }
        updateSummary();
        toast("Dipilih kategori yang disarankan (iklan, pelacakan, aplikasi bawaan).");
    }

    private void analyse() {
        if (!tv.connected()) {
            renderDisconnectedPlan();
            return;
        }
        if (catalog == null) {
            planSummary.setText("Katalog paket sedang dimuat, tunggu sebentar…");
            return;
        }
        btnSelectRecommended.setEnabled(false);
        planSummary.setText("Membaca daftar aplikasi & pengaman Beranda di " + tv.model + "…");
        groupList.removeAllViews();
        keptList.removeAllViews();
        io.execute(() -> {
            try {
                List<String> enabled = tv.enabledPackages();
                List<String> disabled = tv.disabledPackages();
                List<String> claims = tv.homeClaims();
                String home = tv.homeOwner();
                String keyboard = tv.keyboardPackage();
                Tv.AppVersion swadayaVer = tvVersion();
                Planner p = Planner.build(catalog, enabled, disabled, tv.brand, home, claims, keyboard);
                ui.post(() -> {
                    if (!isAlive()) return;
                    plan = p;
                    if (swadayaVer != null && installState.getText().length() == 0) {
                        setInstallMessage("SwadayaTV terpasang di TV: v" + swadayaVer.text() + ".");
                    }
                    renderPlan();
                    if (currentStep == STEP_CLEAN) {
                        renderCleanIntro();
                    }
                });
            } catch (Throwable e) {
                ui.post(() -> {
                    if (isAlive()) planSummary.setText("Gagal membaca isi TV: " + e.getMessage());
                });
            }
        });
    }

    private void renderPlan() {
        if (plan == null) {
            return;
        }
        btnSelectRecommended.setEnabled(!plan.items.isEmpty());
        btnClean.setEnabled(true);
        deviceInfo.setText(fullDeviceSummary());

        // Non-destructive defaults: new items in conservative categories (ads, tracking, bloat)
        // start checked; optional extras (voice assistant, YouTube Music/Kids, Prime Video) start
        // unchecked so users never disable wanted extras accidentally.
        Set<String> current = new LinkedHashSet<>();
        for (Planner.Item i : plan.items) {
            current.add(i.pkg);
        }
        selectedPkgs.retainAll(current);
        for (Planner.Item item : plan.items) {
            if (seenPkgs.add(item.pkg) && isRecommendedGroup(item.group)) {
                selectedPkgs.add(item.pkg);
            }
        }

        groupList.removeAllViews();
        groupUis.clear();
        for (Catalog.Group g : catalog.groups) {
            final List<Planner.Item> items = plan.byGroup.get(g.id);
            if (items == null || items.isEmpty()) {
                continue;
            }
            final GroupUi gui = new GroupUi();
            gui.group = g;
            gui.items = items;
            View card = getLayoutInflater().inflate(R.layout.row_group_card, groupList, false);
            gui.groupCheck = card.findViewById(R.id.check);
            TextView name = card.findViewById(R.id.name);
            TextView badge = card.findViewById(R.id.badge);
            gui.desc = card.findViewById(R.id.desc);
            name.setText(g.name);
            boolean rec = isRecommendedGroup(g.id);
            badge.setText(rec ? "Disarankan" : "Opsional");
            badge.setBackgroundResource(rec ? R.drawable.bg_badge_rec : R.drawable.bg_badge_opt);
            badge.setTextColor(getColor(rec ? R.color.ok : R.color.muted));
            gui.groupCheck.setContentDescription("Pilih kategori " + g.name);
            gui.groupCheck.setOnClickListener(v -> {
                boolean all = true;
                for (Planner.Item i : gui.items) {
                    if (!selectedPkgs.contains(i.pkg)) {
                        all = false;
                        break;
                    }
                }
                for (Planner.Item i : gui.items) {
                    if (all) {
                        selectedPkgs.remove(i.pkg);
                    } else {
                        selectedPkgs.add(i.pkg);
                    }
                }
                syncGroupUi(gui);
                updateSummary();
            });
            card.findViewById(R.id.header).setOnClickListener(v -> gui.groupCheck.performClick());

            LinearLayout apps = card.findViewById(R.id.apps);
            String humanSub = groupHumanSubtitle(g.id);
            for (final Planner.Item item : items) {
                View row = getLayoutInflater().inflate(R.layout.row_app, apps, false);
                ((TextView) row.findViewById(R.id.name)).setText(item.name);
                ((TextView) row.findViewById(R.id.pkg)).setText(humanSub);
                CheckBox itemCheck = row.findViewById(R.id.check);
                itemCheck.setContentDescription("Pilih " + item.name);
                gui.itemChecks.add(itemCheck);
                itemCheck.setOnCheckedChangeListener((b, checked) -> {
                    if (syncingChecks) {
                        return;
                    }
                    if (checked) {
                        selectedPkgs.add(item.pkg);
                    } else {
                        selectedPkgs.remove(item.pkg);
                    }
                    syncGroupUi(gui);
                    updateSummary();
                });
                row.setOnClickListener(v -> itemCheck.performClick());
                row.setOnLongClickListener(v -> {
                    toast(item.name + " · ID paket: " + item.pkg);
                    return true;
                });
                apps.addView(row);
            }
            groupUis.add(gui);
            groupList.addView(card);
            syncGroupUi(gui);
        }
        updateSummary();

        keptList.removeAllViews();
        for (Planner.Kept k : plan.kept) {
            View row = getLayoutInflater().inflate(R.layout.row_item, keptList, false);
            ((TextView) row.findViewById(R.id.name)).setText(k.name);
            ((TextView) row.findViewById(R.id.pkg)).setText("Tetap aktif · " + k.why);
            row.setOnLongClickListener(v -> {
                toast(k.name + " · ID paket: " + k.pkg);
                return true;
            });
            keptList.addView(row);
        }
        keptTitle.setText("Tetap Dijaga & Tidak Disentuh · " + plan.kept.size());
    }

    /** Refresh one category card (group tick, per-app ticks, "x dari y dipilih") from the model. */
    private void syncGroupUi(GroupUi gui) {
        int selected = 0;
        for (Planner.Item i : gui.items) {
            if (selectedPkgs.contains(i.pkg)) {
                selected++;
            }
        }
        syncingChecks = true;
        gui.groupCheck.setChecked(selected == gui.items.size());
        for (int idx = 0; idx < gui.items.size(); idx++) {
            gui.itemChecks.get(idx).setChecked(selectedPkgs.contains(gui.items.get(idx).pkg));
        }
        syncingChecks = false;
        gui.desc.setText(selected + " dari " + gui.items.size() + " dipilih · " + gui.group.desc);
    }

    private void updateSummary() {
        if (plan == null) {
            return;
        }
        int count = plan.itemsForPkgs(selectedPkgs).size();
        if (plan.items.isEmpty()) {
            planSummary.setText("TV ini sudah bersih — tidak ada iklan atau bloatware aktif yang perlu dinonaktifkan.");
        } else if (count == 0) {
            planSummary.setText("Belum ada aplikasi yang dicentang. Pilih minimal satu aplikasi bila ingin menonaktifkan bloatware.");
        } else {
            planSummary.setText(count + " aplikasi siap dinonaktifkan dengan aman (tanpa penghapusan permanen, 100% bisa dipulihkan).");
        }
    }

    // ---------------------------------------------------------------- clean

    private void renderCleanIntro() {
        if (plan == null || !tv.connected()) {
            cleanBody.setText("Sambungkan HP ke TV pada langkah 1 dan tinjau rencana di langkah 2 (Analisa) sebelum membersihkan.");
            cleanSelectedTitle.setText("DAFTAR APLIKASI TERPILIH");
            cleanSelectedBody.setText("Belum ada koneksi TV aktif. Kembali ke langkah Sambung untuk terhubung ke TV.");
            btnCleanNow.setEnabled(false);
            return;
        }
        List<Planner.Item> items = plan.itemsForPkgs(selectedPkgs);
        btnCleanNow.setEnabled(!items.isEmpty());
        StringBuilder sb = new StringBuilder();
        sb.append(items.size()).append(" aplikasi akan dinonaktifkan untuk pengguna utama pada ")
                .append(tv.model).append(".\n\n");
        if (items.isEmpty()) {
            sb.append("Belum ada aplikasi yang dipilih. Ketuk tombol di bawah untuk kembali ke langkah 2 (Analisa) dan memilih aplikasi yang ingin dinonaktifkan.");
            cleanSelectedTitle.setText("DAFTAR APLIKASI TERPILIH · 0");
            cleanSelectedBody.setText("Tidak ada aplikasi yang dicentang saat ini.");
        } else {
            sb.append("Komponen penting tetap aman: Wi-Fi, Play Store, Pengaturan TV, papan ketik aktif, dan masukan HDMI/TV. ")
                    .append("Beranda bawaan hanya ikut dinonaktifkan bila SwadayaTV (atau launcher lain) sudah siap menggantikannya.\n\n")
                    .append("Setiap perubahan dicatat di HP ini agar bisa diaktifkan kembali kapan saja dari langkah 4 (Pulihkan).");
            cleanSelectedTitle.setText("DAFTAR APLIKASI TERPILIH · " + items.size());
            StringBuilder listSb = new StringBuilder();
            int limit = Math.min(items.size(), 12);
            for (int i = 0; i < limit; i++) {
                if (i > 0) listSb.append('\n');
                listSb.append("• ").append(items.get(i).name);
            }
            if (items.size() > limit) {
                listSb.append("\n• …dan ").append(items.size() - limit).append(" aplikasi lainnya");
            }
            cleanSelectedBody.setText(listSb.toString());
        }
        cleanBody.setText(sb);
    }

    private void confirmClean() {
        if (plan == null || !tv.connected()) {
            return;
        }
        List<Planner.Item> items = plan.itemsForPkgs(selectedPkgs);
        if (items.isEmpty()) {
            toast("Pilih minimal satu aplikasi di langkah Analisa.");
            return;
        }
        dismissActiveDialog();
        activeDialog = new AlertDialog.Builder(this)
                .setTitle("Nonaktifkan " + items.size() + " aplikasi di " + tv.model + "?")
                .setMessage("Semua perubahan hanya menonaktifkan paket (tidak ada yang dihapus permanen) dan dapat dipulihkan kapan saja dari aplikasi ini.")
                .setNegativeButton("Batal", null)
                .setPositiveButton("Nonaktifkan", (d, w) -> runClean(items))
                .show();
    }

    private void runClean(List<Planner.Item> items) {
        btnCleanNow.setEnabled(false);
        cleanLog.setText("");
        cleanLog.setVisibility(View.VISIBLE);
        cleanProgress.setIndeterminate(false);
        cleanProgress.setProgress(0);
        final int total = items.size();
        io.execute(() -> {
            int done = 0;
            int failed = 0;
            for (Planner.Item item : items) {
                try {
                    boolean ok = tv.disable(item.pkg);
                    if (ok) {
                        RestoreStore.add(this, item.pkg, item.name, tv.model);
                        log("✓ " + item.name + " berhasil dinonaktifkan");
                    } else {
                        failed++;
                        log("✗ " + item.name + " (ditolak sistem TV)");
                    }
                } catch (Throwable e) {
                    failed++;
                    log("✗ " + item.name + " (" + e.getMessage() + ")");
                }
                done++;
                final int pct = total == 0 ? 100 : done * 100 / total;
                ui.post(() -> {
                    if (isAlive()) cleanProgress.setProgress(pct);
                });
            }
            final int okCount = total - failed;
            final int failedCount = failed;
            ui.post(() -> {
                if (!isAlive()) return;
                log("");
                log("Selesai: " + okCount + " aplikasi dinonaktifkan, " + failedCount + " gagal.");
                log("Buka langkah 4 (Pulihkan) kapan saja bila ingin mengaktifkan kembali.");
                analyse();
            });
        });
    }

    private void log(String line) {
        ui.post(() -> {
            if (!isAlive()) return;
            cleanLog.setVisibility(View.VISIBLE);
            cleanLog.append(line + "\n");
        });
    }

    // -------------------------------------------------------------- restore

    private void loadRestore() {
        // Immediately disable bulk restore actions while reading state so the primary button
        // never appears active/orange when history is empty or still loading.
        btnEnableAll.setEnabled(false);
        btnExport.setEnabled(false);

        if (!tv.connected()) {
            List<RestoreStore.Entry> saved = RestoreStore.all(this);
            restoreList.removeAllViews();
            for (RestoreStore.Entry e : saved) {
                View row = getLayoutInflater().inflate(R.layout.row_restore, restoreList, false);
                String humanTv = humanizeStoredTv(e.tv);
                String sub = (humanTv.isEmpty() ? "Tersimpan di HP ini" : "Perangkat: " + humanTv)
                        + " · Sambungkan TV untuk memulihkan";
                ((TextView) row.findViewById(R.id.name)).setText(e.name.isEmpty() ? "Aplikasi sistem TV" : e.name);
                ((TextView) row.findViewById(R.id.pkg)).setText(sub);
                row.setOnLongClickListener(v -> {
                    toast(e.name + " · ID paket: " + e.pkg);
                    return true;
                });
                Button action = row.findViewById(R.id.action);
                action.setEnabled(false);
                restoreList.addView(row);
            }
            btnEnableAll.setEnabled(false);
            btnExport.setEnabled(!saved.isEmpty());
            restoreInfo.setText(saved.isEmpty()
                    ? "Belum ada riwayat penonaktifan di HP ini. Sambungkan ke TV pada langkah 1 untuk mulai memeriksa TV."
                    : saved.size() + " perubahan tersimpan di HP ini. Sambungkan ke TV untuk memulihkan langsung, atau bagikan skrip pemulihan di bawah.");
            return;
        }
        restoreInfo.setText("Membaca status aplikasi di " + tv.model + "…");
        io.execute(() -> {
            try {
                List<String> disabled = tv.disabledPackages();
                List<RestoreStore.Entry> mine = RestoreStore.forTv(this, tv.model, tv.rawModel);
                ui.post(() -> {
                    if (!isAlive()) return;
                    restoreList.removeAllViews();
                    int shown = 0;
                    for (RestoreStore.Entry e : mine) {
                        boolean isOff = disabled.contains(e.pkg);
                        String state = isOff
                                ? "Status di TV: Nonaktif · Ketuk Pulihkan untuk mengaktifkan"
                                : "Status di TV: Sudah aktif kembali";
                        View row = getLayoutInflater().inflate(R.layout.row_restore, restoreList, false);
                        ((TextView) row.findViewById(R.id.name)).setText(e.name.isEmpty() ? "Aplikasi sistem TV" : e.name);
                        ((TextView) row.findViewById(R.id.pkg)).setText(state);
                        row.setOnLongClickListener(v -> {
                            toast(e.name + " · ID paket: " + e.pkg);
                            return true;
                        });
                        Button action = row.findViewById(R.id.action);
                        action.setOnClickListener(v -> restoreOne(e, action));
                        restoreList.addView(row);
                        shown++;
                    }
                    restoreInfo.setText(shown == 0
                            ? "Belum ada aplikasi yang dinonaktifkan lewat Swadaya App pada " + tv.model + ". Tombol pemulihan akan aktif otomatis setelah Anda menonaktifkan bloatware."
                            : shown + " aplikasi tercatat untuk " + tv.model + ". Ketuk Pulihkan pada satu baris atau pulihkan semuanya sekaligus.");
                    btnEnableAll.setEnabled(shown > 0);
                    btnExport.setEnabled(shown > 0);
                });
            } catch (Throwable e) {
                ui.post(() -> {
                    if (!isAlive()) return;
                    btnEnableAll.setEnabled(false);
                    btnExport.setEnabled(false);
                    restoreInfo.setText("Gagal membaca TV: " + e.getMessage());
                });
            }
        });
    }

    private void restoreOne(RestoreStore.Entry e, Button action) {
        action.setEnabled(false);
        io.execute(() -> {
            try {
                if (!tv.enable(e.pkg)) {
                    throw new Exception("TV menolak perintah pengaktifan");
                }
                RestoreStore.remove(this, e.pkg, tv.model, tv.rawModel);
                ui.post(() -> {
                    if (!isAlive()) return;
                    toast(e.name + " berhasil diaktifkan kembali");
                    loadRestore();
                });
            } catch (Throwable ex) {
                ui.post(() -> {
                    if (!isAlive()) return;
                    action.setEnabled(true);
                    toast("Gagal memulihkan: " + ex.getMessage());
                });
            }
        });
    }

    private void restoreAll() {
        if (!tv.connected()) {
            toast("Sambungkan ke TV terlebih dulu.");
            return;
        }
        List<RestoreStore.Entry> mine = RestoreStore.forTv(this, tv.model, tv.rawModel);
        if (mine.isEmpty()) {
            btnEnableAll.setEnabled(false);
            return;
        }
        btnEnableAll.setEnabled(false);
        io.execute(() -> {
            int ok = 0;
            int failed = 0;
            for (RestoreStore.Entry e : mine) {
                try {
                    if (tv.enable(e.pkg)) {
                        RestoreStore.remove(this, e.pkg, tv.model, tv.rawModel);
                        ok++;
                    } else {
                        failed++;
                    }
                } catch (Throwable ignored) {
                    failed++;
                }
            }
            final int done = ok;
            final int left = failed;
            ui.post(() -> {
                if (!isAlive()) return;
                toast(left == 0 ? done + " aplikasi berhasil dipulihkan"
                        : done + " dipulihkan, " + left + " gagal");
                loadRestore();
            });
        });
    }

    private void shareScript() {
        String h = !tv.host.isEmpty() ? tv.host : host.getText().toString().trim();
        int p = tv.connected() ? tv.port : Tv.parsePort(port.getText().toString());
        String script = RestoreStore.script(this, h, p > 0 ? p : 5555, tv.model, tv.rawModel);
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType("text/plain");
        i.putExtra(Intent.EXTRA_SUBJECT, "Skrip pemulihan Swadaya App");
        i.putExtra(Intent.EXTRA_TEXT, script);
        startActivity(Intent.createChooser(i, "Bagikan skrip pemulihan"));
    }

    // ---------------------------------------------------------- launcher APK

    private void setInstallMessage(String msg) {
        if (msg == null || msg.isEmpty()) {
            installState.setText("");
            installState.setVisibility(View.GONE);
        } else {
            installState.setText(msg);
            installState.setVisibility(View.VISIBLE);
        }
    }

    /** Fetches the newest tvhome APK from the official site / Releases and installs it on the TV. */
    private void installLauncherFromReleases() {
        if (!tv.connected()) {
            toast("Sambungkan ke TV pada langkah 1 terlebih dulu.");
            return;
        }
        btnDownloadLauncher.setEnabled(false);
        btnInstallApk.setEnabled(false);
        setInstallMessage("Memeriksa rilis SwadayaTV terbaru…");
        io.execute(() -> {
            File apk = new File(getCacheDir(), "swadayatv-download.apk");
            try {
                Tv.AppVersion onTv = tvVersion();
                ui.post(() -> {
                    if (!isAlive()) return;
                    setInstallMessage((onTv == null
                            ? "SwadayaTV belum terpasang di TV."
                            : "SwadayaTV di TV saat ini: " + onTv.text() + ".")
                            + " Mengambil info rilis terbaru…");
                });
                LauncherApk.Release release = LauncherApk.latest();
                ui.post(() -> {
                    if (isAlive()) {
                        setInstallMessage("Mengunduh " + release.asset
                                + " (" + LauncherApk.sizeText(release.size) + ")…");
                    }
                });
                LauncherApk.download(release, apk, percent -> ui.post(() -> {
                    if (isAlive()) {
                        setInstallMessage("Mengunduh " + release.asset + " · " + percent + "%");
                    }
                }));
                ui.post(() -> {
                    if (isAlive()) {
                        setInstallMessage("Memasang SwadayaTV "
                                + (release.version.isEmpty() ? "" : release.version + " ")
                                + "& mengatur izin fitur di TV…");
                    }
                });
                String done = installToTv(apk, true);
                ui.post(() -> {
                    if (!isAlive()) return;
                    setInstallMessage(done);
                    analyse(); // refresh Home-replacement protection immediately
                });
            } catch (Throwable e) {
                String why = e.getMessage() == null ? e.toString() : e.getMessage();
                ui.post(() -> {
                    if (isAlive()) {
                        setInstallMessage("Gagal mengunduh/memasang: " + why
                                + " Bila internet terbatas, gunakan tombol Pasang dari Berkas APK di HP.");
                    }
                });
            } finally {
                //noinspection ResultOfMethodCallIgnored
                apk.delete();
                ui.post(() -> {
                    if (!isAlive()) return;
                    btnDownloadLauncher.setEnabled(true);
                    btnInstallApk.setEnabled(true);
                });
            }
        });
    }

    /**
     * Installs SwadayaTV on the TV, grants its optional ADB permissions (Now Playing, Penjaga
     * layar, Remote HP, Paling sering dipakai), sets it as Home, and compares versions.
     */
    private String installToTv(File apk, boolean fromReleases) throws Exception {
        Tv.AppVersion apkVersion = apkVersion(apk);
        Tv.AppVersion before = tvVersion();
        tv.installApk(apk);
        tv.grantSwadayaPermissions();
        String home;
        try {
            tv.setSwadayaHome();
            home = "SwadayaTV berhasil dipasang, izin fitur telah diaktifkan, dan sudah dijadikan Beranda TV.";
        } catch (Throwable e) {
            home = "SwadayaTV berhasil dipasang. Tekan tombol Beranda (Home) di remote TV, pilih SwadayaTV, lalu pilih Selalu.";
        }
        return home + "\n\n"
                + versionReport(apkVersion, fromReleases ? "Rilis terbaru" : "Berkas APK", before, tvVersion());
    }

    /** "TV vs. the APK just installed", in three short lines. */
    private String versionReport(Tv.AppVersion apk, String apkLabel, Tv.AppVersion before, Tv.AppVersion after) {
        if (after == null) {
            return "Versi SwadayaTV di TV tidak terbaca (launcher belum ditemukan di TV).";
        }
        StringBuilder sb = new StringBuilder("SwadayaTV di TV: ").append(after.text());
        if (apk == null) {
            return sb.append("\nVersi berkas APK tidak terbaca.").toString();
        }
        sb.append('\n').append(apkLabel).append(": ").append(apk.text());
        if (!sameVersion(after, apk)) {
            return sb.append("\nTV belum memakai versi berkas tersebut. Coba ulangi pemasangan.").toString();
        }
        sb.append("\nTV sudah memakai versi terbaru.");
        if (before != null && !sameVersion(before, after)) {
            sb.append(" Diperbarui dari ").append(before.text()).append('.');
        }
        return sb.toString();
    }

    /** Version codes are the real order; version names are the fallback when one is missing. */
    private static boolean sameVersion(Tv.AppVersion a, Tv.AppVersion b) {
        if (a == null || b == null) {
            return false;
        }
        if (a.code > 0 && b.code > 0) {
            return a.code == b.code;
        }
        return !a.name.isEmpty() && a.name.equals(b.name);
    }

    /** The version inside the APK file itself, or null when it can't be read. */
    private Tv.AppVersion apkVersion(File apk) {
        try {
            PackageInfo info = getPackageManager().getPackageArchiveInfo(apk.getAbsolutePath(), 0);
            if (info == null) {
                return null;
            }
            long code = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                    ? info.getLongVersionCode() : info.versionCode;
            return new Tv.AppVersion(info.versionName, code);
        } catch (Throwable e) {
            return null;
        }
    }

    /** The version on the TV, or null when it isn't installed or can't be read. */
    private Tv.AppVersion tvVersion() {
        try {
            return tv.installedVersion(Tv.SWADAYA_TV);
        } catch (Throwable e) {
            return null;
        }
    }

    private void pickApk() {
        if (!tv.connected()) {
            toast("Sambungkan ke TV pada langkah 1 terlebih dulu.");
            return;
        }
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/vnd.android.package-archive");
        try {
            startActivityForResult(i, REQ_APK);
        } catch (Throwable e) {
            toast("Tidak ada aplikasi pemilih berkas di HP ini.");
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_APK || resultCode != RESULT_OK || data == null || data.getData() == null) {
            return;
        }
        Uri uri = data.getData();
        setInstallMessage("Menyalin berkas APK…");
        btnDownloadLauncher.setEnabled(false);
        btnInstallApk.setEnabled(false);
        io.execute(() -> {
            File apk = new File(getCacheDir(), "swadayatv-manual.apk");
            try {
                long copied = 0;
                try (InputStream in = getContentResolver().openInputStream(uri);
                     OutputStream out = new FileOutputStream(apk)) {
                    if (in == null) {
                        throw new Exception("Berkas APK tidak bisa dibaca.");
                    }
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        copied += n;
                        if (copied > LauncherApk.MAX_APK_BYTES) {
                            throw new Exception("Berkas APK melebihi batas aman 200 MB.");
                        }
                        out.write(buf, 0, n);
                    }
                }
                ui.post(() -> {
                    if (isAlive()) setInstallMessage("Memasang berkas APK ke TV…");
                });
                String msg = installToTv(apk, false);
                ui.post(() -> {
                    if (!isAlive()) return;
                    setInstallMessage(msg);
                    analyse();
                });
            } catch (Throwable e) {
                ui.post(() -> {
                    if (isAlive()) setInstallMessage("Gagal memasang APK: " + e.getMessage());
                });
            } finally {
                //noinspection ResultOfMethodCallIgnored
                apk.delete();
                ui.post(() -> {
                    if (!isAlive()) return;
                    btnDownloadLauncher.setEnabled(true);
                    btnInstallApk.setEnabled(true);
                });
            }
        });
    }

    // ------------------------------------------------------------------ misc

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
    }
}
