package com.a2studio.aurora;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Colors, type, drawables and small view factories for the Aurora UI. */
public final class Ui {
    public static final int BG = 0xFF060A17;
    public static final int SURFACE = 0xFF0E1730;
    public static final int SURFACE_2 = 0xFF14203C;
    public static final int STROKE = 0xFF223354;
    public static final int TEXT = 0xFFF4F7FF;
    public static final int TEXT_2 = 0xFFA9B7D6;
    public static final int MUTED = 0xFF6F80A5;
    public static final int CYAN = 0xFF39E6FF;
    public static final int VIOLET = 0xFF8B5CFF;
    public static final int GREEN = 0xFF46F5B0;
    public static final int AMBER = 0xFFFFC65C;
    public static final int RED = 0xFFFF5C7A;
    public static final int TEAL = 0xFF2DE2C4;
    public static final int ORANGE = 0xFFFF9F5C;
    public static final int DARK_TEXT = 0xFF061226;

    private Ui() {
    }

    public static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    public static int accent(String name) {
        if (name == null) return CYAN;
        String n = name.toLowerCase();
        if (n.equals("green")) return GREEN;
        if (n.equals("yellow") || n.equals("amber")) return AMBER;
        if (n.equals("red")) return RED;
        if (n.equals("violet") || n.equals("purple")) return VIOLET;
        if (n.equals("blue")) return CYAN;
        if (n.equals("teal")) return TEAL;
        if (n.equals("orange")) return ORANGE;
        return CYAN;
    }

