package com.a2studio.aeroroot;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Main screen: wires the AEROROOT UI to the root engine, game library and tweaks. */
public class MainActivity extends Activity implements RootView.Host, GamesView.Host, TweaksView.Host {
    private AdbBridge adb;
    private RootEngine engine;
    private ExecutorService io;
    private SharedPreferences prefs;

    private RootView rootView;
    private GamesView gamesView;
    private TweaksView tweaksView;
    private ConsoleView consoleView;
    private final View[] screens = new View[4];
    private final TextView[] tabViews = new TextView[4];
    private FrameLayout content;
    private TextView headerPill;
    private View tabIndicator;
    private LinearLayout tabRow;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private Runnable statusLoop;
    private int activeTab = -1;
    private boolean resumed = false;
    private boolean autoConnectTried = false;

    private volatile boolean busy = false;
    private volatile boolean launchBusy = false;
    private volatile boolean statusInFlight = false;
    private volatile boolean appsLoading = false;
    private volatile boolean appsLoaded = false;
    private volatile boolean lightBusy = false;
    private volatile boolean lightStatusInFlight = false;
    private volatile boolean lightAutoTried = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        immersive();
        adb = AdbBridge.get(this);
        prefs = getSharedPreferences("aeroroot", MODE_PRIVATE);
        io = Executors.newCachedThreadPool();
        buildUi();

        rootView.setSnapshot(prefs.getString("last_device", ""), prefs.getString("last_build", ""),
                prefs.getString("last_kernel", ""), prefs.getString("last_model", Build.MODEL));
        rootView.setConnectPort(prefs.getString("adb_port", "5555"));
        rootView.setRootState(false, null, "", false, "");
        tweaksView.setRainbowOn(prefs.getBoolean("rainbow_light", false));
        tweaksView.setLightStatus("OFF", false);
        LogBus.accent("app", "AEROROOT ready.");

