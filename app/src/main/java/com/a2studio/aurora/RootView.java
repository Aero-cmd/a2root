package com.a2studio.aurora;

import android.content.Context;
import android.graphics.Color;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Home / Root screen: engine status, progress, device facts and wireless ADB pairing. */
public final class RootView extends ScrollView {
    public interface Host {
        void onAcquireClicked();

        void onCancelClicked();

        void onOpenWireless();

        void onPairClicked(String code, String portText);

        void onConnectClicked(String portText);

        void onAutoConnectClicked();

        void onDisconnectClicked();

        void onCheckRootClicked();

        void onOpenManagerClicked();
    }

    private final Context c;
    private final Host host;

    private PulseView pulse;
    private LineProgress progress;
    private TextView statusEyebrow;
    private TextView statusTitle;
    private TextView statusBody;
    private TextView progressText;
    private TextView btnAcquire;
    private TextView btnCancel;
    private TextView btnCheck;
    private TextView btnManager;
    private TextView resultText;
    private TextView healthSelinux;
    private TextView healthKsu;
    private TextView healthAdb;
    private TextView deviceModel;
    private TextView deviceCodename;
    private TextView deviceBuild;
    private TextView deviceKernel;
    private TextView connStatus;
    private TextView connDot;
    private TextView wdStatus;
    private EditText pairCodeInput;
    private EditText pairPortInput;
    private EditText connectPortInput;
    private TextView btnConnect;
    private TextView btnDisconnect;

    private boolean busy;
    private boolean rootActive;
    private boolean adbConnected;
    private int progressPct = 0;

    public RootView(Context context, Host host) {
        super(context);
        this.c = context;
        this.host = host;
        setFillViewport(true);
        setVerticalScrollBarEnabled(false);
        setOverScrollMode(OVER_SCROLL_NEVER);
        build();
    }

    private LinearLayout healthTile(String label, TextView[] valueOut, int accent) {
        LinearLayout tile = new LinearLayout(c);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setPadding(Ui.dp(c, 15), Ui.dp(c, 12), Ui.dp(c, 15), Ui.dp(c, 12));
        tile.setBackground(Ui.insetBg(c));
        TextView lab = Ui.eyebrow(c, label, accent);
        Ui.add(tile, lab, -1, -2);
        TextView val = Ui.tv(c, "—", 14.5f, Ui.TEXT, true);
        Ui.add(tile, val, -1, -2, 0f, 0, 7, 0, 0);
        valueOut[0] = val;
        return tile;
    }

