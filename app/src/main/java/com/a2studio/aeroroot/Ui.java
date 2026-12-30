package com.a2studio.aeroroot;

import android.animation.ValueAnimator;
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
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Colors, Inter body type, SF Pro display type, rounded drawables and view helpers. */
public final class Ui {
    public static final int SURFACE_2 = 0xFF171E2E;
    public static final int STROKE = 0xFF24304A;
    public static final int TEXT = 0xFFF5F7FC;
    public static final int TEXT_2 = 0xFFA8B3C8;
    public static final int MUTED = 0xFF6B7890;
    public static final int CYAN = 0xFF5AD7F7;
    public static final int VIOLET = 0xFF8F7CFF;
    public static final int GREEN = 0xFF5BE49B;
    public static final int AMBER = 0xFFF7C15C;
    public static final int RED = 0xFFF97B8B;
    public static final int TEAL = 0xFF3ADBC3;
    public static final int ORANGE = 0xFFFF9E64;
    public static final int DARK_TEXT = 0xFF07111E;

    private static Typeface regular;
    private static Typeface semibold;
    private static Typeface titleFace;

    private Ui() {
    }

    public static void init(Context c) {
        if (semibold != null) return;
        regular = loadBody(c, 400);
        semibold = loadBody(c, 600);
        titleFace = loadTitle(c);
    }

    private static Typeface loadBody(Context c, int weight) {
        try {
            Typeface.Builder b = new Typeface.Builder(c.getAssets(), "fonts/Inter.ttf");
            b.setFontVariationSettings("'wght' " + weight);
            Typeface t = b.build();
            if (t != null) return t;
        } catch (Throwable ignored) {
        }
        return Typeface.create("sans-serif", weight >= 600 ? Typeface.BOLD : Typeface.NORMAL);
    }

