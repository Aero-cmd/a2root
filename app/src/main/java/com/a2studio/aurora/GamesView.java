package com.a2studio.aurora;

import android.content.Context;
import android.graphics.Color;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Game Shield, featured GILLA launcher, game library and per-app root grants. */
public final class GamesView extends ScrollView {
    public interface Host {
        void onGrant(Ksu.AppEntry app, TextView button);

        void onLaunch(Ksu.AppEntry app);

        void onShieldArm();

        void onShieldStop();

        void onAutoShieldChanged(boolean on);

        void onGamesRefresh();

        void onOpenRoot();
    }

    private final Context c;
    private final Host host;

    private PulseView shieldPulse;
    private TextView shieldTitle;
    private TextView shieldDetail;
    private LineProgress shieldProgress;
    private TextView btnArm;
    private TextView btnStop;
    private TextView btnRootHelp;
    private ToggleView autoToggle;

    private TextView btnGillaLaunch;
    private TextView btnGillaGrant;
    private TextView gillaStatus;
    private LinearLayout gamesContainer;
    private LinearLayout appsContainer;
    private EditText searchInput;
    private TextView launchNote;
    private TextView gamesHint;

    private final List<Ksu.AppEntry> apps = new ArrayList<>();
    private Ksu.AppEntry gilla;
    private boolean autoShield = true;
    private boolean shieldBusy = false;

    public GamesView(Context context, Host host) {
        super(context);
        this.c = context;
        this.host = host;
        setFillViewport(true);
        setVerticalScrollBarEnabled(false);
        setOverScrollMode(OVER_SCROLL_NEVER);
        build();
    }

    private String monogram(String label) {
        if (label == null || label.trim().isEmpty()) return "A";
        String t = label.trim();
        return t.substring(0, 1).toUpperCase(Locale.US);
    }

    private TextView grantButton(final Ksu.AppEntry app) {
        boolean granted = Ksu.isGrantedLocally(c, app.pkg);
        final TextView b = Ui.smallButton(c, granted ? "GRANTED" : "GRANT", granted ? Ui.GREEN : app.isGilla() ? Ui.AMBER : Ui.CYAN);
        if (granted) {
            b.setEnabled(false);
            b.setAlpha(0.9f);
        } else {
            b.setOnClickListener(v -> host.onGrant(app, b));
        }
        return b;
    }