        statusLoop = new Runnable() {
            @Override
            public void run() {
                if (!resumed) return;
                if (!statusInFlight) {
                    statusInFlight = true;
                    io.execute(MainActivity.this::probeStatus);
                }
                ui.postDelayed(this, 4500L);
            }
        };
        selectTab(0);
    }

    private void immersive() {
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) immersive();
    }

    private void ui(Runnable r) {
        if (isFinishing() || isDestroyed()) return;
        runOnUiThread(() -> {
            if (!isFinishing() && !isDestroyed()) r.run();
        });
    }

    private void toast(String msg) {
        if (isFinishing() || isDestroyed()) return;
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    private void buildUi() {
        FrameLayout root = new FrameLayout(this);
        root.addView(new AeroBackgroundView(this),
                new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        root.addView(page, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // Header
        LinearLayout header = Ui.row(this);
        header.setPadding(Ui.dp(this, 26), Ui.dp(this, 10), Ui.dp(this, 26), Ui.dp(this, 2));
        TextView mark = Ui.title(this, "AR", 16f, Ui.DARK_TEXT);
        mark.setGravity(Gravity.CENTER);
        mark.setBackground(Ui.gradient(Ui.CYAN, Ui.VIOLET, 14, this));
        header.addView(mark, new LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 44)));
        LinearLayout brand = new LinearLayout(this);
        brand.setOrientation(LinearLayout.VERTICAL);
        brand.setPadding(Ui.dp(this, 12), 0, 0, 0);
        TextView title = Ui.title(this, "AEROROOT", 19f, Ui.TEXT);
        title.setLetterSpacing(0.04f);
        brand.addView(title);
        brand.addView(Ui.eyebrow(this, "QUEST ROOT STUDIO", Ui.CYAN));
        header.addView(brand, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        header.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        headerPill = Ui.pill(this, "OFFLINE", Ui.MUTED);
        header.addView(headerPill);
        Ui.add(page, header, -1, 58);

        // Tabs with a sliding indicator
        FrameLayout tabWrap = new FrameLayout(this);
        tabWrap.setPadding(Ui.dp(this, 22), Ui.dp(this, 2), Ui.dp(this, 22), Ui.dp(this, 8));
        tabIndicator = new View(this);
        tabIndicator.setBackground(Ui.tabIndicatorBg(this));
        FrameLayout.LayoutParams indLp = new FrameLayout.LayoutParams(0, Ui.dp(this, 38));
        indLp.gravity = Gravity.TOP | Gravity.START;
        indLp.topMargin = Ui.dp(this, 3);
        tabWrap.addView(tabIndicator, indLp);

        tabRow = Ui.row(this);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        String[] labels = {"ROOT", "GAMES", "TWEAKS", "LOGS"};
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            TextView t = Ui.tv(this, labels[i], 13f, Ui.TEXT_2, true);
            t.setLetterSpacing(0.09f);
            t.setGravity(Gravity.CENTER);
            t.setClickable(true);
            t.setFocusable(true);
            t.setSoundEffectsEnabled(true);
            Ui.press(t);
            t.setOnClickListener(v -> selectTab(idx));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Ui.dp(this, 44), 1f);
            tabRow.addView(t, lp);
            tabViews[i] = t;
        }
        tabWrap.addView(tabRow, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 44)));
        tabRow.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) ->
                updateTabIndicator(activeTab, false));
        Ui.add(page, tabWrap, -1, 54);

        content = new FrameLayout(this);
        page.addView(content, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        rootView = new RootView(this, this);
        gamesView = new GamesView(this, this);
        tweaksView = new TweaksView(this, this);
        consoleView = new ConsoleView(this);
        screens[0] = rootView;
        screens[1] = gamesView;
        screens[2] = tweaksView;
        screens[3] = consoleView;
        for (View v : screens) {
            content.addView(v, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            v.setVisibility(View.GONE);
        }
        setContentView(root);
    }

    private void updateTabIndicator(int tab, boolean animate) {
        if (tabRow == null || tabIndicator == null || tab < 0) return;
        int width = tabRow.getWidth();
        if (width <= 0) return;
        float stride = width / 4f;
        int gap = Ui.dp(this, 6);
        ViewGroup.LayoutParams raw = tabIndicator.getLayoutParams();
        if (raw instanceof FrameLayout.LayoutParams) {
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) raw;
            int w = Math.max(0, Math.round(stride) - gap);
            if (lp.width != w) {
                lp.width = w;
                tabIndicator.setLayoutParams(lp);
            }
        }
        float target = tab * stride + gap / 2f;
        tabIndicator.animate().cancel();
        if (animate) {
            tabIndicator.animate().translationX(target).setDuration(260)
                    .setInterpolator(new DecelerateInterpolator()).start();
        } else {
            tabIndicator.setTranslationX(target);
        }
    }

    private void selectTab(int tab) {
        if (tab < 0 || tab >= 4) return;
        if (tab == activeTab && screens[tab].getVisibility() == View.VISIBLE) return;
        final int prev = activeTab;
        activeTab = tab;
        for (int i = 0; i < 4; i++) {
            screens[i].setVisibility(i == tab ? View.VISIBLE : View.GONE);
            Ui.animateTextColor(tabViews[i], i == tab ? Ui.DARK_TEXT : Ui.TEXT_2);
        }
        updateTabIndicator(tab, prev != -1);
        View target = screens[tab];
        target.animate().cancel();
        target.setAlpha(0f);
        target.setTranslationY(Ui.dp(this, 16));
        target.setScaleX(0.985f);
        target.setScaleY(0.985f);
        target.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f).setDuration(260)
                .setInterpolator(new DecelerateInterpolator()).start();
        if (tab == 0) {
            rootView.playIntro();
        } else if (tab == 1) {
            gamesView.onShown();
            loadApps(false);
            gamesView.playIntro();
        } else if (tab == 2) {
            refreshLightStatusNow();
            tweaksView.playIntro();
        } else {
            consoleView.scrollToBottom();
            consoleView.playIntro();
        }
    }

    @Override
    public void onBackPressed() {
        if (activeTab != 0) {
            selectTab(0);
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        lightAutoTried = false;
        ui.removeCallbacks(statusLoop);
        ui.post(statusLoop);
        refreshStatusNow();
        if (!autoConnectTried && adb != null && !adb.connected() && !busy
                && !launchBusy && prefs.getBoolean("wd_paired", false)) {
            autoConnectTried = true;
            io.execute(() -> {
                try {
                    if (adb.connectAuto(12000)) {
                        LogBus.ok("adb", "auto-reconnected by discovery");
                        if (adb.lastPort() > 0) {
                            final int port = adb.lastPort();
                            prefs.edit().putString("adb_port", String.valueOf(port))
                                    .putString("adb_endpoint", "127.0.0.1:" + port).apply();
                            ui(() -> rootView.setConnectPort(String.valueOf(port)));
                        }
                        ui(() -> {
                            rootView.setConnectionMessage("Reconnected by discovery.", Ui.GREEN);
                            refreshStatusNow();
                        });
                    } else {
                        LogBus.warn("adb", "auto-reconnect found no debugging service");
                    }
                } catch (Throwable t) {
                    LogBus.warn("adb", "auto-reconnect: " + t.getMessage());
                }
            });
        }
    }

    @Override
    protected void onPause() {
        resumed = false;
        autoConnectTried = false;
        ui.removeCallbacks(statusLoop);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        if (engine != null) engine.cancel();
        if (consoleView != null) consoleView.destroy();
        if (io != null) io.shutdownNow();
        super.onDestroy();
    }

    // ------------------------------------------------------------------ status

    private void refreshStatusNow() {
        if (!resumed) return;
        if (!statusInFlight) {
            statusInFlight = true;
            io.execute(this::probeStatus);
        }
    }

    private void probeStatus() {
        boolean active = false;
        String route = null;
        String enforce = "";
        try {
            if (busy || launchBusy) {
                route = RootExec.currentRoute();
                enforce = RootExec.lastEnforce();
                active = route != null;
            } else {
                active = RootExec.probe(this, true);
                route = RootExec.currentRoute();
                enforce = RootExec.lastEnforce();
            }
        } catch (Throwable t) {
            LogBus.warn("status", String.valueOf(t.getMessage()));
        }
        boolean adbConn = adb != null && adb.connected();
        String endpoint = prefs.getString("adb_endpoint", "");
        if (adbConn && endpoint.isEmpty()) {
            endpoint = "127.0.0.1:" + prefs.getString("adb_port", "5555");
        }
        statusInFlight = false;
        if (active && !busy && !launchBusy
                && prefs.getBoolean("rainbow_light", false) && !lightBusy && !lightAutoTried) {
            lightAutoTried = true;
            armRainbowLight();
        }
        final boolean fa = active;
        final String fr = route;
        final String fe = enforce;
        final String fep = endpoint;
        final boolean fconn = adbConn;
        ui(() -> {
            int accent = fa ? Ui.GREEN : fconn ? Ui.CYAN : Ui.MUTED;
            String pill = fa ? "ROOTED" : fconn ? "ADB READY" : "OFFLINE";
            if (!pill.contentEquals(headerPill.getText())) {
                headerPill.animate().cancel();
                headerPill.setScaleX(0.88f);
                headerPill.setScaleY(0.88f);
                headerPill.setText(pill);
                headerPill.setTextColor(accent);
                headerPill.setBackground(Ui.chipBg(this, accent));
                headerPill.animate().scaleX(1f).scaleY(1f).setDuration(240)
                        .setInterpolator(new OvershootInterpolator(1.3f)).start();
            }
            rootView.setRootState(fa, fr, fe, fconn, fep);
            gamesView.setRootAvailable(fa);
            gamesView.setKernelSuActive(fa && "su".equals(fr));
            if (activeTab == 1) {
                loadApps(false);
            } else if (activeTab == 2) {
                refreshLightStatusNow();
            }
        });
    }

    private void loadApps(boolean force) {
        if (appsLoading) return;
        if (appsLoaded && !force) return;
        appsLoading = true;
        io.execute(() -> {
            List<Ksu.AppEntry> list = Ksu.listApps(this);
            ui(() -> {
                appsLoading = false;
                appsLoaded = true;
                gamesView.setApps(list);
            });
        });
    }

    private int parsePort(String text) {
        if (text == null) return -1;
        try {
            int p = Integer.parseInt(text.trim());
            if (p >= 1 && p <= 65535) return p;
        } catch (Throwable ignored) {
        }
        return -1;
    }

    // -------------------------------------------------------------- RootView.Host

    @Override
    public void onAcquireClicked() {
        if (busy) {
            toast("Root engine is already running.");
            return;
        }
        busy = true;
        lightAutoTried = false;
        rootView.setBusy(true);
        rootView.setProgress("CHECKING ROOT", 3, "starting");
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        final RootEngine eng = new RootEngine(this, adb, new RootEngine.Listener() {
            @Override
            public void onStage(String stage, int percent, String detail) {
                ui(() -> rootView.setProgress(stage, percent, detail));
            }

            @Override
            public void onSnapshot(String device, String build, String kernel, String model) {
                ui(() -> rootView.setSnapshot(device, build, kernel, model));
            }

            @Override
            public void onDone(boolean ok, String message) {
                ui(() -> {
                    busy = false;
                    engine = null;
                    getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    rootView.setBusy(false);
                    rootView.setResult(message, ok);
                    RootExec.invalidate();
                    refreshStatusNow();
                });
            }
        });
        engine = eng;
        io.execute(eng::acquire);
    }

    @Override
    public void onCancelClicked() {
        if (engine != null) {
            engine.cancel();
            rootView.setProgress("CANCELLING", 0, "stopping after the current step");
            LogBus.warn("engine", "cancel requested");
        }
    }

    @Override
    public void onOpenWireless() {
        // Open the Android Settings app only. Do not fall back to Meta Quest settings.
        Intent wireless = new Intent();
        wireless.setComponent(new ComponentName("com.android.settings",
                "com.android.settings.Settings$WirelessDebuggingActivity"));
        if (startAndroidSettings(wireless, "wireless debugging")) return;
        Intent dev = new Intent("android.settings.APPLICATION_DEVELOPMENT_SETTINGS");
        dev.setPackage("com.android.settings");
        if (startAndroidSettings(dev, "developer options")) return;
        Intent home = new Intent(Settings.ACTION_SETTINGS);
        home.setPackage("com.android.settings");
        if (startAndroidSettings(home, "home")) return;
        LogBus.err("wireless", "Android Settings app is not available");
        rootView.setConnectionMessage("Could not open Android Settings.", Ui.AMBER);
    }

    private boolean startAndroidSettings(Intent intent, String page) {
        try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
            LogBus.i("wireless", "opened Android Settings (" + page + ")");
            return true;
        } catch (Throwable t) {
            LogBus.warn("wireless", "Android Settings " + page + ": " + t.getMessage());
            return false;
        }
    }

    @Override
    public void onPairClicked(String code, String portText) {
        if (busy) {
            toast("Root engine is busy.");
            return;
        }
        if (code == null || code.length() < 4) {
            rootView.setConnectionMessage("Enter the 6-digit pairing code.", Ui.RED);
            return;
        }
        final int port = parsePort(portText);
        if (port < 0) {
            rootView.setConnectionMessage("Enter the pairing port.", Ui.RED);
            return;
        }
        rootView.setConnectionMessage("Pairing on 127.0.0.1:" + port + "…", Ui.CYAN);
        LogBus.i("adb", "pairing on 127.0.0.1:" + port);
        io.execute(() -> {
            String msg;
            int color;
            try {
                if (adb == null) throw new IllegalStateException("libadb is not available");
                boolean paired = adb.pairLocal(port, code);
                if (paired) {
                    prefs.edit().putBoolean("wd_paired", true).apply();
                    LogBus.ok("adb", "paired with 127.0.0.1:" + port);
                    boolean conn = false;
                    try {
                        conn = adb.connected() || adb.connectAuto(12000);
                    } catch (Throwable t) {
                        LogBus.warn("adb", "auto-connect after pairing: " + t.getMessage());
                    }
                    if (conn) {
                        int used = adb.lastPort();
                        if (used > 0) {
                            prefs.edit().putString("adb_port", String.valueOf(used))
                                    .putString("adb_endpoint", "127.0.0.1:" + used).apply();
                            ui(() -> rootView.setConnectPort(String.valueOf(used)));
                        } else {
                            prefs.edit().putString("adb_endpoint", "wireless debugging").apply();
                        }
                        LogBus.ok("adb", "connected after pairing");
                        msg = "Paired and connected.";
                        color = Ui.GREEN;
                    } else {
                        msg = "Paired. Tap AUTO DISCOVER or enter the connect port.";
                        color = Ui.CYAN;
                    }
                } else {
                    LogBus.err("adb", "pairing refused");
                    msg = "Pairing refused. Check the code and port.";
                    color = Ui.RED;
                }
            } catch (Throwable t) {
                LogBus.err("adb", "pair error: " + t);
                msg = "Pair error: " + Ui.trim(t.getMessage() == null ? String.valueOf(t) : t.getMessage(), 80);
                color = Ui.RED;
            }
            final String fm = msg;
            final int fc = color;
            ui(() -> {
                rootView.setConnectionMessage(fm, fc);
                refreshStatusNow();
            });
        });
    }

    @Override
    public void onConnectClicked(String portText) {
        if (busy) {
            toast("Root engine is busy.");
            return;
        }
        final int port = parsePort(portText);
        if (port < 0) {
            rootView.setConnectionMessage("Enter the connect port.", Ui.RED);
            return;
        }
        rootView.setConnectionMessage("Connecting to 127.0.0.1:" + port + "…", Ui.CYAN);
        LogBus.i("adb", "connect 127.0.0.1:" + port);
        io.execute(() -> {
            String msg;
            int color;
            try {
                if (adb == null) throw new IllegalStateException("libadb is not available");
                boolean ok = adb.connectLocal(port);
                boolean viaDiscovery = false;
                if (!ok && !adb.connected()) {
                    LogBus.i("adb", "port connect failed; trying discovery");
                    ok = adb.connectAuto(9000);
                    viaDiscovery = ok;
                }
                if (ok || adb.connected()) {
                    int used = adb.lastPort() > 0 ? adb.lastPort() : port;
                    prefs.edit().putString("adb_endpoint", "127.0.0.1:" + used)
                            .putString("adb_port", String.valueOf(used)).putBoolean("wd_paired", true).apply();
                    final String usedText = String.valueOf(used);
                    ui(() -> rootView.setConnectPort(usedText));
                    LogBus.ok("adb", "connected to 127.0.0.1:" + used);
                    msg = viaDiscovery ? "Connected by discovery." : "Connected.";
                    color = Ui.GREEN;
                } else {
                    LogBus.err("adb", "connect failed on port " + port);
                    msg = "Connect failed. Tap AUTO DISCOVER.";
                    color = Ui.RED;
                }
            } catch (Throwable t) {
                LogBus.err("adb", "connect error: " + t);
                msg = "Connect error: " + Ui.trim(t.getMessage() == null ? String.valueOf(t) : t.getMessage(), 80);
                color = Ui.RED;
            }
            final String fm = msg;
            final int fc = color;
            ui(() -> {
                rootView.setConnectionMessage(fm, fc);
                refreshStatusNow();
            });
        });
    }

    @Override
    public void onAutoConnectClicked() {
        if (busy) {
            toast("Root engine is busy.");
            return;
        }
        rootView.setConnectionMessage("Searching for wireless debugging…", Ui.CYAN);
        io.execute(() -> {
            String msg;
            int color;
            try {
                if (adb == null) throw new IllegalStateException("libadb is not available");
                boolean ok = adb.connected() || adb.connectAuto(15000);
                if (ok) {
                    int used = adb.lastPort();
                    if (used > 0) {
                        prefs.edit().putString("adb_port", String.valueOf(used))
                                .putString("adb_endpoint", "127.0.0.1:" + used).apply();
                        final String usedText = String.valueOf(used);
                        ui(() -> rootView.setConnectPort(usedText));
                    } else {
                        prefs.edit().putString("adb_endpoint", "wireless debugging").apply();
                    }
                    prefs.edit().putBoolean("wd_paired", true).apply();
                    LogBus.ok("adb", "discovered and connected");
                    msg = "Connected by discovery.";
                    color = Ui.GREEN;
                } else {
                    LogBus.warn("adb", "discovery found nothing");
                    msg = "No wireless debugging service found. Toggle it off and on.";
                    color = Ui.RED;
                }
            } catch (Throwable t) {
                LogBus.err("adb", "discovery: " + t);
                msg = "Discovery failed: " + Ui.trim(t.getMessage() == null ? String.valueOf(t) : t.getMessage(), 80);
                color = Ui.RED;
            }
            final String fm = msg;
            final int fc = color;
            ui(() -> {
                rootView.setConnectionMessage(fm, fc);
                refreshStatusNow();
            });
        });
    }

    @Override
    public void onDisconnectClicked() {
        io.execute(() -> {
            if (adb != null) adb.disconnectSafe();
            prefs.edit().remove("adb_endpoint").apply();
            LogBus.i("adb", "disconnected");
            ui(() -> {
                rootView.setConnectionMessage("Disconnected.", Ui.TEXT_2);
                refreshStatusNow();
            });
        });
    }

    @Override
    public void onCheckRootClicked() {
        if (busy) {
            toast("Root engine is busy.");
            return;
        }
        rootView.setResult("Checking root…", true);
        io.execute(() -> {
            RootExec.invalidate();
            boolean ok = RootExec.probe(this, true);
            String route = RootExec.currentRoute();
            String enf = RootExec.lastEnforce();
            String msg = ok
                    ? "Root active · " + RootExec.routeLabel(route)
                    + " · " + (enf == null || enf.isEmpty() ? "unknown" : enf)
                    : "No root yet. Tap Acquire.";
            LogBus.add(ok ? LogBus.OK : LogBus.WARN, "root", msg);
            ui(() -> {
                rootView.setResult(msg, ok);
                refreshStatusNow();
            });
        });
    }

    @Override
    public void onOpenManagerClicked() {
        try {
            Intent launch = getPackageManager().getLaunchIntentForPackage(Ksu.MANAGER_PACKAGE);
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(launch);
                LogBus.i("manager", "opened SukiSU Nova");
                return;
            }
        } catch (Throwable t) {
            LogBus.warn("manager", "launch: " + t.getMessage());
        }
        toast("SukiSU Nova is not installed yet.");
    }

    // ------------------------------------------------------------- GamesView.Host

    @Override
    public void onGrant(Ksu.AppEntry app, TextView button) {
        if (app == null) return;
        if (button != null) {
            button.setEnabled(false);
            button.setAlpha(0.55f);
            button.setText("…");
        }
        io.execute(() -> {
            Ksu.GrantResult res = Ksu.grant(this, app.pkg, app.uid);
            ui(() -> {
                gamesView.applyGrantResult(button, app, res.ok);
                if (res.ok) {
                    toast("Root granted to " + app.label + ".");
                } else {
                    String detail = Ui.trim(res.output, 90);
                    toast("Grant failed for " + app.label + (detail.isEmpty() ? "." : ": " + detail));
                }
                refreshStatusNow();
            });
        });
    }

    @Override
    public void onRevoke(Ksu.AppEntry app, TextView button) {
        if (app == null) return;
        if (button != null) {
            button.setEnabled(false);
            button.setAlpha(0.55f);
            button.setText("…");
        }
        io.execute(() -> {
            Ksu.GrantResult res = Ksu.revoke(this, app.pkg, app.uid);
            ui(() -> {
                gamesView.applyRevokeResult(button, app, res.ok);
                if (res.ok) {
                    toast("Superuser removed from " + app.label + ".");
                } else {
                    toast("Could not remove superuser from " + app.label + ".");
                }
                refreshStatusNow();
            });
        });
    }

    private String launchCommand(String pkg) {
        return "pkg='" + pkg + "'; "
                + "u=$(am get-current-user 2>/dev/null | tr -d '\\r\\n'); [ -n \"$u\" ] || u=0; "
                + "lid=$(cat /proc/sys/kernel/random/uuid 2>/dev/null | tr -d '\\r\\n'); [ -n \"$lid\" ] || lid=$(date +%s); "
                + "am broadcast --user \"$u\" -a com.oculus.vrshell.intent.action.LAUNCH -f 0x02000000 "
                + "-n com.oculus.vrshell/com.oculus.vrshell.ShellControlBroadcastReceiver "
                + "--es intent_pkg com.oculus.panelapp.library --es launchId \"$lid\" "
                + "--es intent_data \"$pkg\" --es uri null --el timestamp \"$(date +%s)000\" >/dev/null 2>&1; "
                + "sleep 2; "
                + "if ! pidof \"$pkg\" >/dev/null 2>&1; then "
                + "am start --user \"$u\" -a com.oculus.vrshell.intent.action.LAUNCH "
                + "-c android.intent.category.LAUNCHER -d \"apk://$pkg\" "
                + "-n com.oculus.vrshell/com.oculus.vrshell.MainActivity >/dev/null 2>&1; sleep 2; fi; "
                + "if ! pidof \"$pkg\" >/dev/null 2>&1; then "
                + "monkey -p \"$pkg\" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1; sleep 1; fi; "
                + "if pidof \"$pkg\" >/dev/null 2>&1; then echo launched; else echo launch failed; fi";
    }

    @Override
    public void onLaunch(final Ksu.AppEntry app) {
        if (app == null) return;
        if (launchBusy) {
            toast("A launch is already in progress.");
            return;
        }
        if (!Ksu.validPackage(app.pkg)) {
            toast("Invalid package.");
            return;
        }
        launchBusy = true;
        gamesView.setLaunchNote("Launching " + app.label + "…", false);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        LogBus.i("launch", app.pkg);
        io.execute(() -> {
            boolean ok = false;
            String err = "";
            try {
                String cmd = launchCommand(app.pkg);
                if (RootExec.isRootActive(this)) {
                    RootExec.Result res = RootExec.run(this, cmd, 45);
                    ok = res.code == 0 && !res.out.contains("launch failed");
                    if (!ok) err = Ui.trim(res.out, 140);
                } else if (adb != null && adb.connected()) {
                    String out = adb.shell(cmd, 45000);
                    ok = !out.contains("launch failed");
                    if (!ok) err = Ui.trim(out, 140);
                } else {
                    err = "Root is not active and ADB is not connected.";
                }
            } catch (Throwable t) {
                err = t.getMessage() == null ? String.valueOf(t) : t.getMessage();
            }
            LogBus.add(ok ? LogBus.OK : LogBus.ERR, "launch",
                    ok ? "launch sent: " + app.label : Ui.trim(err, 180));
            final boolean fok = ok;
            final String ferr = err;
            ui(() -> {
                launchBusy = false;
                getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                gamesView.setLaunchNote(fok ? "Launch sent: " + app.label
                        : "Launch failed: " + Ui.trim(ferr, 120), !fok);
            });
        });
    }

    @Override
    public void onGamesRefresh() {
        loadApps(true);
    }

    @Override
    public void onOpenRoot() {
        selectTab(0);
    }

    // ------------------------------------------------------------ TweaksView.Host

    @Override
    public void onTweak(final Tweaks.Tweak tweak) {
        io.execute(() -> {
            Tweaks.Result r = Tweaks.apply(this, tweak);
            final boolean good = r.ok;
            final String text;
            if (good) {
                text = "APPLIED" + (r.message == null || r.message.isEmpty() ? "" : " · " + Ui.trim(r.message, 80));
            } else {
                text = "FAILED" + (r.message == null || r.message.isEmpty() ? "" : " · " + Ui.trim(r.message, 80));
            }
            ui(() -> tweaksView.setTweakStatus(tweak.id, text, good));
        });
    }

    @Override
    public void onApplyAll() {
        io.execute(() -> {
            int ok = 0;
            int fail = 0;
            for (Tweaks.Tweak t : Tweaks.builtIns()) {
                Tweaks.Result r = Tweaks.apply(this, t);
                if (r.ok) ok++;
                else fail++;
                final String id = t.id;
                final boolean good = r.ok;
                final String text;
                if (good) {
                    text = "APPLIED" + (r.message == null || r.message.isEmpty() ? "" : " · " + Ui.trim(r.message, 70));
                } else {
                    text = "FAILED" + (r.message == null || r.message.isEmpty() ? "" : " · " + Ui.trim(r.message, 70));
                }
                ui(() -> tweaksView.setTweakStatus(id, text, good));
            }
            final int fok = ok;
            final int ffail = fail;
            ui(() -> {
                tweaksView.setApplyAllDone();
                toast("Tweaks done: " + fok + " applied, " + ffail + " failed.");
            });
        });
    }

    @Override
    public void onRawCommand(String command) {
        io.execute(() -> {
            Tweaks.Result r = Tweaks.runRaw(this, command);
            ui(() -> {
                tweaksView.setRawBusy(false);
                tweaksView.setRawStatus(r.ok ? (r.message == null || r.message.isEmpty() ? "done" : Ui.trim(r.message, 120))
                        : "error: " + Ui.trim(r.message, 120), r.ok);
            });
        });
    }

    @Override
    public void onQuickAction(final String id) {
        io.execute(() -> {
            boolean ok = false;
            String msg = "";
            try {
                if ("selinux".equals(id)) {
                    ok = quickRestoreEnforcing();
                    msg = ok ? "SELinux is Enforcing; su still works." : "Could not restore Enforcing.";
                } else if ("grant".equals(id)) {
                    Ksu.GrantResult gr = Ksu.grantSelf(this);
                    ok = gr.ok;
                    msg = ok ? "AEROROOT granted su access." : "Grant failed: " + Ui.trim(gr.output, 80);
                } else if ("cleanup".equals(id)) {
                    RootExec.Result res = RootExec.run(this, "pkill -9 -x mochi_q2 2>/dev/null; pkill -9 -x 4oot 2>/dev/null; "
                            + "rm -f /data/local/tmp/mochi_q2 /data/local/tmp/su /data/local/tmp/mochi_q2.log "
                            + "/data/local/tmp/mochi_root.txt /data/local/tmp/4oot /data/local/tmp/4oot.log; echo cleaned", 20);
                    ok = res.code == 0 && !res.out.contains("Root is not active");
                    msg = ok ? "Temporary exploit files removed." : Ui.trim(res.out, 90);
                }
            } catch (Throwable t) {
                msg = t.getMessage() == null ? String.valueOf(t) : t.getMessage();
            }
            final boolean fok = ok;
            final String fm = msg;
            ui(() -> {
                tweaksView.setQuickStatus(id, (fok ? "OK" : "FAILED") + (fm == null || fm.isEmpty() ? "" : " · " + Ui.trim(fm, 90)), fok);
                refreshStatusNow();
            });
        });
    }

    @Override
    public void onRainbowToggled(boolean on) {
        if (lightBusy) {
            tweaksView.setRainbowOn(!on);
            return;
        }
        prefs.edit().putBoolean("rainbow_light", on).apply();
        if (on) {
            lightAutoTried = true;
            armRainbowLight();
            return;
        }
        lightBusy = true;
        tweaksView.setLightBusy(true, "stopping…");
        io.execute(() -> {
            ChargingLight.stop(this);
            ui(() -> {
                lightBusy = false;
                tweaksView.setLightBusy(false, "");
                tweaksView.setLightStatus("OFF", false);
            });
        });
    }

    private void armRainbowLight() {
        if (lightBusy || !prefs.getBoolean("rainbow_light", false)) return;
        lightBusy = true;
        ui(() -> tweaksView.setLightBusy(true, "arming rainbow…"));
        io.execute(() -> {
            String err = null;
            ChargingLight.Status st = null;
            try {
                st = ChargingLight.arm(this, msg -> ui(() -> tweaksView.setLightBusy(true, msg)));
            } catch (Throwable t) {
                err = t.getMessage() == null ? String.valueOf(t) : t.getMessage();
                LogBus.err("light", err);
            }
            final String ferr = err;
            final ChargingLight.Status fst = st;
            ui(() -> {
                lightBusy = false;
                tweaksView.setLightBusy(false, "");
                if (ferr != null) {
                    prefs.edit().putBoolean("rainbow_light", false).apply();
                    tweaksView.setRainbowOn(false);
                    tweaksView.setLightStatus("FAILED · " + Ui.trim(ferr, 110), false);
                } else {
                    tweaksView.setRainbowOn(true);
                    tweaksView.setLightStatus(lightStatusText(fst), true);
                    toast("Rainbow light armed.");
                }
                refreshStatusNow();
            });
        });
    }

    private void refreshLightStatusNow() {
        if (lightStatusInFlight || lightBusy) return;
        if (!prefs.getBoolean("rainbow_light", false)) {
            ui(() -> {
                if (activeTab == 2) tweaksView.setRainbowOn(false);
            });
            return;
        }
        lightStatusInFlight = true;
        io.execute(() -> {
            ChargingLight.Status st;
            try {
                st = ChargingLight.status(this);
            } catch (Throwable t) {
                st = new ChargingLight.Status("off", "");
            }
            lightStatusInFlight = false;
            final ChargingLight.Status fst = st;
            ui(() -> {
                if (activeTab != 2) return;
                if ("noroot".equals(fst.state)) {
                    tweaksView.setLightStatus("ROOT REQUIRED", false);
                } else {
                    tweaksView.setRainbowOn(fst.active());
                    tweaksView.setLightStatus(lightStatusText(fst), fst.active());
                }
            });
        });
    }

    private String lightStatusText(ChargingLight.Status st) {
        if (st == null) return "OFF";
        if ("active".equals(st.state)) return "RAINBOW ON · CHARGING";
        if ("waiting".equals(st.state)) return "ARMED · WAITING FOR CHARGER";
        if ("error".equals(st.state)) return "FAILED · " + Ui.trim(st.raw, 100);
        if ("noroot".equals(st.state)) return "ROOT REQUIRED";
        return "OFF";
    }

    /** Try Enforcing only when the Mochi su client is still available as a safety net. */
    private boolean quickRestoreEnforcing() {
        if (!RootExec.isRootActive(this)) return false;
        AdbBridge bridge = AdbBridge.get(this);
        boolean hasFallback = false;
        if (bridge != null && bridge.connected()) {
            try {
                String chk = bridge.shell("test -x /data/local/tmp/su && echo YES || echo NO", 8000);
                hasFallback = chk.contains("YES");
            } catch (Throwable ignored) {
            }
        }
        if (!hasFallback && "su".equals(RootExec.currentRoute())) {
            RootExec.Result chk = RootExec.run(this, "test -x /data/local/tmp/su && echo YES || echo NO", 8);
            hasFallback = chk.out.contains("YES");
        }
        if (!hasFallback) {
            LogBus.warn("selinux", "no temporary su fallback; skipped Enforcing toggle");
            return false;
        }
        RootExec.Result step = RootExec.run(this, "setenforce 1 2>/dev/null; echo 1 > /sys/fs/selinux/enforce 2>/dev/null; id; getenforce", 15);
        RootExec.invalidate();
        boolean active = RootExec.probe(this, true);
        if (active && "Enforcing".equals(RootExec.lastEnforce())) {
            LogBus.ok("selinux", "Enforcing restored; su still answers uid=0");
            return true;
        }
        if (bridge != null && bridge.connected()) {
            try {
                bridge.shell("/data/local/tmp/su -c 'setenforce 0 2>/dev/null; echo 0 > /sys/fs/selinux/enforce 2>/dev/null; true' 2>&1", 10000);
            } catch (Throwable ignored) {
            }
        }
        RootExec.invalidate();
        RootExec.probe(this, true);
        LogBus.warn("selinux", "Enforcing broke su; kept Permissive");
        return false;
    }
}