    public static int withAlpha(int color, int alpha) {
        return Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color));
    }

    public static int blend(int a, int b, float t) {
        float u = 1f - t;
        return Color.argb(255,
                Math.round(Color.red(a) * u + Color.red(b) * t),
                Math.round(Color.green(a) * u + Color.green(b) * t),
                Math.round(Color.blue(a) * u + Color.blue(b) * t));
    }

    public static Typeface font(boolean medium) {
        return Typeface.create(medium ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL);
    }

    public static Typeface mono() {
        return Typeface.create("monospace", Typeface.NORMAL);
    }

    public static GradientDrawable rounded(int fill, float radiusDp, Context c) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setColor(fill);
        g.setCornerRadius(dp(c, radiusDp));
        return g;
    }

    public static GradientDrawable gradient(int from, int to, float radiusDp, Context c) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{from, to});
        g.setShape(GradientDrawable.RECTANGLE);
        g.setCornerRadius(dp(c, radiusDp));
        return g;
    }

    public static Drawable cardBg(Context c) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xFF111D37, 0xFF0A1327});
        g.setShape(GradientDrawable.RECTANGLE);
        g.setCornerRadius(dp(c, 24));
        g.setStroke(dp(c, 1), 0x402B426D);
        return g;
    }

    public static Drawable insetBg(Context c) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setColor(0xFF081124);
        g.setCornerRadius(dp(c, 18));
        g.setStroke(dp(c, 1), 0x2E33496F);
        return g;
    }

    public static Drawable primaryBg(Context c) {
        GradientDrawable g = gradient(0xFF3EE5FF, 0xFF7C5CFF, 18, c);
        return new RippleDrawable(ColorStateList.valueOf(0x55FFFFFF), g, null);
    }

    public static Drawable secondaryBg(Context c) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setColor(0xFF152340);
        g.setCornerRadius(dp(c, 18));
        g.setStroke(dp(c, 1), 0x663EE5FF);
        return new RippleDrawable(ColorStateList.valueOf(0x44FFFFFF), g, null);
    }

    public static Drawable ghostBg(Context c) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setColor(0xFF101B33);
        g.setCornerRadius(dp(c, 16));
        g.setStroke(dp(c, 1), 0xFF27395C);
        return new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), g, null);
    }

    public static Drawable chipBg(Context c, int accent) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setColor(withAlpha(accent, 28));
        g.setCornerRadius(dp(c, 999));
        g.setStroke(dp(c, 1), withAlpha(accent, 92));
        return g;
    }

    public static Drawable inputBg(Context c) {
        GradientDrawable normal = new GradientDrawable();
        normal.setShape(GradientDrawable.RECTANGLE);
        normal.setColor(0xFF081126);
        normal.setCornerRadius(dp(c, 14));
        normal.setStroke(dp(c, 1), 0xFF2C3F63);

        GradientDrawable focused = new GradientDrawable();
        focused.setShape(GradientDrawable.RECTANGLE);
        focused.setColor(0xFF0A152C);
        focused.setCornerRadius(dp(c, 14));
        focused.setStroke(dp(c, 2), CYAN);

        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused}, focused);
        states.addState(new int[]{}, normal);
        return states;
    }

    public static LinearLayout card(Context c) {
        LinearLayout v = new LinearLayout(c);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setPadding(dp(c, 22), dp(c, 20), dp(c, 22), dp(c, 20));
        v.setBackground(cardBg(c));
        v.setElevation(dp(c, 2));
        v.setClipToOutline(true);
        return v;
    }

    public static LinearLayout row(Context c) {
        LinearLayout v = new LinearLayout(c);
        v.setOrientation(LinearLayout.HORIZONTAL);
        v.setGravity(Gravity.CENTER_VERTICAL);
        return v;
    }

    public static TextView tv(Context c, String text, float sizeSp, int color, boolean medium) {
        TextView v = new TextView(c);
        v.setText(text);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
        v.setTextColor(color);
        v.setTypeface(font(medium));
        v.setLineSpacing(dp(c, 2), 1f);
        return v;
    }

    public static TextView eyebrow(Context c, String text, int color) {
        TextView v = tv(c, text.toUpperCase(), 10.5f, color, true);
        v.setLetterSpacing(0.16f);
        v.setLineSpacing(0, 1f);
        return v;
    }

    public static TextView button(Context c, String text, boolean primary) {
        TextView v = tv(c, text, 14.5f, primary ? DARK_TEXT : 0xFFEAF3FF, true);
        v.setGravity(Gravity.CENTER);
        v.setLetterSpacing(0.04f);
        v.setBackground(primary ? primaryBg(c) : secondaryBg(c));
        v.setPadding(dp(c, 18), dp(c, 8), dp(c, 18), dp(c, 8));
        v.setClickable(true);
        v.setFocusable(true);
        v.setElevation(dp(c, primary ? 3 : 1));
        return v;
    }

    public static TextView smallButton(Context c, String text, int accent) {
        TextView v = tv(c, text, 12f, accent, true);
        v.setGravity(Gravity.CENTER);
        v.setLetterSpacing(0.06f);
        v.setBackground(chipBg(c, accent));
        v.setPadding(dp(c, 14), dp(c, 6), dp(c, 14), dp(c, 6));
        v.setClickable(true);
        v.setFocusable(true);
        v.setMinHeight(dp(c, 36));
        return v;
    }

    public static TextView pill(Context c, String text, int accent) {
        TextView v = tv(c, text, 11f, accent, true);
        v.setGravity(Gravity.CENTER);
        v.setLetterSpacing(0.09f);
        v.setBackground(chipBg(c, accent));
        v.setPadding(dp(c, 13), dp(c, 5), dp(c, 13), dp(c, 5));
        return v;
    }

    public static EditText input(Context c, String hint, int inputType) {
        EditText v = new EditText(c);
        v.setHint(hint);
        v.setHintTextColor(MUTED);
        v.setTextColor(TEXT);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        v.setTypeface(font(false));
        v.setSingleLine(true);
        v.setInputType(inputType);
        v.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        v.setBackground(inputBg(c));
        v.setPadding(dp(c, 14), dp(c, 11), dp(c, 14), dp(c, 11));
        v.setSelectAllOnFocus(false);
        return v;
    }

    public static EditText numInput(Context c, String hint) {
        return input(c, hint, InputType.TYPE_CLASS_NUMBER);
    }

    public static View divider(Context c) {
        View v = new View(c);
        v.setBackgroundColor(0xFF1A2946);
        return v;
    }

    public static View spacer(Context c, int heightDp) {
        View v = new View(c);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, dp(c, heightDp)));
        return v;
    }

    /** Add a view to a LinearLayout with dp sizes (-1 = match, -2 = wrap) and margins. */
    public static void add(LinearLayout parent, View child, int widthDp, int heightDp,
                           float weight, int leftDp, int topDp, int rightDp, int bottomDp) {
        Context c = parent.getContext();
        int w = widthDp < 0 ? widthDp : dp(c, widthDp);
        int h = heightDp < 0 ? heightDp : dp(c, heightDp);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, h, weight);
        lp.setMargins(dp(c, leftDp), dp(c, topDp), dp(c, rightDp), dp(c, bottomDp));
        parent.addView(child, lp);
    }

    public static void add(LinearLayout parent, View child, int widthDp, int heightDp) {
        add(parent, child, widthDp, heightDp, 0f, 0, 0, 0, 0);
    }

    public static void setMargins(View v, int leftDp, int topDp, int rightDp, int bottomDp) {
        ViewGroup.LayoutParams lp = v.getLayoutParams();
        if (lp instanceof LinearLayout.LayoutParams) {
            ((LinearLayout.LayoutParams) lp).setMargins(
                    dp(v.getContext(), leftDp), dp(v.getContext(), topDp),
                    dp(v.getContext(), rightDp), dp(v.getContext(), bottomDp));
        } else if (lp instanceof ViewGroup.MarginLayoutParams) {
            ((ViewGroup.MarginLayoutParams) lp).setMargins(
                    dp(v.getContext(), leftDp), dp(v.getContext(), topDp),
                    dp(v.getContext(), rightDp), dp(v.getContext(), bottomDp));
        }
        v.setLayoutParams(lp);
    }

    public static String trim(String s, int max) {
        if (s == null) return "";
        String t = s.replace('\r', ' ').replace('\n', ' ').trim();
        if (t.length() > max) return t.substring(0, max - 1) + "…";
        return t;
    }
}
