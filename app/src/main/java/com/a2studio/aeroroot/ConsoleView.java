package com.a2studio.aeroroot;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Live color-coded console of every engine, ADB and tweak action. */
public final class ConsoleView extends LinearLayout {
    private static final SimpleDateFormat TIME = new SimpleDateFormat("HH:mm:ss", Locale.US);

    private final Context c;
    private TextView logView;
    private ScrollView logScroll;
    private View cardView;
    private int lines = 0;
    private final LogBus.Listener listener = entry -> post(() -> append(entry));

    public ConsoleView(Context context) {
        super(context);
        this.c = context;
        setOrientation(VERTICAL);
        setPadding(Ui.dp(c, 24), Ui.dp(c, 8), Ui.dp(c, 24), Ui.dp(c, 20));
        build();
        LogBus.addListener(listener);
        List<LogBus.Entry> existing = LogBus.snapshot();
        for (LogBus.Entry e : existing) append(e);
    }

    public void playIntro() {
        Ui.reveal(cardView, 0);
    }

    private void build() {
        LinearLayout card = Ui.card(c);
        cardView = card;
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        card.setLayoutParams(cardLp);

        LinearLayout head = Ui.row(c);
        head.addView(Ui.eyebrow(c, "LIVE CONSOLE", Ui.CYAN));
        head.addView(new View(c), new LinearLayout.LayoutParams(0, 1, 1f));
        TextView btnCopy = Ui.smallButton(c, "COPY", Ui.CYAN);
        btnCopy.setOnClickListener(v -> {
            try {
                ClipboardManager cm = (ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(ClipData.newPlainText("AEROROOT log", logView.getText().toString()));
                    Toast.makeText(c, "Console copied", Toast.LENGTH_SHORT).show();
                }
            } catch (Throwable t) {
                Toast.makeText(c, "Copy failed", Toast.LENGTH_SHORT).show();
            }
        });
        head.addView(btnCopy, new LinearLayout.LayoutParams(-2, -2));
        TextView btnClear = Ui.smallButton(c, "CLEAR", Ui.AMBER);
        LinearLayout.LayoutParams clearLp = new LinearLayout.LayoutParams(-2, -2);
        clearLp.setMargins(Ui.dp(c, 7), 0, 0, 0);
        btnClear.setOnClickListener(v -> {
            logView.setText("");
            lines = 0;
            LogBus.clear();
        });
        head.addView(btnClear, clearLp);
        Ui.add(card, head, -1, -2);

        logScroll = new ScrollView(c);
        logScroll.setFillViewport(true);
        logScroll.setBackground(Ui.insetBg(c));
        logScroll.setPadding(Ui.dp(c, 4), Ui.dp(c, 4), Ui.dp(c, 4), Ui.dp(c, 4));
        logView = new TextView(c);
        logView.setTextColor(Ui.TEXT_2);
        logView.setTextSize(12f);
        logView.setTypeface(Ui.mono());
        logView.setLineSpacing(Ui.dp(c, 3), 1f);
        logView.setPadding(Ui.dp(c, 12), Ui.dp(c, 10), Ui.dp(c, 12), Ui.dp(c, 10));
        logView.setTextIsSelectable(true);
        logView.setGravity(Gravity.TOP | Gravity.START);
        logScroll.addView(logView, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));
        Ui.add(card, logScroll, -1, 0, 1f, 0, 12, 0, 0);

        addView(card);
    }

    private int colorForLevel(int level) {
        switch (level) {
            case LogBus.OK:
                return Ui.GREEN;
            case LogBus.WARN:
                return Ui.AMBER;
            case LogBus.ERR:
                return Ui.RED;
            case LogBus.CMD:
                return Ui.CYAN;
            case LogBus.STAGE:
                return 0xFFC2A6FF;
            case LogBus.ACCENT:
                return Ui.CYAN;
            default:
                return 0xFFB9C8E6;
        }
    }

    private void append(LogBus.Entry e) {
        if (logView == null) return;
        SpannableStringBuilder sb = new SpannableStringBuilder();
        String ts;
        synchronized (TIME) {
            ts = TIME.format(new Date(e.time));
        }
        String head = ts + "  " + e.tag.toUpperCase(Locale.US) + "  ";
        sb.append(head);
        sb.setSpan(new ForegroundColorSpan(Ui.MUTED), 0, head.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        int start = sb.length();
        sb.append(e.msg).append("\n");
        sb.setSpan(new ForegroundColorSpan(colorForLevel(e.level)), start, sb.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);

        CharSequence old = logView.getText();
        SpannableStringBuilder all = new SpannableStringBuilder(old == null ? "" : old);
        all.append(sb);
        logView.setText(all);
        lines++;
        if (lines > 450) {
            // Trim the oldest half to keep the TextView light.
            String text = logView.getText().toString();
            int cut = text.indexOf('\n', text.length() / 2);
            if (cut > 0 && cut + 1 < text.length()) {
                logView.setText(text.substring(cut + 1));
                lines = 450 / 2;
            }
        }
        logScroll.post(() -> logScroll.fullScroll(ScrollView.FOCUS_DOWN));
    }

    public void scrollToBottom() {
        if (logScroll != null) logScroll.post(() -> logScroll.fullScroll(ScrollView.FOCUS_DOWN));
    }

    public void destroy() {
        LogBus.removeListener(listener);
    }
}
