package com.a2studio.aurora;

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
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** A2ROOT Studio main screen: wires the Aurora UI to the root engine and shield. */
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

    private final Handler ui = new Handler(Looper.getMainLooper());
    private Runnable statusLoop;
    private int activeTab = -1;
    private boolean resumed = false;
    private boolean autoConnectTried = false;

    private volatile boolean busy = false;
    private volatile boolean launchBusy = false;
    private volatile boolean shieldBusyAction = false;
    private volatile boolean statusInFlight = false;
    private volatile boolean shieldStatusInFlight = false;
    private volatile boolean appsLoading = false;
    private volatile boolean appsLoaded = false;
    private volatile boolean lightBusy = false;
    private volatile boolean lightStatusInFlight = false;
    private volatile boolean lightAutoTried = false;
    private boolean autoShield = true;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        immersive();
        adb = AdbBridge.get(this);
        prefs = getSharedPreferences("a2root", MODE_PRIVATE);
        io = Executors.newCachedThreadPool();
        autoShield = prefs.getBoolean("auto_shield", true);
        buildUi();

        rootView.setSnapshot(prefs.getString("last_device", ""), prefs.getString("last_build", ""),
                prefs.getString("last_kernel", ""), prefs.getString("last_model", Build.MODEL));
        rootView.setConnectPort(prefs.getString("adb_port", "5555"));
        rootView.setRootState(false, null, "", false, "");
        gamesView.setAutoShield(autoShield);
        tweaksView.setRainbowOn(prefs.getBoolean("rainbow_light", false));
        tweaksView.setLightStatus("OFF", false);
        LogBus.accent("app", "A2ROOT ready. Temporary root resets on reboot.");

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
        root.addView(new AuroraBackgroundView(this),
                new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        root.addView(page, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // Header
        LinearLayout header = Ui.row(this);
        header.setPadding(Ui.dp(this, 28), Ui.dp(this, 14), Ui.dp(this, 28), Ui.dp(this, 2));
        TextView mark = Ui.tv(this, "A2", 16f, Ui.DARK_TEXT, true);
        mark.setGravity(android.view.Gravity.CENTER);
        mark.setBackground(Ui.gradient(Ui.CYAN, Ui.VIOLET, 14, this));
        header.addView(mark, new LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 44)));
        LinearLayout brand = new LinearLayout(this);
        brand.setOrientation(LinearLayout.VERTICAL);
        brand.setPadding(Ui.dp(this, 12), 0, 0, 0);
        TextView title = Ui.tv(this, "A2ROOT", 21f, Ui.TEXT, true);
        title.setLetterSpacing(0.10f);
        brand.addView(title);
        TextView sub = Ui.eyebrow(this, "QUEST ROOT STUDIO", Ui.CYAN);
        brand.addView(sub);
        header.addView(brand, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        header.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        headerPill = Ui.pill(this, "OFFLINE", Ui.MUTED);
        header.addView(headerPill);
        Ui.add(page, header, -1, 64);

        // Tabs
        LinearLayout tabs = Ui.row(this);
        tabs.setPadding(Ui.dp(this, 24), Ui.dp(this, 4), Ui.dp(this, 24), Ui.dp(this, 8));
        String[] labels = {"ROOT", "GAMES", "TWEAKS", "LOGS"};
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            TextView t = Ui.tv(this, labels[i], 13.5f, Ui.TEXT_2, true);
            t.setLetterSpacing(0.1f);
            t.setGravity(android.view.Gravity.CENTER);
            t.setPadding(Ui.dp(this, 20), Ui.dp(this, 9), Ui.dp(this, 20), Ui.dp(this, 9));
            t.setClickable(true);
            t.setFocusable(true);
            t.setOnClickListener(v -> selectTab(idx));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, 0, Ui.dp(this, 8), 0);
            tabs.addView(t, lp);
            tabViews[i] = t;
        }
        tabs.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        tabs.addView(Ui.pill(this, "TEMP ROOT · NO PC", Ui.CYAN));
        Ui.add(page, tabs, -1, 50);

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

    private void selectTab(int tab) {
        if (tab < 0 || tab >= 4) return;
        if (tab == activeTab && screens[tab].getVisibility() == View.VISIBLE) return;
        activeTab = tab;
        for (int i = 0; i < 4; i++) {
            screens[i].setVisibility(i == tab ? View.VISIBLE : View.GONE);
            tabViews[i].setBackground(null);
            tabViews[i].setTextColor(Ui.TEXT_2);
        }
        View target = screens[tab];
        target.setAlpha(0f);
        target.setTranslationY(Ui.dp(this, 10));
        target.animate().alpha(1f).translationY(0f).setDuration(200).start();
        tabViews[tab].setBackground(Ui.primaryBg(this));
        tabViews[tab].setTextColor(Ui.DARK_TEXT);
        if (tab == 1) {
            gamesView.onShown();
            loadApps(false);
            refreshShieldStatusNow();
        } else if (tab == 2) {
            refreshLightStatusNow();
        } else if (tab == 3) {
            consoleView.scrollToBottom();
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
                && !launchBusy && !shieldBusyAction && prefs.getBoolean("wd_paired", false)) {
            autoConnectTried = true;
            io.execute(() -> {
                try {
                    if (adb.connectAuto(2500)) {
                        LogBus.ok("adb", "auto-reconnected by discovery");
                        ui(() -> {
                            rootView.setConnectionMessage("Reconnected by discovery.", Ui.GREEN);
                            refreshStatusNow();
                        });
                    }
                } catch (Throwable ignored) {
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
            if (busy || launchBusy || shieldBusyAction) {
                // Do not open extra su or ADB streams while a root or shield job is running.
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
        if (active && !busy && !launchBusy && !shieldBusyAction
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
            headerPill.setText(pill);
            headerPill.setTextColor(accent);
            headerPill.setBackground(Ui.chipBg(this, accent));
            rootView.setRootState(fa, fr, fe, fconn, fep);
            gamesView.setRootAvailable(fa);
            if (activeTab == 1) {
                loadApps(false);
                if (!shieldBusyAction && !launchBusy) refreshShieldStatusNow();
            } else if (activeTab == 2) {
                refreshLightStatusNow();
            }
        });
    }

    private void refreshShieldStatusNow() {
        if (shieldStatusInFlight) return;
        shieldStatusInFlight = true;
        io.execute(() -> {
            Shield.Status st;
            try {
                st = Shield.status(this);
            } catch (Throwable t) {
                st = new Shield.Status("off", -1, "");
            }
            shieldStatusInFlight = false;
            final Shield.Status fst = st;
            ui(() -> {
                if (activeTab == 1) gamesView.setShieldStatus(fst);
            });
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
        try {
            Intent i = new Intent();
            i.setComponent(new ComponentName("com.android.settings",
                    "com.android.settings.Settings$WirelessDebuggingActivity"));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
            LogBus.i("wireless", "opened Wireless debugging settings");
            return;
        } catch (Throwable t) {
            LogBus.warn("wireless", "wireless activity: " + t.getMessage());
        }
        try {
            Intent i = new Intent("android.settings.APPLICATION_DEVELOPMENT_SETTINGS");
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
            return;
        } catch (Throwable t) {
            LogBus.warn("wireless", "developer settings: " + t.getMessage());
        }
        try {
            Intent i = new Intent(Settings.ACTION_SETTINGS);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Throwable t) {
            LogBus.err("wireless", "settings: " + t.getMessage());
            rootView.setConnectionMessage("Open Settings → Developer → Wireless debugging manually.", Ui.AMBER);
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
            rootView.setConnectionMessage("Enter the pairing port shown in the dialog.", Ui.RED);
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
                        conn = adb.connected() || adb.connectAuto(8000);
                    } catch (Throwable t) {
                        LogBus.warn("adb", "auto-connect after pairing: " + t.getMessage());
                    }
                    if (conn) {
                        prefs.edit().putString("adb_endpoint", "wireless debugging").apply();
                        LogBus.ok("adb", "connected after pairing");
                        msg = "Paired and connected · shell ready";
                        color = Ui.GREEN;
                    } else {
                        msg = "Paired. Enter the connect port under IP address & Port, then tap CONNECT.";
                        color = Ui.CYAN;
                    }
                } else {
                    LogBus.err("adb", "pairing refused");
                    msg = "Pairing was refused. Check the code and pairing port.";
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
            rootView.setConnectionMessage("Enter the connect port shown under IP address & Port.", Ui.RED);
            return;
        }
        rootView.setConnectionMessage("Connecting to 127.0.0.1:" + port + "…", Ui.CYAN);
        LogBus.i("adb", "connect 127.0.0.1:" + port);
        io.execute(() -> {
            String msg;
            int color;
            try {
                if (adb == null) throw new IllegalStateException("libadb is not available");
                if (adb.connected()) adb.disconnectSafe();
                boolean ok = adb.connectLocal(port);
                if (ok || adb.connected()) {
                    prefs.edit().putString("adb_endpoint", "127.0.0.1:" + port)
                            .putString("adb_port", String.valueOf(port)).putBoolean("wd_paired", true).apply();
                    LogBus.ok("adb", "connected to 127.0.0.1:" + port);
                    msg = "Connected · shell ready";
                    color = Ui.GREEN;
                } else {
                    LogBus.err("adb", "connect failed on port " + port);
                    msg = "Connect failed. Check wireless debugging is on and the port is right.";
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
                boolean ok = adb.connected() || adb.connectAuto(10000);
                if (ok) {
                    prefs.edit().putString("adb_endpoint", "wireless debugging")
                            .putBoolean("wd_paired", true).apply();
                    LogBus.ok("adb", "discovered and connected");
                    msg = "Connected by discovery · shell ready";
                    color = Ui.GREEN;
                } else {
                    LogBus.warn("adb", "discovery found nothing");
                    msg = "No wireless debugging service found. Use the connect port above.";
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
                    ? "Root is active via " + ("su".equals(route) ? "direct su" : "ADB bridge")
                    + ". SELinux: " + (enf == null || enf.isEmpty() ? "unknown" : enf) + "."
                    : "No working root route yet. Acquire temporary root.";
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
        toast("SukiSU Nova is not installed yet. Acquire root first.");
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
                    toast("Grant failed for " + app.label + ". See Console.");
                }
                refreshStatusNow();
            });
        });
    }

    @Override
    public void onLaunch(Ksu.AppEntry app) {
        if (app == null) return;
        if (launchBusy) {
            toast("A launch is already in progress.");
            return;
        }
        final boolean withShield = autoShield;
        launchBusy = true;
        gamesView.setShieldBusy(true, "preparing " + app.label + "…");
        gamesView.setLaunchNote("", false);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        LogBus.i("launch", (withShield ? "shielded launch: " : "plain launch: ") + app.pkg);
        io.execute(() -> {
            final boolean rootActive = RootExec.isRootActive(this);
            final boolean shieldThis = withShield && rootActive;
            try {
                if (withShield && !rootActive) {
                    ui(() -> gamesView.setLaunchNote("Root is not active. Launching without Game Shield.", true));
                }
                Shield.Progress cb = msg -> ui(() -> gamesView.setShieldBusy(true, msg));
                Shield.launch(this, app.pkg, shieldThis, cb);
                ui(() -> {
                    launchBusy = false;
                    getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    gamesView.setShieldBusy(false, "");
                    gamesView.setLaunchNote((shieldThis ? "Shielded launch sent: " : "Launch sent: ") + app.label, false);
                    refreshShieldStatusNow();
                });
            } catch (Throwable t) {
                LogBus.err("launch", String.valueOf(t.getMessage()));
                final String msg = t.getMessage() == null ? String.valueOf(t) : t.getMessage();
                ui(() -> {
                    launchBusy = false;
                    getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    gamesView.setShieldBusy(false, "");
                    gamesView.setLaunchNote("Launch failed: " + Ui.trim(msg, 140), true);
                    toast("Launch failed. See Console.");
                    refreshShieldStatusNow();
                });
            }
        });
    }

    @Override
    public void onShieldArm() {
        if (shieldBusyAction) {
            toast("Game Shield is busy.");
            return;
        }
        shieldBusyAction = true;
        gamesView.setShieldBusy(true, "preparing shield engine…");
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        io.execute(() -> {
            try {
                Shield.Progress cb = msg -> ui(() -> gamesView.setShieldBusy(true, msg));
                Shield.Status st = Shield.ensureArmed(this, cb);
                ui(() -> {
                    shieldBusyAction = false;
                    getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    gamesView.setShieldBusy(false, "");
                    gamesView.setShieldStatus(st);
                    refreshStatusNow();
                });
            } catch (Throwable t) {
                LogBus.err("shield", String.valueOf(t.getMessage()));
                final String msg = t.getMessage() == null ? String.valueOf(t) : t.getMessage();
                ui(() -> {
                    shieldBusyAction = false;
                    getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    gamesView.setShieldBusy(false, "");
                    gamesView.setShieldStatus(new Shield.Status("error", -1, Ui.trim(msg, 130)));
                    toast("Shield failed. See Console.");
                    refreshStatusNow();
                });
            }
        });
    }

    @Override
    public void onShieldStop() {
        if (shieldBusyAction) {
            toast("Game Shield is busy.");
            return;
        }
        shieldBusyAction = true;
        gamesView.setShieldBusy(true, "disarming shield…");
        io.execute(() -> {
            Shield.stop(this);
            ui(() -> {
                shieldBusyAction = false;
                gamesView.setShieldBusy(false, "");
                gamesView.setShieldStatus(new Shield.Status("off", -1, "off"));
                refreshShieldStatusNow();
            });
        });
    }

    @Override
    public void onAutoShieldChanged(boolean on) {
        autoShield = on;
        prefs.edit().putBoolean("auto_shield", on).apply();
        LogBus.i("shield", "auto-arm on launch: " + (on ? "on" : "off"));
    }

    @Override
    public void onGamesRefresh() {
        loadApps(true);
        refreshShieldStatusNow();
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
                    msg = ok ? "SELinux is Enforcing; su still works." : "Could not restore Enforcing. Kept the previous mode.";
                } else if ("grant".equals(id)) {
                    Ksu.GrantResult gr = Ksu.grantSelf(this);
                    ok = gr.ok;
                    msg = ok ? "A2ROOT granted su access." : "Grant failed: " + Ui.trim(gr.output, 80);
                } else if ("shield".equals(id)) {
                    Shield.stop(this);
                    ok = true;
                    msg = "Shield watcher stopped.";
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
                    toast("Rainbow light armed. Plug in the charger.");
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
                    tweaksView.setLightStatus("ROOT REQUIRED · acquire temporary root", false);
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
            LogBus.warn("selinux", "no Mochi fallback su; skipped Enforcing toggle to avoid lockout");
            return false;
        }
        RootExec.Result step = RootExec.run(this, "setenforce 1 2>/dev/null; echo 1 > /sys/fs/selinux/enforce 2>/dev/null; id; getenforce", 15);
        RootExec.invalidate();
        boolean active = RootExec.probe(this, true);
        if (active && "Enforcing".equals(RootExec.lastEnforce())) {
            LogBus.ok("selinux", "Enforcing restored; su still answers uid=0");
            return true;
        }
        // Revert through the Mochi root shell.
        if (bridge != null && bridge.connected()) {
            try {
                bridge.shell("/data/local/tmp/su -c 'setenforce 0 2>/dev/null; echo 0 > /sys/fs/selinux/enforce 2>/dev/null; true' 2>&1", 10000);
            } catch (Throwable ignored) {
            }
        }
        RootExec.invalidate();
        RootExec.probe(this, true);
        LogBus.warn("selinux", "Enforcing broke su; reverted to Permissive");
        return false;
    }
}
