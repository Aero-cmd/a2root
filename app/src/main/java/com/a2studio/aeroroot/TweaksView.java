package com.a2studio.aeroroot;

import android.content.Context;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Performance tweaks, charging light and a raw root command runner. */
public final class TweaksView extends ScrollView {
    public interface Host {
        void onTweak(Tweaks.Tweak tweak);

        void onApplyAll();

        void onRawCommand(String command);

        void onQuickAction(String id);

        void onRainbowToggled(boolean on);
    }

    private final Context c;
    private final Host host;
    private final List<Tweaks.Tweak> tweaks = Tweaks.builtIns();
    private final Map<String, TextView> statusViews = new HashMap<>();
    private final Map<String, TextView> actionButtons = new HashMap<>();
    private final Map<String, Tweaks.Tweak> tweakById = new HashMap<>();
    private final Map<String, TextView> quickStatus = new HashMap<>();
    private final Map<String, TextView> quickButtons = new HashMap<>();
    private EditText rawInput;
    private TextView rawButton;
    private TextView rawStatus;
    private TextView applyAllButton;
    private ToggleView lightToggle;
    private TextView lightStatus;
    private View tweakCard;
    private View lightCard;
    private View toolsCard;
    private View rawCard;

    public TweaksView(Context context, Host host) {
        super(context);
        this.c = context;
        this.host = host;
        setFillViewport(true);
        setVerticalScrollBarEnabled(false);
        setOverScrollMode(OVER_SCROLL_NEVER);
        build();
    }

