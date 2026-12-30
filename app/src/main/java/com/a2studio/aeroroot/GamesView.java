package com.a2studio.aeroroot;

import android.content.Context;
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

/** Game library launch buttons and per-app superuser grants. */
public final class GamesView extends ScrollView {
    public interface Host {
        void onGrant(Ksu.AppEntry app, TextView button);

        void onRevoke(Ksu.AppEntry app, TextView button);

        void onLaunch(Ksu.AppEntry app);

        void onGamesRefresh();

        void onOpenRoot();
    }

    private final Context c;
    private final Host host;

    private LinearLayout gamesContainer;
    private LinearLayout appsContainer;
    private EditText searchInput;
    private TextView launchNote;
    private TextView gamesHint;
    private TextView btnRootHelp;
    private View libraryCard;
    private View accessCard;

    private final List<Ksu.AppEntry> apps = new ArrayList<>();
    private boolean ksuActive = false;

    public GamesView(Context context, Host host) {
        super(context);
        this.c = context;
        this.host = host;
        setFillViewport(true);
        setVerticalScrollBarEnabled(false);
        setOverScrollMode(OVER_SCROLL_NEVER);
        build();
    }

    public void playIntro() {
        Ui.reveal(libraryCard, 0);
        Ui.reveal(accessCard, 50);
    }

    private String monogram(String label) {
        if (label == null || label.trim().isEmpty()) return "A";
        String t = label.trim();
        return t.substring(0, 1).toUpperCase(Locale.US);
    }

    private TextView grantButton(final Ksu.AppEntry app) {
        boolean granted = ksuActive && Ksu.isGrantedLocally(c, app.pkg, app.uid);
        final TextView b = Ui.smallButton(c, granted ? "REMOVE" : "GRANT", granted ? Ui.RED : Ui.CYAN);
        if (granted) {
            b.setOnClickListener(v -> host.onRevoke(app, b));
        } else {
            b.setOnClickListener(v -> host.onGrant(app, b));
        }
        return b;
    }