    private static Typeface loadTitle(Context c) {
        try {
            Typeface.Builder b = new Typeface.Builder(c.getAssets(), "fonts/SFPro-ExpandedBold.ttf");
            Typeface t = b.build();
            if (t != null) return t;
        } catch (Throwable ignored) {
        }
        return Typeface.create("sans-serif", Typeface.BOLD);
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

    public static Typeface font(Context c, boolean strong) {
        init(c);
        return strong ? semibold : regular;
    }

    public static Typeface fontTitle(Context c) {
        init(c);
        return titleFace;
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
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xFF141A29, 0xFF0D1220});
        g.setShape(GradientDrawable.RECTANGLE);
        g.setCornerRadius(dp(c, 22));
        g.setStroke(dp(c, 1), STROKE);
        return g;
    }

    public static Drawable insetBg(Context c) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setColor(SURFACE_2);
        g.setCornerRadius(dp(c, 14));
        g.setStroke(dp(c, 1), STROKE);
        return g;
    }

    public static Drawable primaryBg(Context c) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0xFF57D6F5, 0xFF8F7CFF});
        g.setShape(GradientDrawable.RECTANGLE);
        g.setCornerRadius(dp(c, 15));
        return new RippleDrawable(ColorStateList.valueOf(0x55FFFFFF), g, null);
    }

    public static Drawable tabIndicatorBg(Context c) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0xFF57D6F5, 0xFF8F7CFF});
        g.setShape(GradientDrawable.RECTANGLE);
        g.setCornerRadius(dp(c, 14));
        return g;
    }

    public static Drawable secondaryBg(Context c) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setColor(SURFACE_2);
        g.setCornerRadius(dp(c, 15));
        g.setStroke(dp(c, 1), STROKE);
        return new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), g, null);
    }

    public static Drawable chipBg(Context c, int accent) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setColor(withAlpha(accent, 24));
        g.setCornerRadius(dp(c, 11));
        g.setStroke(dp(c, 1), withAlpha(accent, 92));
        return g;
    }

    public static Drawable inputBg(Context c) {
        GradientDrawable normal = new GradientDrawable();
        normal.setShape(GradientDrawable.RECTANGLE);
        normal.setColor(SURFACE_2);
        normal.setCornerRadius(dp(c, 13));
        normal.setStroke(dp(c, 1), STROKE);

        GradientDrawable focused = new GradientDrawable();
        focused.setShape(GradientDrawable.RECTANGLE);
        focused.setColor(SURFACE_2);
        focused.setCornerRadius(dp(c, 13));
        focused.setStroke(dp(c, 2), CYAN);

        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused}, focused);
        states.addState(new int[]{}, normal);
        return states;
    }

    public static LinearLayout card(Context c) {
        LinearLayout v = new LinearLayout(c);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setPadding(dp(c, 20), dp(c, 18), dp(c, 20), dp(c, 18));
        v.setBackground(cardBg(c));
        v.setClipToOutline(true);
        return v;
    }

    public static LinearLayout row(Context c) {
        LinearLayout v = new LinearLayout(c);
        v.setOrientation(LinearLayout.HORIZONTAL);
        v.setGravity(Gravity.CENTER_VERTICAL);
        return v;
    }

    private static TextView styled(Context c, String text, float sizeSp, int color, Typeface tf) {
        TextView v = new TextView(c);
        v.setText(text);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
        v.setTextColor(color);
        v.setTypeface(tf);
        v.setLineSpacing(dp(c, 2), 1f);
        return v;
    }

    public static TextView tv(Context c, String text, float sizeSp, int color, boolean strong) {
        return styled(c, text, sizeSp, color, font(c, strong));
    }

    public static TextView title(Context c, String text, float sizeSp, int color) {
        TextView v = styled(c, text, sizeSp, color, fontTitle(c));
        v.getPaint().setTextSkewX(-0.22f);
        return v;
    }

    public static TextView eyebrow(Context c, String text, int color) {
        TextView v = styled(c, text.toUpperCase(), 10.5f, color, font(c, true));
        v.setLetterSpacing(0.12f);
        v.setLineSpacing(0, 1f);
        return v;
    }

    public static TextView button(Context c, String text, boolean primary) {
        TextView v = styled(c, text, 13.5f, primary ? DARK_TEXT : TEXT, font(c, true));
        v.setGravity(Gravity.CENTER);
        v.setLetterSpacing(0.03f);
        v.setBackground(primary ? primaryBg(c) : secondaryBg(c));
        v.setPadding(dp(c, 16), dp(c, 8), dp(c, 16), dp(c, 8));
        v.setClickable(true);
        v.setFocusable(true);
        v.setSoundEffectsEnabled(true);
        press(v);
        return v;
    }

    public static TextView smallButton(Context c, String text, int accent) {
        TextView v = styled(c, text, 11.5f, accent, font(c, true));
        v.setGravity(Gravity.CENTER);
        v.setLetterSpacing(0.04f);
        v.setBackground(chipBg(c, accent));
        v.setPadding(dp(c, 12), dp(c, 7), dp(c, 12), dp(c, 7));
        v.setClickable(true);
        v.setFocusable(true);
        v.setSoundEffectsEnabled(true);
        v.setMinHeight(dp(c, 34));
        press(v);
        return v;
    }

    public static TextView pill(Context c, String text, int accent) {
        TextView v = styled(c, text, 10.5f, accent, font(c, true));
        v.setGravity(Gravity.CENTER);
        v.setLetterSpacing(0.08f);
        v.setBackground(chipBg(c, accent));
        v.setPadding(dp(c, 11), dp(c, 5), dp(c, 11), dp(c, 5));
        return v;
    }

    public static EditText input(Context c, String hint, int inputType) {
        EditText v = new EditText(c);
        v.setHint(hint);
        v.setHintTextColor(MUTED);
        v.setTextColor(TEXT);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        v.setTypeface(font(c, false));
        v.setSingleLine(true);
        v.setInputType(inputType);
        v.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        v.setBackground(inputBg(c));
        v.setPadding(dp(c, 13), dp(c, 10), dp(c, 13), dp(c, 10));
        v.setSelectAllOnFocus(false);
        return v;
    }

    public static EditText numInput(Context c, String hint) {
        return input(c, hint, InputType.TYPE_CLASS_NUMBER);
    }

    public static View divider(Context c) {
        View v = new View(c);
        v.setBackgroundColor(0xFF1E293C);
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

    /** Scale feedback for buttons. The listener returns false so clicks still work. */
    public static void press(View v) {
        if (v == null) return;
        v.setOnTouchListener((view, event) -> {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                view.animate().cancel();
                view.animate().scaleX(0.96f).scaleY(0.96f).setDuration(90)
                        .setInterpolator(new DecelerateInterpolator()).start();
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                view.animate().cancel();
                view.animate().scaleX(1f).scaleY(1f).setDuration(160)
                        .setInterpolator(new DecelerateInterpolator()).start();
            }
            return false;
        });
    }

    /** Subtle fade-up entrance. */
    public static void reveal(View v, long delay) {
        if (v == null) return;
        v.setAlpha(0f);
        v.setTranslationY(dp(v.getContext(), 14));
        v.animate().alpha(1f).translationY(0f).setStartDelay(delay).setDuration(340)
                .setInterpolator(new DecelerateInterpolator()).start();
    }

    public static void animateTextColor(final TextView v, int to) {
        if (v == null) return;
        int from = v.getCurrentTextColor();
        if (from == to) return;
        ValueAnimator a = ValueAnimator.ofArgb(from, to);
        a.setDuration(180);
        a.addUpdateListener(anim -> v.setTextColor((Integer) anim.getAnimatedValue()));
        a.start();
    }

    public static String trim(String s, int max) {
        if (s == null) return "";
        String t = s.replace('\r', ' ').replace('\n', ' ').trim();
        if (t.length() > max) return t.substring(0, max - 1) + "…";
        return t;
    }
}