    public void playIntro() {
        Ui.reveal(tweakCard, 0);
        Ui.reveal(lightCard, 50);
        Ui.reveal(toolsCard, 90);
        Ui.reveal(rawCard, 130);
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

        // ------------------------------------------------ built-in tweaks
        LinearLayout tweaksBox = Ui.card(c);
        tweakCard = tweaksBox;
        LinearLayout head = Ui.row(c);
        head.addView(Ui.eyebrow(c, "PERFORMANCE & COMFORT", Ui.CYAN));
        head.addView(new View(c), new LinearLayout.LayoutParams(0, 1, 1f));
        applyAllButton = Ui.smallButton(c, "APPLY ALL", Ui.CYAN);
        applyAllButton.setOnClickListener(v -> {
            applyAllButton.setEnabled(false);
            applyAllButton.setAlpha(0.55f);
            host.onApplyAll();
        });
        head.addView(applyAllButton);
        Ui.add(tweaksBox, head, -1, -2);
        Ui.add(tweaksBox, Ui.tv(c, "Tap to apply. Most last until reboot.", 12.5f, Ui.TEXT_2, false),
                -1, -2, 0f, 0, 6, 0, 0);

        for (int i = 0; i < tweaks.size(); i++) {
            final Tweaks.Tweak t = tweaks.get(i);
            tweakById.put(t.id, t);
            if (i == 0) tweaksBox.addView(new View(c), new LinearLayout.LayoutParams(1, Ui.dp(c, 8)));
            else tweaksBox.addView(Ui.divider(c), new LinearLayout.LayoutParams(-1, Ui.dp(c, 1)));
            LinearLayout row = new LinearLayout(c);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(0, Ui.dp(c, 10), 0, Ui.dp(c, 10));
            LinearLayout top = Ui.row(c);
            TextView dot = Ui.tv(c, "●", 9f, t.accent, true);
            top.addView(dot, new LinearLayout.LayoutParams(Ui.dp(c, 16), -2));
            TextView name = Ui.tv(c, t.name, 14.5f, Ui.TEXT, true);
            top.addView(name, new LinearLayout.LayoutParams(0, -2, 1f));
            final TextView action = Ui.smallButton(c, t.action, t.accent);
            action.setOnClickListener(v -> {
                t.status = "RUNNING…";
                TextView st = statusViews.get(t.id);
                if (st != null) {
                    st.setText("RUNNING…");
                    st.setTextColor(Ui.CYAN);
                }
                action.setEnabled(false);
                action.setAlpha(0.55f);
                host.onTweak(t);
            });
            actionButtons.put(t.id, action);
            top.addView(action, new LinearLayout.LayoutParams(-2, -2));
            row.addView(top);
            Ui.add(row, Ui.tv(c, t.desc, 12.5f, Ui.TEXT_2, false),
                    -1, -2, 0f, Ui.dp(c, 1), 4, 0, 0);
            TextView status = Ui.tv(c, t.status, 11.5f, Ui.MUTED, true);
            status.setLetterSpacing(0.06f);
            statusViews.put(t.id, status);
            Ui.add(row, status, -1, -2, 0f, 0, 5, 0, 0);
            tweaksBox.addView(row);
        }
        Ui.add(left, tweaksBox, -1, -2);

        // ------------------------------------------------ charging light
        LinearLayout lightBox = Ui.card(c);
        lightCard = lightBox;
        LinearLayout lightHead = Ui.row(c);
        lightHead.addView(Ui.eyebrow(c, "CHARGING LIGHT", Ui.VIOLET));
        lightHead.addView(new View(c), new LinearLayout.LayoutParams(0, 1, 1f));
        lightToggle = new ToggleView(c);
        lightToggle.setChecked(false);
        lightToggle.setOnCheckedChangeListener(checked -> host.onRainbowToggled(checked));
        lightHead.addView(lightToggle, new LinearLayout.LayoutParams(Ui.dp(c, 58), Ui.dp(c, 32)));
        Ui.add(lightBox, lightHead, -1, -2);
        Ui.add(lightBox, Ui.tv(c, "Rainbow side light", 14.5f, Ui.TEXT, true),
                -1, -2, 0f, 0, 8, 0, 0);
        Ui.add(lightBox, Ui.tv(c, "Quest 2 side LEDs while charging.", 12.5f, Ui.TEXT_2, false),
                -1, -2, 0f, 0, 4, 0, 0);
        lightStatus = Ui.tv(c, "OFF", 11.5f, Ui.MUTED, true);
        lightStatus.setLetterSpacing(0.06f);
        Ui.add(lightBox, lightStatus, -1, -2, 0f, 0, 6, 0, 0);
        Ui.add(right, lightBox, -1, -2);

        // ------------------------------------------------ power tools
        LinearLayout tools = Ui.card(c);
        toolsCard = tools;
        Ui.add(tools, Ui.eyebrow(c, "POWER TOOLS", Ui.GREEN), -1, -2);
        addQuick(tools, "selinux", "RESTORE ENFORCING", "Set SELinux to Enforcing. Reverts if su breaks.", Ui.GREEN, "RUN");
        tools.addView(Ui.divider(c), new LinearLayout.LayoutParams(-1, Ui.dp(c, 1)));
        addQuick(tools, "grant", "GRANT AEROROOT AGAIN", "Allow this app to call su.", Ui.VIOLET, "GRANT");
        tools.addView(Ui.divider(c), new LinearLayout.LayoutParams(-1, Ui.dp(c, 1)));
        addQuick(tools, "cleanup", "CLEAN EXPLOIT FILES", "Remove temporary root files.", Ui.CYAN, "CLEAN");
        Ui.add(right, tools, -1, -2, 0f, 0, 12, 0, 0);

        // ------------------------------------------------ raw command
        LinearLayout raw = Ui.card(c);
        rawCard = raw;
        Ui.add(raw, Ui.eyebrow(c, "ROOT COMMAND", Ui.AMBER), -1, -2);
        Ui.add(raw, Ui.tv(c, "Runs as root. Output goes to Console.", 12.5f, Ui.TEXT_2, false),
                -1, -2, 0f, 0, 6, 0, 0);
        rawInput = new EditText(c);
        rawInput.setHint("settings get global adb_enabled");
        rawInput.setHintTextColor(Ui.MUTED);
        rawInput.setTextColor(Ui.TEXT);
        rawInput.setTextSize(13f);
        rawInput.setTypeface(Ui.mono());
        rawInput.setBackground(Ui.inputBg(c));
        rawInput.setPadding(Ui.dp(c, 14), Ui.dp(c, 12), Ui.dp(c, 14), Ui.dp(c, 12));
        rawInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        rawInput.setGravity(Gravity.TOP | Gravity.START);
        rawInput.setMinLines(3);
        rawInput.setHorizontallyScrolling(false);
        Ui.add(raw, rawInput, -1, -2, 0f, 0, 10, 0, 0);
        LinearLayout rawRow = Ui.row(c);
        rawStatus = Ui.tv(c, "", 12f, Ui.MUTED, false);
        rawRow.addView(rawStatus, new LinearLayout.LayoutParams(0, -2, 1f));
        rawButton = Ui.button(c, "RUN AS ROOT", false);
        rawButton.setOnClickListener(v -> {
            final String cmd = rawInput.getText().toString();
            if (cmd.trim().isEmpty()) {
                setRawStatus("Enter a command first.", false);
                return;
            }
            setRawBusy(true);
            host.onRawCommand(cmd);
        });
        LinearLayout.LayoutParams rbLp = new LinearLayout.LayoutParams(-2, Ui.dp(c, 46));
        rbLp.setMargins(Ui.dp(c, 10), 0, 0, 0);
        rawButton.setPadding(Ui.dp(c, 18), 0, Ui.dp(c, 18), 0);
        rawRow.addView(rawButton, rbLp);
        Ui.add(raw, rawRow, -1, -2, 0f, 0, 10, 0, 0);
        Ui.add(right, raw, -1, -2, 0f, 0, 12, 0, 0);

        addView(content, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
    }

    private void addQuick(LinearLayout parent, final String id, String title, String desc, int accent, String action) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, Ui.dp(c, 11), 0, Ui.dp(c, 11));
        LinearLayout top = Ui.row(c);
        TextView name = Ui.tv(c, title, 13.5f, Ui.TEXT, true);
        top.addView(name, new LinearLayout.LayoutParams(0, -2, 1f));
        final TextView btn = Ui.smallButton(c, action, accent);
        btn.setOnClickListener(v -> {
            TextView st = quickStatus.get(id);
            if (st != null) {
                st.setText("RUNNING…");
                st.setTextColor(Ui.CYAN);
            }
            btn.setEnabled(false);
            btn.setAlpha(0.55f);
            host.onQuickAction(id);
        });
        quickButtons.put(id, btn);
        top.addView(btn, new LinearLayout.LayoutParams(-2, -2));
        box.addView(top);
        Ui.add(box, Ui.tv(c, desc, 12.5f, Ui.TEXT_2, false), -1, -2, 0f, 0, 4, 0, 0);
        TextView st = Ui.tv(c, "READY", 11.5f, Ui.MUTED, true);
        st.setLetterSpacing(0.06f);
        quickStatus.put(id, st);
        Ui.add(box, st, -1, -2, 0f, 0, 5, 0, 0);
        parent.addView(box);
    }

    public void setTweakStatus(String id, String text, boolean good) {
        TextView st = statusViews.get(id);
        if (st != null) {
            st.setText(text == null ? "" : text);
            boolean bad = text != null && (text.startsWith("FAILED") || text.contains("ROOT REQUIRED") || text.contains("Root is not active"));
            st.setTextColor(good ? Ui.GREEN : bad ? Ui.RED : Ui.AMBER);
        }
        TextView btn = actionButtons.get(id);
        Tweaks.Tweak t = tweakById.get(id);
        if (btn != null) {
            btn.setEnabled(true);
            btn.setAlpha(1f);
            if (t != null) btn.setText(t.action);
        }
    }

    public void setQuickStatus(String id, String text, boolean good) {
        TextView st = quickStatus.get(id);
        if (st != null) {
            st.setText(text == null ? "" : text);
            st.setTextColor(good ? Ui.GREEN : Ui.AMBER);
        }
        TextView btn = quickButtons.get(id);
        if (btn != null) {
            btn.setEnabled(true);
            btn.setAlpha(1f);
        }
    }

    public void setApplyAllDone() {
        if (applyAllButton != null) {
            applyAllButton.setEnabled(true);
            applyAllButton.setAlpha(1f);
        }
    }

    public void setRawBusy(boolean busy) {
        if (rawButton != null) {
            rawButton.setEnabled(!busy);
            rawButton.setAlpha(busy ? 0.55f : 1f);
            rawButton.setText(busy ? "RUNNING…" : "RUN AS ROOT");
        }
    }

    public void setRawStatus(String msg, boolean good) {
        if (rawStatus != null) {
            rawStatus.setText(msg == null ? "" : msg);
            rawStatus.setTextColor(good ? Ui.GREEN : Ui.AMBER);
        }
    }

    public void setRainbowOn(boolean on) {
        if (lightToggle != null && lightToggle.isChecked() != on) lightToggle.setChecked(on);
    }

    public void setLightBusy(boolean busy, String msg) {
        if (lightToggle != null) {
            lightToggle.setEnabled(!busy);
            lightToggle.setAlpha(busy ? 0.5f : 1f);
        }
        if (lightStatus != null && msg != null && !msg.isEmpty()) {
            lightStatus.setText(msg.toUpperCase());
            lightStatus.setTextColor(Ui.CYAN);
        }
    }

    public void setLightStatus(String msg, boolean good) {
        if (lightStatus != null) {
            lightStatus.setText(msg == null ? "OFF" : msg);
            lightStatus.setTextColor(good ? Ui.GREEN : Ui.AMBER);
        }
    }
}