    private LinearLayout appRow(final Ksu.AppEntry app, boolean withLaunch) {
        LinearLayout row = Ui.row(c);
        row.setPadding(0, Ui.dp(c, 7), 0, Ui.dp(c, 7));
        int from = app.game ? Ui.CYAN : Ui.VIOLET;
        TextView mark = Ui.title(c, monogram(app.label), 17f, Ui.DARK_TEXT);
        mark.setGravity(Gravity.CENTER);
        mark.setBackground(Ui.gradient(from, Ui.VIOLET, 13, c));
        row.addView(mark, new LinearLayout.LayoutParams(Ui.dp(c, 40), Ui.dp(c, 40)));

        LinearLayout text = new LinearLayout(c);
        text.setOrientation(LinearLayout.VERTICAL);
        text.setPadding(Ui.dp(c, 12), 0, Ui.dp(c, 6), 0);
        TextView name = Ui.tv(c, app.label, 14.5f, Ui.TEXT, true);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        text.addView(name, new LinearLayout.LayoutParams(-1, -2));
        boolean isGranted = ksuActive && Ksu.isGrantedLocally(c, app.pkg, app.uid);
        TextView pkg = Ui.tv(c, app.pkg + (isGranted ? "  ·  GRANTED" : ""), 11f,
                isGranted ? Ui.GREEN : Ui.MUTED, false);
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
        content.setPadding(Ui.dp(c, 26), Ui.dp(c, 10), Ui.dp(c, 26), Ui.dp(c, 26));

        LinearLayout left = new LinearLayout(c);
        left.setOrientation(LinearLayout.VERTICAL);
        LinearLayout right = new LinearLayout(c);
        right.setOrientation(LinearLayout.VERTICAL);
        Ui.add(content, left, 0, -2, 1.05f, 0, 0, 11, 0);
        Ui.add(content, right, 0, -2, 0.95f, 10, 0, 0, 0);

        // ------------------------------------------------ game library card
        LinearLayout library = Ui.card(c);
        libraryCard = library;
        LinearLayout libTop = Ui.row(c);
        libTop.addView(Ui.eyebrow(c, "GAME LIBRARY", Ui.CYAN));
        libTop.addView(new View(c), new LinearLayout.LayoutParams(0, 1, 1f));
        TextView btnRefresh = Ui.smallButton(c, "REFRESH", Ui.CYAN);
        btnRefresh.setOnClickListener(v -> host.onGamesRefresh());
        libTop.addView(btnRefresh);
        Ui.add(library, libTop, -1, -2);
        Ui.add(library, Ui.tv(c, "Tap LAUNCH to start a game.", 12.5f, Ui.TEXT_2, false),
                -1, -2, 0f, 0, 6, 0, 0);
        launchNote = Ui.tv(c, "", 12.5f, Ui.CYAN, false);
        launchNote.setVisibility(GONE);
        Ui.add(library, launchNote, -1, -2, 0f, 0, 6, 0, 0);
        btnRootHelp = Ui.smallButton(c, "ROOT NOT ACTIVE · GO TO ROOT", Ui.AMBER);
        btnRootHelp.setOnClickListener(v -> host.onOpenRoot());
        btnRootHelp.setVisibility(GONE);
        Ui.add(library, btnRootHelp, -1, -2, 0f, 0, 8, 0, 0);
        gamesContainer = new LinearLayout(c);
        gamesContainer.setOrientation(LinearLayout.VERTICAL);
        Ui.add(library, gamesContainer, -1, -2, 0f, 0, 8, 0, 0);
        gamesHint = Ui.tv(c, "Loading games…", 12.5f, Ui.MUTED, false);
        Ui.add(library, gamesHint, -1, -2, 0f, 0, 4, 0, 0);
        Ui.add(left, library, -1, -2);

        // ------------------------------------------------ root access card
        LinearLayout access = Ui.card(c);
        accessCard = access;
        Ui.add(access, Ui.eyebrow(c, "ROOT ACCESS", Ui.VIOLET), -1, -2);
        Ui.add(access, Ui.tv(c, "Grant or remove superuser per app.", 12.5f, Ui.TEXT_2, false),
                -1, -2, 0f, 0, 6, 0, 0);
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
        Ui.add(right, access, -1, -2);

        addView(content, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
    }

    public void onShown() {
        rebuildGames();
        rebuildApps();
    }

    public void setKernelSuActive(boolean active) {
        if (ksuActive == active) return;
        ksuActive = active;
        rebuildGames();
        rebuildApps();
    }

    public void setApps(List<Ksu.AppEntry> list) {
        apps.clear();
        if (list != null) apps.addAll(list);
        rebuildGames();
        rebuildApps();
    }

    private void rebuildGames() {
        if (gamesContainer == null) return;
        gamesContainer.removeAllViews();
        final List<Ksu.AppEntry> list = new ArrayList<>();
        for (Ksu.AppEntry a : apps) {
            if (a.pkg.equals(c.getPackageName()) || Ksu.MANAGER_PACKAGE.equals(a.pkg)) continue;
            if (a.game && (!a.system || Ksu.isKnownGame(a.pkg))) list.add(a);
        }
        if (list.isEmpty()) {
            gamesHint.setText("No games found. Tap REFRESH.");
            gamesHint.setVisibility(VISIBLE);
            return;
        }
        int limit = Math.min(list.size(), 14);
        for (int i = 0; i < limit; i++) {
            gamesContainer.addView(appRow(list.get(i), true));
            if (i < limit - 1) gamesContainer.addView(Ui.divider(c), new LinearLayout.LayoutParams(-1, Ui.dp(c, 1)));
        }
        gamesHint.setText(list.size() > limit
                ? "Showing " + limit + " of " + list.size() + " games."
                : list.size() + (list.size() == 1 ? " game" : " games"));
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
            Ui.add(appsContainer, Ui.tv(c, apps.isEmpty() ? "Loading apps…" : "No matching apps.",
                    12.5f, Ui.MUTED, false), -1, -2, 0f, 0, 6, 0, 0);
            return;
        }
        int limit = Math.min(filtered.size(), 20);
        for (int i = 0; i < limit; i++) {
            appsContainer.addView(appRow(filtered.get(i), false));
            if (i < limit - 1) appsContainer.addView(Ui.divider(c), new LinearLayout.LayoutParams(-1, Ui.dp(c, 1)));
        }
        if (filtered.size() > limit) {
            Ui.add(appsContainer, Ui.tv(c, "Showing " + limit + " of " + filtered.size() + " apps. Type to search.",
                    12f, Ui.MUTED, false), -1, -2, 0f, 0, 8, 0, 0);
        }
    }

    public void applyGrantResult(TextView button, Ksu.AppEntry app, boolean ok) {
        if (app == null) return;
        if (ok) {
            setLaunchNote("Superuser granted to " + app.label + ".", false);
            rebuildGames();
            rebuildApps();
        } else if (button != null) {
            button.setEnabled(true);
            button.setAlpha(1f);
            button.setText("GRANT");
        }
    }

    public void applyRevokeResult(TextView button, Ksu.AppEntry app, boolean ok) {
        if (app == null) return;
        if (ok) {
            setLaunchNote("Superuser removed from " + app.label + ".", false);
            rebuildGames();
            rebuildApps();
        } else if (button != null) {
            button.setEnabled(true);
            button.setAlpha(1f);
            button.setText("REMOVE");
        }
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
        if (btnRootHelp == null) return;
        boolean wasHidden = btnRootHelp.getVisibility() == GONE;
        btnRootHelp.setVisibility(available ? GONE : VISIBLE);
        if (available && !wasHidden) {
            setLaunchNote("", false);
        }
    }
}