    private void addInfoRow(LinearLayout parent, String label, TextView[] out, boolean mono) {
        LinearLayout row = Ui.row(c);
        row.setPadding(0, Ui.dp(c, 5), 0, Ui.dp(c, 5));
        TextView lab = Ui.tv(c, label, 12f, Ui.MUTED, false);
        row.addView(lab, new LinearLayout.LayoutParams(Ui.dp(c, 86), LinearLayout.LayoutParams.WRAP_CONTENT));
        TextView val = Ui.tv(c, "—", 13f, Ui.TEXT, false);
        if (mono) val.setTypeface(Ui.mono());
        row.addView(val, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        parent.addView(row);
        out[0] = val;
    }

    private void addBullet(LinearLayout parent, String text, int accent) {
        LinearLayout row = Ui.row(c);
        row.setGravity(Gravity.TOP);
        TextView dot = Ui.tv(c, "●", 9f, accent, true);
        row.addView(dot, new LinearLayout.LayoutParams(Ui.dp(c, 17), LinearLayout.LayoutParams.WRAP_CONTENT));
        TextView body = Ui.tv(c, text, 12.8f, Ui.TEXT_2, false);
        row.addView(body, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        Ui.add(parent, row, -1, -2, 0f, 0, 0, 0, 8);
    }

    private void build() {
        LinearLayout content = new LinearLayout(c);
        content.setOrientation(LinearLayout.HORIZONTAL);
        content.setBaselineAligned(false);
        content.setPadding(Ui.dp(c, 28), Ui.dp(c, 8), Ui.dp(c, 28), Ui.dp(c, 28));

        LinearLayout left = new LinearLayout(c);
        left.setOrientation(LinearLayout.VERTICAL);
        LinearLayout right = new LinearLayout(c);
        right.setOrientation(LinearLayout.VERTICAL);
        Ui.add(content, left, 0, -2, 1.05f, 0, 0, 11, 0);
        Ui.add(content, right, 0, -2, 0.95f, 10, 0, 0, 0);

        // ------------------------------------------------ hero card
        LinearLayout hero = Ui.card(c);
        LinearLayout top = Ui.row(c);
        top.setGravity(Gravity.CENTER_VERTICAL);
        pulse = new PulseView(c);
        top.addView(pulse, new LinearLayout.LayoutParams(Ui.dp(c, 116), Ui.dp(c, 116)));
        LinearLayout heroText = new LinearLayout(c);
        heroText.setOrientation(LinearLayout.VERTICAL);
        heroText.setPadding(Ui.dp(c, 14), 0, 0, 0);
        statusEyebrow = Ui.eyebrow(c, "ROOT ENGINE · OFFLINE", Ui.MUTED);
        heroText.addView(statusEyebrow, new LinearLayout.LayoutParams(-1, -2));
        statusTitle = Ui.tv(c, "Connect your headset", 25f, Ui.TEXT, true);
        statusTitle.setLetterSpacing(-0.015f);
        Ui.add(heroText, statusTitle, -1, -2, 0f, 0, 6, 0, 0);
        statusBody = Ui.tv(c, "Pair wireless debugging once, then connect. No PC needed.", 13.5f, Ui.TEXT_2, false);
        Ui.add(heroText, statusBody, -1, -2, 0f, 0, 7, 0, 0);
        top.addView(heroText, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        Ui.add(hero, top, -1, -2);

        progress = new LineProgress(c);
        Ui.add(hero, progress, -1, 26, 0f, 0, 14, 0, 0);
        progressText = Ui.tv(c, "Idle", 12f, Ui.MUTED, false);
        Ui.add(hero, progressText, -1, -2, 0f, 0, 4, 0, 0);

        LinearLayout actions = Ui.row(c);
        btnAcquire = Ui.button(c, "ACQUIRE TEMPORARY ROOT", true);
        btnAcquire.setOnClickListener(v -> host.onAcquireClicked());
        actions.addView(btnAcquire, new LinearLayout.LayoutParams(0, Ui.dp(c, 56), 1f));
        btnCancel = Ui.button(c, "CANCEL", false);
        btnCancel.setOnClickListener(v -> host.onCancelClicked());
        LinearLayout.LayoutParams cancelLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, Ui.dp(c, 56));
        cancelLp.setMargins(Ui.dp(c, 10), 0, 0, 0);
        actions.addView(btnCancel, cancelLp);
        btnCancel.setVisibility(GONE);
        Ui.add(hero, actions, -1, 56, 0f, 0, 14, 0, 0);

        LinearLayout quick = Ui.row(c);
        btnCheck = Ui.smallButton(c, "CHECK ROOT", Ui.CYAN);
        btnCheck.setOnClickListener(v -> host.onCheckRootClicked());
        btnManager = Ui.smallButton(c, "OPEN SUKISU", Ui.VIOLET);
        btnManager.setOnClickListener(v -> host.onOpenManagerClicked());
        quick.addView(btnCheck);
        LinearLayout.LayoutParams mgrLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        mgrLp.setMargins(Ui.dp(c, 8), 0, 0, 0);
        quick.addView(btnManager, mgrLp);
        Ui.add(hero, quick, -1, -2, 0f, 0, 12, 0, 0);

        resultText = Ui.tv(c, "Root is temporary and resets on reboot.", 12.5f, Ui.TEXT_2, false);
        Ui.add(hero, resultText, -1, -2, 0f, 0, 10, 0, 0);
        Ui.add(left, hero, -1, -2);

        // ------------------------------------------------ health tiles
        LinearLayout health = Ui.row(c);
        TextView[] outS = new TextView[1];
        TextView[] outK = new TextView[1];
        TextView[] outA = new TextView[1];
        LinearLayout tileS = healthTile("SELINUX", outS, Ui.GREEN);
        LinearLayout tileK = healthTile("SUPERUSER", outK, Ui.VIOLET);
        LinearLayout tileA = healthTile("ADB LINK", outA, Ui.CYAN);
        healthSelinux = outS[0];
        healthKsu = outK[0];
        healthAdb = outA[0];
        health.addView(tileS, new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout.LayoutParams kLp = new LinearLayout.LayoutParams(0, -2, 1f);
        kLp.setMargins(Ui.dp(c, 9), 0, 0, 0);
        health.addView(tileK, kLp);
        LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(0, -2, 1f);
        aLp.setMargins(Ui.dp(c, 9), 0, 0, 0);
        health.addView(tileA, aLp);
        Ui.add(left, health, -1, -2, 0f, 0, 12, 0, 0);

        // ------------------------------------------------ device card
        LinearLayout device = Ui.card(c);
        Ui.add(device, Ui.eyebrow(c, "HEADSET", Ui.CYAN), -1, -2);
        TextView[] vModel = new TextView[1];
        TextView[] vCode = new TextView[1];
        TextView[] vBuild = new TextView[1];
        TextView[] vKernel = new TextView[1];
        Ui.add(device, Ui.spacer(c, 4), -1, 4);
        addInfoRow(device, "Model", vModel, false);
        addInfoRow(device, "Codename", vCode, false);
        addInfoRow(device, "Build", vBuild, true);
        addInfoRow(device, "Kernel", vKernel, true);
        deviceModel = vModel[0];
        deviceCodename = vCode[0];
        deviceBuild = vBuild[0];
        deviceKernel = vKernel[0];
        Ui.add(left, device, -1, -2, 0f, 0, 12, 0, 0);

        // ------------------------------------------------ connection card
        LinearLayout conn = Ui.card(c);
        Ui.add(conn, Ui.eyebrow(c, "WIRELESS ADB", Ui.CYAN), -1, -2);
        LinearLayout connRow = Ui.row(c);
        connDot = Ui.tv(c, "●", 11f, Ui.MUTED, true);
        connRow.addView(connDot, new LinearLayout.LayoutParams(Ui.dp(c, 18), -2));
        connStatus = Ui.tv(c, "Not connected", 14f, Ui.TEXT, true);
        connRow.addView(connStatus, new LinearLayout.LayoutParams(0, -2, 1f));
        Ui.add(conn, connRow, -1, -2, 0f, 0, 8, 0, 0);
        TextView connHelp = Ui.tv(c,
                "On the headset: Settings → Developer → Wireless debugging. Pair once, then connect from the headset itself.",
                12.5f, Ui.TEXT_2, false);
        Ui.add(conn, connHelp, -1, -2, 0f, 0, 5, 0, 0);

        TextView btnWireless = Ui.button(c, "OPEN WIRELESS DEBUGGING SETTINGS", false);
        btnWireless.setOnClickListener(v -> host.onOpenWireless());
        Ui.add(conn, btnWireless, -1, 48, 0f, 0, 12, 0, 0);

        Ui.add(conn, Ui.divider(c), -1, 1, 0f, 0, 14, 0, 0);

        Ui.add(conn, Ui.eyebrow(c, "1 · PAIR WITH CODE", Ui.MUTED), -1, -2, 0f, 0, 12, 0, 0);
        LinearLayout pairRow = Ui.row(c);
        pairCodeInput = Ui.input(c, "6-digit code", InputType.TYPE_CLASS_NUMBER);
        pairPortInput = Ui.numInput(c, "Pairing port");
        TextView btnPair = Ui.button(c, "PAIR", false);
        btnPair.setOnClickListener(v -> host.onPairClicked(pairCodeInput.getText().toString().trim(),
                pairPortInput.getText().toString().trim()));
        pairRow.addView(pairCodeInput, new LinearLayout.LayoutParams(0, Ui.dp(c, 46), 1.1f));
        LinearLayout.LayoutParams ppLp = new LinearLayout.LayoutParams(0, Ui.dp(c, 46), 0.9f);
        ppLp.setMargins(Ui.dp(c, 8), 0, 0, 0);
        pairRow.addView(pairPortInput, ppLp);
        LinearLayout.LayoutParams pairBtnLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, Ui.dp(c, 46));
        pairBtnLp.setMargins(Ui.dp(c, 8), 0, 0, 0);
        btnPair.setPadding(Ui.dp(c, 16), 0, Ui.dp(c, 16), 0);
        pairRow.addView(btnPair, pairBtnLp);
        Ui.add(conn, pairRow, -1, 46, 0f, 0, 8, 0, 0);

        Ui.add(conn, Ui.eyebrow(c, "2 · CONNECT", Ui.MUTED), -1, -2, 0f, 0, 12, 0, 0);
        LinearLayout connInputRow = Ui.row(c);
        connectPortInput = Ui.numInput(c, "Connect port (e.g. 5555)");
        connectPortInput.setText(prefsPort());
        btnConnect = Ui.button(c, "CONNECT", false);
        btnConnect.setOnClickListener(v -> host.onConnectClicked(connectPortInput.getText().toString().trim()));
        connInputRow.addView(connectPortInput, new LinearLayout.LayoutParams(0, Ui.dp(c, 46), 1f));
        LinearLayout.LayoutParams connBtnLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, Ui.dp(c, 46));
        connBtnLp.setMargins(Ui.dp(c, 8), 0, 0, 0);
        btnConnect.setPadding(Ui.dp(c, 16), 0, Ui.dp(c, 16), 0);
        connInputRow.addView(btnConnect, connBtnLp);
        Ui.add(conn, connInputRow, -1, 46, 0f, 0, 8, 0, 0);

        LinearLayout discRow = Ui.row(c);
        TextView btnAuto = Ui.smallButton(c, "AUTO DISCOVER", Ui.CYAN);
        btnAuto.setOnClickListener(v -> host.onAutoConnectClicked());
        btnDisconnect = Ui.smallButton(c, "DISCONNECT", Ui.RED);
        btnDisconnect.setOnClickListener(v -> host.onDisconnectClicked());
        btnDisconnect.setVisibility(GONE);
        discRow.addView(btnAuto);
        LinearLayout.LayoutParams disLp = new LinearLayout.LayoutParams(-2, -2);
        disLp.setMargins(Ui.dp(c, 8), 0, 0, 0);
        discRow.addView(btnDisconnect, disLp);
        Ui.add(conn, discRow, -1, -2, 0f, 0, 10, 0, 0);

        wdStatus = Ui.tv(c, "", 12.5f, Ui.CYAN, false);
        Ui.add(conn, wdStatus, -1, -2, 0f, 0, 10, 0, 0);
        Ui.add(right, conn, -1, -2);

        // ------------------------------------------------ safety card
        LinearLayout safety = Ui.card(c);
        Ui.add(safety, Ui.eyebrow(c, "GAME-SAFE BY DESIGN", Ui.GREEN), -1, -2);
        Ui.add(safety, Ui.spacer(c, 10), -1, 10);
        addBullet(safety, "SELinux returns to Enforcing after setup when the KernelSU policy allows it.", Ui.GREEN);
        addBullet(safety, "No global app_process64 mount shim is used.", Ui.CYAN);
        addBullet(safety, "The Mochi exploit binary and its temporary su are deleted after KernelSU is live.", Ui.VIOLET);
        addBullet(safety, "Game Shield hides root from Meta App Safety before a game starts, without changing game files.", Ui.AMBER);
        TextView note = Ui.tv(c,
                "Temporary root lives in RAM until reboot. SELinux may stay Permissive only if Enforcing breaks su.",
                12f, Ui.MUTED, false);
        Ui.add(safety, note, -1, -2, 0f, 0, 4, 0, 0);
        Ui.add(right, safety, -1, -2, 0f, 0, 12, 0, 0);

        addView(content, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
    }

    private String prefsPort() {
        return c.getSharedPreferences("a2root", Context.MODE_PRIVATE).getString("adb_port", "5555");
    }

    public String pairCodeText() {
        return pairCodeInput.getText().toString().trim();
    }

    public String pairPortText() {
        return pairPortInput.getText().toString().trim();
    }

    public String connectPortText() {
        return connectPortInput.getText().toString().trim();
    }

    public void setConnectPort(String port) {
        connectPortInput.setText(port);
    }

    public void setConnectionMessage(String msg, int color) {
        wdStatus.setTextColor(color);
        wdStatus.setText(msg == null ? "" : msg);
    }

    public void setBusy(boolean value) {
        busy = value;
        btnAcquire.setEnabled(!busy);
        btnAcquire.setAlpha(busy ? 0.55f : 1f);
        btnCancel.setVisibility(busy ? VISIBLE : GONE);
        btnCheck.setEnabled(!busy);
        btnManager.setEnabled(!busy);
        if (busy) {
            pulse.setMode(1);
            progressPct = 0;
            progress.setProgress(0, true);
            progressText.setText("0%  ·  STARTING");
            statusEyebrow.setText("ROOT ENGINE · STARTING");
            statusEyebrow.setTextColor(Ui.CYAN);
            statusTitle.setText("Working on root");
            statusBody.setText("Keep the headset awake. Do not open another app while the engine runs.");
            btnAcquire.setText("ENGINE RUNNING…");
            resultText.setText("Root engine running. Live details go to Console.");
            resultText.setTextColor(Ui.TEXT_2);
        } else {
            progress.setProgress(progressPct, false);
            updateRootVisuals();
        }
    }

    public void setProgress(String stage, int pct, String detail) {
        progressPct = Math.max(0, Math.min(100, pct));
        progress.setProgress(progressPct, true);
        String d = detail == null ? "" : detail.trim();
        progressText.setText(progressPct + "%  ·  " + stage + (d.isEmpty() ? "" : "  ·  " + Ui.trim(d, 76)));
        statusEyebrow.setText("ROOT ENGINE · " + stage);
        statusEyebrow.setTextColor(Ui.CYAN);
        statusTitle.setText(pretty(stage));
        statusBody.setText(d.isEmpty() ? "Working…" : d);
        pulse.setMode(1);
    }

    private static String pretty(String stage) {
        if (stage == null || stage.isEmpty()) return "Working";
        String low = stage.toLowerCase();
        if (low.contains("upload")) return "Uploading engine";
        if (low.contains("exploit")) return "Running kernel exploit";
        if (low.contains("sukisu") || low.contains("superuser")) return "Setting up KernelSU";
        if (low.contains("selinux")) return "Restoring SELinux";
        if (low.contains("verify") || low.contains("root")) return "Verifying root";
        if (low.contains("connect")) return "Connecting to headset";
        if (low.contains("read")) return "Reading headset";
        if (low.contains("finaliz")) return "Finalizing";
        return "Working on root";
    }

    public void setResult(String msg, boolean ok) {
        resultText.setTextColor(ok ? Ui.TEXT_2 : 0xFFFFB4C2);
        resultText.setText(msg == null ? "" : msg);
    }

    private void updateRootVisuals() {
        if (busy) return;
        if (rootActive) {
            pulse.setMode(2);
            statusEyebrow.setText("ROOT ENGINE · ONLINE");
            statusEyebrow.setTextColor(Ui.GREEN);
            statusTitle.setText("Temporary root active");
            statusBody.setText("Root stays live until the headset reboots. Game Shield is ready.");
            btnAcquire.setText("RE-VERIFY ROOT");
            progressPct = 100;
            progress.setProgress(100, false);
            progressText.setText("100%  ·  ROOT ACTIVE");
        } else if (adbConnected) {
            pulse.setMode(0);
            statusEyebrow.setText("ROOT ENGINE · STANDBY");
            statusEyebrow.setTextColor(Ui.CYAN);
            statusTitle.setText("Ready to acquire");
            statusBody.setText("ADB is linked. The engine reads your firmware and picks the right exploit.");
            btnAcquire.setText("ACQUIRE TEMPORARY ROOT");
            progressPct = 0;
            progress.setProgress(0, false);
            progressText.setText("Idle · ready");
        } else {
            pulse.setMode(0);
            statusEyebrow.setText("ROOT ENGINE · OFFLINE");
            statusEyebrow.setTextColor(Ui.MUTED);
            statusTitle.setText("Connect your headset");
            statusBody.setText("Pair wireless debugging once, then connect. No PC needed.");
            btnAcquire.setText("ACQUIRE TEMPORARY ROOT");
            progressPct = 0;
            progress.setProgress(0, false);
            progressText.setText("Idle · waiting for ADB");
        }
        btnAcquire.setEnabled(!busy);
        btnAcquire.setAlpha(busy ? 0.55f : 1f);
    }

    public void setRootState(boolean active, String route, String enforce, boolean adbConn, String endpoint) {
        rootActive = active;
        adbConnected = adbConn;

        String enf = enforce == null ? "" : enforce;
        if (enf.isEmpty()) {
            healthSelinux.setText(active ? "Unknown" : "—");
            healthSelinux.setTextColor(Ui.MUTED);
        } else {
            healthSelinux.setText(enf);
            healthSelinux.setTextColor("Enforcing".equals(enf) ? Ui.GREEN : Ui.AMBER);
        }
        if (active) {
            boolean direct = "su".equals(route);
            healthKsu.setText(direct ? "Direct su" : "ADB bridge");
            healthKsu.setTextColor(direct ? Ui.GREEN : Ui.CYAN);
        } else {
            healthKsu.setText("Not loaded");
            healthKsu.setTextColor(Ui.MUTED);
        }
        if (adbConn) {
            healthAdb.setText("Linked");
            healthAdb.setTextColor(Ui.GREEN);
            connStatus.setText("Connected" + (endpoint == null || endpoint.isEmpty() ? "" : " · " + endpoint));
            connStatus.setTextColor(Ui.TEXT);
            connDot.setTextColor(Ui.GREEN);
            btnDisconnect.setVisibility(VISIBLE);
            btnConnect.setText("RECONNECT");
        } else {
            healthAdb.setText("Offline");
            healthAdb.setTextColor(Ui.MUTED);
            connStatus.setText("Not connected");
            connStatus.setTextColor(Ui.TEXT);
            connDot.setTextColor(Ui.MUTED);
            btnDisconnect.setVisibility(GONE);
            btnConnect.setText("CONNECT");
        }
        updateRootVisuals();
    }

    public void setSnapshot(String device, String build, String kernel, String model) {
        deviceModel.setText(model == null || model.isEmpty() ? "—" : model);
        deviceCodename.setText(device == null || device.isEmpty() ? "—" : device);
        deviceBuild.setText(build == null || build.isEmpty() ? "—" : build);
        deviceKernel.setText(kernel == null || kernel.isEmpty() ? "—" : kernel);
    }
}