    private LinearLayout appRow(final Ksu.AppEntry app, boolean withLaunch) {
        LinearLayout row = Ui.row(c);
        row.setPadding(0, Ui.dp(c, 7), 0, Ui.dp(c, 7));
        int from = app.isGilla() ? Ui.AMBER : app.game ? Ui.CYAN : Ui.VIOLET;
        TextView mark = Ui.tv(c, monogram(app.label), 17f, Ui.DARK_TEXT, true);
        mark.setGravity(Gravity.CENTER);
        mark.setBackground(Ui.gradient(from, Ui.VIOLET, 14, c));
        row.addView(mark, new LinearLayout.LayoutParams(Ui.dp(c, 42), Ui.dp(c, 42)));

        LinearLayout text = new LinearLayout(c);
        text.setOrientation(LinearLayout.VERTICAL);
        text.setPadding(Ui.dp(c, 12), 0, Ui.dp(c, 6), 0);
        TextView name = Ui.tv(c, app.label, 14.5f, Ui.TEXT, true);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        text.addView(name, new LinearLayout.LayoutParams(-1, -2));
        TextView pkg = Ui.tv(c, app.pkg + (app.isGilla() ? "  ·  SHIELD READY" : ""), 11f,
                app.isGilla() ? Ui.AMBER : Ui.MUTED, false);
        pkg.setTypeface(Ui.mono());
        pkg.setSingleLine(true);
        pkg.setEllipsize(android.text.TextUtils.TruncateAt.END);
        Ui.add(text, pkg, -1, -2, 0f, 0, 3, 0, 0);
        row.addView(text, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView grant = grantButton(app);
        row.addView(grant, new LinearLayout.LayoutParams(-2, -2));
        if (withLaunch) {
            TextView launch = Ui.smallButton(c, "LAUNCH", Ui.CYAN);
            launch.setOnClickListener(v -> host.onLaunch(app));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.setMargins(Ui.dp(c, 7), 0, 0, 0);
            row.addView(launch, lp);
        }
        return row;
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

        // ------------------------------------------------ shield card
        LinearLayout shield = Ui.card(c);
        Ui.add(shield, Ui.eyebrow(c, "GAME SHIELD", Ui.GREEN), -1, -2);
        LinearLayout shieldTop = Ui.row(c);
        shieldTop.setPadding(0, Ui.dp(c, 8), 0, 0);
        shieldPulse = new PulseView(c);
        shieldTop.addView(shieldPulse, new LinearLayout.LayoutParams(Ui.dp(c, 92), Ui.dp(c, 92)));
        LinearLayout shieldText = new LinearLayout(c);
        shieldText.setOrientation(LinearLayout.VERTICAL);
        shieldText.setPadding(Ui.dp(c, 12), 0, 0, 0);
        shieldTitle = Ui.tv(c, "Shield disarmed", 21f, Ui.TEXT, true);
        shieldDetail = Ui.tv(c, "Arm before launch, or tap LAUNCH and A2ROOT arms it for you.", 13f, Ui.TEXT_2, false);
        shieldText.addView(shieldTitle, new LinearLayout.LayoutParams(-1, -2));
        Ui.add(shieldText, shieldDetail, -1, -2, 0f, 0, 6, 0, 0);
        shieldTop.addView(shieldText, new LinearLayout.LayoutParams(0, -2, 1f));
        Ui.add(shield, shieldTop, -1, -2);

        shieldProgress = new LineProgress(c);
        Ui.add(shield, shieldProgress, -1, 22, 0f, 0, 8, 0, 0);

        LinearLayout shieldBtns = Ui.row(c);
        btnArm = Ui.button(c, "ARM SHIELD", true);
        btnArm.setOnClickListener(v -> host.onShieldArm());
        shieldBtns.addView(btnArm, new LinearLayout.LayoutParams(0, Ui.dp(c, 52), 1f));
        btnStop = Ui.button(c, "DISARM", false);
        btnStop.setOnClickListener(v -> host.onShieldStop());
        LinearLayout.LayoutParams stopLp = new LinearLayout.LayoutParams(-2, Ui.dp(c, 52));
        stopLp.setMargins(Ui.dp(c, 8), 0, 0, 0);
        shieldBtns.addView(btnStop, stopLp);
        btnStop.setVisibility(GONE);
        Ui.add(shield, shieldBtns, -1, 52, 0f, 0, 10, 0, 0);

        LinearLayout autoRow = Ui.row(c);
        autoToggle = new ToggleView(c);
        autoToggle.setChecked(autoShield);
        autoToggle.setOnCheckedChangeListener(checked -> {
            autoShield = checked;
            host.onAutoShieldChanged(checked);
            updateGillaButton();
        });
        autoRow.addView(autoToggle, new LinearLayout.LayoutParams(Ui.dp(c, 56), Ui.dp(c, 32)));
        LinearLayout autoText = new LinearLayout(c);
        autoText.setOrientation(LinearLayout.VERTICAL);
        autoText.setPadding(Ui.dp(c, 12), 0, 0, 0);
        TextView autoTitle = Ui.tv(c, "AUTO-ARM ON LAUNCH", 12f, Ui.TEXT, true);
        autoTitle.setLetterSpacing(0.08f);
        autoText.addView(autoTitle);
        TextView autoSub = Ui.tv(c, "Arm the shield before every game launch.", 12f, Ui.TEXT_2, false);
        Ui.add(autoText, autoSub, -1, -2, 0f, 0, 3, 0, 0);
        autoRow.addView(autoText, new LinearLayout.LayoutParams(0, -2, 1f));
        Ui.add(shield, autoRow, -1, -2, 0f, 0, 12, 0, 0);

        TextView shieldNote = Ui.tv(c,
                "Injects rootbypass.js into Meta App Safety only. No game file is changed. GILLA's own in-game integrity check is not modified.",
                11.8f, Ui.MUTED, false);
        Ui.add(shield, shieldNote, -1, -2, 0f, 0, 10, 0, 0);

        btnRootHelp = Ui.smallButton(c, "ROOT NOT ACTIVE · GO TO ROOT", Ui.AMBER);
        btnRootHelp.setOnClickListener(v -> host.onOpenRoot());
        btnRootHelp.setVisibility(GONE);
        Ui.add(shield, btnRootHelp, -1, -2, 0f, 0, 10, 0, 0);
        Ui.add(left, shield, -1, -2);

        // ------------------------------------------------ featured GILLA card
        LinearLayout gillaCard = Ui.card(c);
        LinearLayout gillaTop = Ui.row(c);
        gillaTop.addView(Ui.eyebrow(c, "FEATURED GAME", Ui.AMBER));
        LinearLayout.LayoutParams pillLp = new LinearLayout.LayoutParams(-2, -2);
        pillLp.setMargins(Ui.dp(c, 10), 0, 0, 0);
        gillaTop.addView(Ui.pill(c, "ROOT HIDING", Ui.AMBER), pillLp);
        Ui.add(gillaCard, gillaTop, -1, -2);
        TextView gillaTitle = Ui.tv(c, "GILLA", 25f, Ui.TEXT, true);
        gillaTitle.setLetterSpacing(0.02f);
        Ui.add(gillaCard, gillaTitle, -1, -2, 0f, 0, 8, 0, 0);
        TextView gillaPkg = Ui.tv(c, "com.playgilla.gilla", 11.5f, Ui.MUTED, false);
        gillaPkg.setTypeface(Ui.mono());
        Ui.add(gillaCard, gillaPkg, -1, -2, 0f, 0, 3, 0, 0);
        TextView gillaDesc = Ui.tv(c,
                "A2ROOT hides su, root packages, build properties and mounts from Meta App Safety before GILLA starts. "
                        + "The launch goes through the Quest library path so the VR session starts correctly.",
                13f, Ui.TEXT_2, false);
        Ui.add(gillaCard, gillaDesc, -1, -2, 0f, 0, 10, 0, 0);
        gillaStatus = Ui.tv(c, "Checking install…", 12.5f, Ui.AMBER, false);
        Ui.add(gillaCard, gillaStatus, -1, -2, 0f, 0, 8, 0, 0);
        LinearLayout gillaBtns = Ui.row(c);
        btnGillaLaunch = Ui.button(c, "LAUNCH GILLA WITH SHIELD", true);
        btnGillaLaunch.setOnClickListener(v -> {
            if (gilla != null) host.onLaunch(gilla);
        });
        gillaBtns.addView(btnGillaLaunch, new LinearLayout.LayoutParams(0, Ui.dp(c, 54), 1f));
        btnGillaGrant = Ui.smallButton(c, "GRANT ROOT", Ui.AMBER);
        btnGillaGrant.setOnClickListener(v -> {
            if (gilla != null) host.onGrant(gilla, btnGillaGrant);
        });
        LinearLayout.LayoutParams ggLp = new LinearLayout.LayoutParams(-2, Ui.dp(c, 46));
        ggLp.setMargins(Ui.dp(c, 8), 0, 0, 0);
        gillaBtns.addView(btnGillaGrant, ggLp);
        Ui.add(gillaCard, gillaBtns, -1, 54, 0f, 0, 12, 0, 0);
        Ui.add(left, gillaCard, -1, -2, 0f, 0, 12, 0, 0);

        // ------------------------------------------------ game library card
        LinearLayout library = Ui.card(c);
        LinearLayout libTop = Ui.row(c);
        libTop.addView(Ui.eyebrow(c, "GAME LIBRARY", Ui.CYAN));
        libTop.addView(new View(c), new LinearLayout.LayoutParams(0, 1, 1f));
        TextView btnRefresh = Ui.smallButton(c, "REFRESH", Ui.CYAN);
        btnRefresh.setOnClickListener(v -> host.onGamesRefresh());
        libTop.addView(btnRefresh);
        Ui.add(library, libTop, -1, -2);
        TextView libHelp = Ui.tv(c,
                "Launch through the Quest library path, with or without the shield. Grant root only if a game needs su itself.",
                12.5f, Ui.TEXT_2, false);
        Ui.add(library, libHelp, -1, -2, 0f, 0, 6, 0, 0);
        launchNote = Ui.tv(c, "", 12.5f, Ui.CYAN, false);
        launchNote.setVisibility(GONE);
        Ui.add(library, launchNote, -1, -2, 0f, 0, 6, 0, 0);
        gamesContainer = new LinearLayout(c);
        gamesContainer.setOrientation(LinearLayout.VERTICAL);
        Ui.add(library, gamesContainer, -1, -2, 0f, 0, 8, 0, 0);
        gamesHint = Ui.tv(c, "Loading installed games…", 12.5f, Ui.MUTED, false);
        Ui.add(library, gamesHint, -1, -2, 0f, 0, 4, 0, 0);
        Ui.add(right, library, -1, -2);

        // ------------------------------------------------ root access card
        LinearLayout access = Ui.card(c);
        Ui.add(access, Ui.eyebrow(c, "ROOT ACCESS", Ui.VIOLET), -1, -2);
        TextView accessHelp = Ui.tv(c,
                "Grant an app access to su through the KernelSU driver. Grants are listed here until the allowlist is cleared.",
                12.5f, Ui.TEXT_2, false);
        Ui.add(access, accessHelp, -1, -2, 0f, 0, 6, 0, 0);
        searchInput = Ui.input(c, "Search apps", InputType.TYPE_CLASS_TEXT);
        searchInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                rebuildApps();
            }
        });
        Ui.add(access, searchInput, -1, 46, 0f, 0, 10, 0, 0);
        appsContainer = new LinearLayout(c);
        appsContainer.setOrientation(LinearLayout.VERTICAL);
        Ui.add(access, appsContainer, -1, -2, 0f, 0, 8, 0, 0);
        Ui.add(right, access, -1, -2, 0f, 0, 12, 0, 0);

        addView(content, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
    }

    public void onShown() {
        rebuildGames();
        rebuildApps();
    }

    public void setApps(List<Ksu.AppEntry> list) {
        apps.clear();
        if (list != null) apps.addAll(list);
        gilla = null;
        for (Ksu.AppEntry a : apps) {
            if (a.isGilla()) {
                gilla = a;
                break;
            }
        }
        updateGillaCard();
        rebuildGames();
        rebuildApps();
    }

    private void updateGillaCard() {
        if (gilla == null) {
            gillaStatus.setText("GILLA is not installed on this profile. Install it from the Quest store, then tap REFRESH.");
            gillaStatus.setTextColor(Ui.MUTED);
            btnGillaLaunch.setText("GILLA NOT INSTALLED");
            btnGillaLaunch.setEnabled(false);
            btnGillaLaunch.setAlpha(0.5f);
            btnGillaGrant.setVisibility(GONE);
            return;
        }
        btnGillaGrant.setVisibility(VISIBLE);
        boolean granted = Ksu.isGrantedLocally(c, gilla.pkg);
        if (granted) {
            btnGillaGrant.setText("GRANTED");
            btnGillaGrant.setTextColor(Ui.GREEN);
            btnGillaGrant.setBackground(Ui.chipBg(c, Ui.GREEN));
            btnGillaGrant.setEnabled(false);
            btnGillaGrant.setAlpha(0.9f);
        } else {
            btnGillaGrant.setText("GRANT ROOT");
            btnGillaGrant.setTextColor(Ui.AMBER);
            btnGillaGrant.setBackground(Ui.chipBg(c, Ui.AMBER));
            btnGillaGrant.setEnabled(true);
            btnGillaGrant.setAlpha(1f);
            btnGillaGrant.setOnClickListener(v -> {
                if (gilla != null) host.onGrant(gilla, btnGillaGrant);
            });
        }
        gillaStatus.setText("Installed" + (granted ? " · root access granted" : " · root access not granted"));
        gillaStatus.setTextColor(granted ? Ui.GREEN : Ui.AMBER);
        updateGillaButton();
    }

    private void updateGillaButton() {
        if (gilla == null) return;
        boolean enabled = !shieldBusy;
        btnGillaLaunch.setEnabled(enabled);
        btnGillaLaunch.setAlpha(enabled ? 1f : 0.55f);
        btnGillaLaunch.setText(autoShield ? "LAUNCH GILLA WITH SHIELD" : "LAUNCH GILLA");
    }

    private void rebuildGames() {
        if (gamesContainer == null) return;
        gamesContainer.removeAllViews();
        final List<Ksu.AppEntry> list = new ArrayList<>();
        for (Ksu.AppEntry a : apps) {
            if (a.pkg.equals(c.getPackageName()) || Ksu.MANAGER_PACKAGE.equals(a.pkg)) continue;
            if (a.game || a.isGilla()) {
                if (!a.system || a.isGilla() || Ksu.isKnownGame(a.pkg)) list.add(a);
            }
        }
        if (list.isEmpty()) {
            gamesHint.setText("No games detected yet. Use ROOT ACCESS below, or tap REFRESH.");
            gamesHint.setVisibility(VISIBLE);
            return;
        }
        int limit = Math.min(list.size(), 14);
        for (int i = 0; i < limit; i++) {
            LinearLayout row = appRow(list.get(i), true);
            gamesContainer.addView(row);
            if (i < limit - 1) gamesContainer.addView(Ui.divider(c), new LinearLayout.LayoutParams(-1, Ui.dp(c, 1)));
        }
        if (list.size() > limit) {
            gamesHint.setText("Showing " + limit + " of " + list.size() + " games. Use ROOT ACCESS to find the rest.");
        } else {
            gamesHint.setText(list.size() + (list.size() == 1 ? " game found" : " games found"));
        }
        gamesHint.setVisibility(VISIBLE);
    }

    private void rebuildApps() {
        if (appsContainer == null) return;
        appsContainer.removeAllViews();
        String q = searchInput == null ? "" : searchInput.getText().toString().trim().toLowerCase(Locale.US);
        List<Ksu.AppEntry> filtered = new ArrayList<>();
        for (Ksu.AppEntry a : apps) {
            if (a.pkg.equals(c.getPackageName()) || Ksu.MANAGER_PACKAGE.equals(a.pkg)) continue;
            if (a.system && !Ksu.isKnownGame(a.pkg)) continue;
            if (!q.isEmpty()) {
                if (!a.label.toLowerCase(Locale.US).contains(q) && !a.pkg.toLowerCase(Locale.US).contains(q)) continue;
            }
            filtered.add(a);
        }
        if (filtered.isEmpty()) {
            TextView empty = Ui.tv(c, apps.isEmpty() ? "Loading apps…" : "No matching apps.", 12.5f, Ui.MUTED, false);
            Ui.add(appsContainer, empty, -1, -2, 0f, 0, 6, 0, 0);
            return;
        }
        int limit = Math.min(filtered.size(), 18);
        for (int i = 0; i < limit; i++) {
            appsContainer.addView(appRow(filtered.get(i), false));
            if (i < limit - 1) appsContainer.addView(Ui.divider(c), new LinearLayout.LayoutParams(-1, Ui.dp(c, 1)));
        }
        if (filtered.size() > limit) {
            TextView more = Ui.tv(c, "Showing " + limit + " of " + filtered.size() + " apps. Type to search.", 12f, Ui.MUTED, false);
            Ui.add(appsContainer, more, -1, -2, 0f, 0, 8, 0, 0);
        }
    }

    public void applyGrantResult(TextView button, Ksu.AppEntry app, boolean ok) {
        if (app == null) return;
        if (ok) {
            if (button != null) {
                button.setText("GRANTED");
                button.setTextColor(Ui.GREEN);
                button.setBackground(Ui.chipBg(c, Ui.GREEN));
                button.setEnabled(false);
                button.setAlpha(0.9f);
            }
            if (app.isGilla()) updateGillaCard();
            rebuildGames();
            rebuildApps();
            setLaunchNote("Root granted to " + app.label + ".", false);
        } else if (button != null) {
            button.setEnabled(true);
            button.setAlpha(1f);
        }
    }

    public void setShieldStatus(Shield.Status st) {
        if (shieldBusy) return;
        if (st == null) st = new Shield.Status("off", -1, "");
        switch (st.state) {
            case "active":
                shieldPulse.setMode(2);
                shieldTitle.setText("Shield armed");
                shieldDetail.setText("App Safety PID " + st.pid + " · root hiding hooks are active. Launch a game now.");
                shieldProgress.setProgress(100, false);
                btnArm.setText("RE-ARM");
                btnArm.setEnabled(true);
                btnArm.setAlpha(1f);
                btnStop.setVisibility(VISIBLE);
                break;
            case "busy":
                shieldPulse.setMode(1);
                shieldTitle.setText("Injecting into App Safety…");
                shieldDetail.setText(st.raw);
                shieldProgress.setProgress(0, true);
                btnArm.setEnabled(false);
                btnArm.setAlpha(0.55f);
                btnStop.setVisibility(VISIBLE);
                break;
            case "waiting":
                shieldPulse.setMode(1);
                shieldTitle.setText("Waiting for App Safety");
                shieldDetail.setText(st.raw + " A2ROOT tries again every 2 s.");
                shieldProgress.setProgress(0, true);
                btnArm.setEnabled(false);
                btnArm.setAlpha(0.55f);
                btnStop.setVisibility(VISIBLE);
                break;
            case "error":
                shieldPulse.setMode(3);
                shieldTitle.setText("Shield injection failed");
                shieldDetail.setText(st.raw + " · Check Console.");
                shieldProgress.setProgress(0, false);
                btnArm.setText("RETRY");
                btnArm.setEnabled(true);
                btnArm.setAlpha(1f);
                btnStop.setVisibility(VISIBLE);
                break;
            default:
                shieldPulse.setMode(0);
                shieldTitle.setText("Shield disarmed");
                shieldDetail.setText("Arm before launch, or tap LAUNCH and A2ROOT arms it for you.");
                shieldProgress.setProgress(0, false);
                btnArm.setText("ARM SHIELD");
                btnArm.setEnabled(true);
                btnArm.setAlpha(1f);
                btnStop.setVisibility(GONE);
                break;
        }
    }

    public void setShieldBusy(boolean busy, String msg) {
        shieldBusy = busy;
        btnArm.setEnabled(!busy);
        btnArm.setAlpha(busy ? 0.55f : 1f);
        updateGillaButton();
        if (busy) {
            shieldPulse.setMode(1);
            shieldTitle.setText("Preparing Game Shield");
            shieldDetail.setText(msg == null || msg.isEmpty() ? "Working…" : msg);
            shieldProgress.setProgress(0, true);
            btnStop.setVisibility(VISIBLE);
        } else {
            shieldProgress.setProgress(0, false);
        }
    }

    public void setAutoShield(boolean on) {
        autoShield = on;
        if (autoToggle != null) autoToggle.setChecked(on);
        updateGillaButton();
    }

    public void setLaunchNote(String msg, boolean error) {
        if (launchNote == null) return;
        if (msg == null || msg.isEmpty()) {
            launchNote.setVisibility(GONE);
            return;
        }
        launchNote.setVisibility(VISIBLE);
        launchNote.setTextColor(error ? Ui.RED : Ui.CYAN);
        launchNote.setText(msg);
    }

    public void setRootAvailable(boolean available) {
        if (btnRootHelp != null) btnRootHelp.setVisibility(available ? GONE : VISIBLE);
        if (shieldTitle != null && !shieldBusy && available && "Shield disarmed".contentEquals(shieldTitle.getText())) {
            shieldDetail.setText("Root is active. Arm the shield before launch, or tap LAUNCH to auto-arm.");
        }
    }
}
