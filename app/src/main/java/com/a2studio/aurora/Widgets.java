package com.a2studio.aurora;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.SoundEffectConstants;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

import java.util.Random;

/** Custom painted background for the Aurora UI. Static, cheap to draw. */
final class AuroraBackgroundView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

    AuroraBackgroundView(Context c) {
        super(c);
        setWillNotDraw(false);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;
        Context c = getContext();

        paint.setStyle(Paint.Style.FILL);
        paint.setShader(new LinearGradient(0, 0, 0, h,
                new int[]{0xFF071023, 0xFF0A1430, 0xFF050812},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, w, h, paint);

        paint.setShader(new RadialGradient(-w * 0.05f, -h * 0.18f, w * 0.95f,
                new int[]{0x6633D9FF, 0x1833D9FF, 0x0033D9FF},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, w, h, paint);

        paint.setShader(new RadialGradient(w * 1.02f, h * 0.22f, w * 0.82f,
                new int[]{0x668B5CFF, 0x208B5CFF, 0x008B5CFF},
                new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, w, h, paint);

        paint.setShader(new RadialGradient(w * 0.35f, h * 1.05f, w * 0.75f,
                new int[]{0x3346F5B0, 0x1046F5B0, 0x0046F5B0},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, w, h, paint);

        // Faint blueprint grid.
        paint.setShader(null);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Ui.dp(c, 1));
        paint.setColor(0x0EFFFFFF);
        int cols = 14;
        for (int i = 1; i < cols; i++) {
            float x = (float) i * w / cols;
            canvas.drawLine(x, 0, x, h, paint);
        }
        int rows = 8;
        for (int i = 1; i < rows; i++) {
            float y = (float) i * h / rows;
            canvas.drawLine(0, y, w, y, paint);
        }

        // Orbit arcs.
        paint.setStrokeWidth(Ui.dp(c, 1.4f));
        paint.setColor(0x2039E6FF);
        canvas.drawCircle(w * 0.95f, h * 0.93f, w * 0.36f, paint);
        paint.setColor(0x148B5CFF);
        canvas.drawCircle(w * 0.95f, h * 0.93f, w * 0.50f, paint);

        // Small deterministic stars.
        Random rnd = new Random(20261229L);
        paint.setStyle(Paint.Style.FILL);
        int stars = 70;
        for (int i = 0; i < stars; i++) {
            float x = rnd.nextFloat() * w;
            float y = rnd.nextFloat() * h;
            int alpha = 18 + rnd.nextInt(64);
            paint.setColor(Color.argb(alpha, 220, 235, 255));
            float r = Ui.dp(c, 0.6f + rnd.nextFloat() * 1.15f);
            canvas.drawCircle(x, y, r, paint);
        }
    }
}

/** Glowing status orb with a lightning bolt. Modes: 0 idle, 1 busy, 2 active, 3 error. */
final class PulseView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path bolt = new Path();
    private int mode = 0;

    PulseView(Context c) {
        super(c);
    }

    void setMode(int m) {
        if (mode != m) {
            mode = m;
            invalidate();
        }
    }

    int getMode() {
        return mode;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;
        float cx = w / 2f;
        float cy = h / 2f;
        float base = Math.min(w, h) * 0.27f;
        long now = SystemClock.uptimeMillis();
        int accent = mode == 2 ? Ui.GREEN : mode == 3 ? Ui.RED : Ui.CYAN;

        paint.setStyle(Paint.Style.FILL);
        paint.setShader(new RadialGradient(cx, cy, base * 2.0f,
                new int[]{Ui.withAlpha(accent, 120), Ui.withAlpha(accent, 34), Ui.withAlpha(accent, 0)},
                new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawCircle(cx, cy, base * 2.0f, paint);
        paint.setShader(null);

        paint.setStyle(Paint.Style.STROKE);
        if (mode == 1 || mode == 2) {
            float phase = (now % 2400L) / 2400f;
            for (int i = 0; i < 3; i++) {
                float p = (phase + i * 0.333f) % 1f;
                float r = base * (1.12f + p * 0.72f);
                paint.setStrokeWidth(Ui.dp(getContext(), 1.7f));
                paint.setColor(Ui.withAlpha(accent, (int) (125 * (1f - p))));
                canvas.drawCircle(cx, cy, r, paint);
            }
        } else {
            paint.setStrokeWidth(Ui.dp(getContext(), 1.5f));
            paint.setColor(Ui.withAlpha(accent, 70));
            canvas.drawCircle(cx, cy, base * 1.16f, paint);
        }

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Ui.withAlpha(accent, 38));
        canvas.drawCircle(cx, cy, base * 1.07f, paint);

        paint.setShader(new RadialGradient(cx - base * 0.34f, cy - base * 0.40f, base * 1.55f,
                new int[]{Ui.blend(accent, 0xFFFFFFFF, 0.42f), accent, Ui.blend(accent, 0xFF071023, 0.42f)},
                new float[]{0f, 0.58f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawCircle(cx, cy, base, paint);
        paint.setShader(null);

        float s = base;
        bolt.reset();
        bolt.moveTo(cx + 0.08f * s, cy - 0.44f * s);
        bolt.lineTo(cx - 0.24f * s, cy + 0.04f * s);
        bolt.lineTo(cx - 0.02f * s, cy + 0.04f * s);
        bolt.lineTo(cx - 0.10f * s, cy + 0.44f * s);
        bolt.lineTo(cx + 0.26f * s, cy - 0.06f * s);
        bolt.lineTo(cx + 0.04f * s, cy - 0.06f * s);
        bolt.close();
        paint.setColor(0xFFF8FBFF);
        canvas.drawPath(bolt, paint);

        if (mode == 1) {
            double a = (now % 1600L) / 1600.0 * Math.PI * 2.0;
            float ox = cx + (float) Math.cos(a) * base * 1.55f;
            float oy = cy + (float) Math.sin(a) * base * 1.55f;
            paint.setColor(0xFFE9FBFF);
            canvas.drawCircle(ox, oy, base * 0.09f, paint);
        }
        if (mode != 0) postInvalidateOnAnimation();
    }
}

/** Animated pill toggle in the Aurora style. */
final class ToggleView extends View {
    interface OnCheckedChangeListener {
        void onChanged(boolean checked);
    }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private boolean checked;
    private float pos;
    private ValueAnimator animator;
    private OnCheckedChangeListener listener;

    ToggleView(Context c) {
        super(c);
        setClickable(true);
        setFocusable(true);
    }

    void setChecked(boolean value) {
        if (animator != null) animator.cancel();
        checked = value;
        pos = value ? 1f : 0f;
        invalidate();
    }

    boolean isChecked() {
        return checked;
    }

    void setOnCheckedChangeListener(OnCheckedChangeListener l) {
        listener = l;
    }

    private void animateTo(boolean value) {
        if (animator != null) animator.cancel();
        float target = value ? 1f : 0f;
        animator = ValueAnimator.ofFloat(pos, target);
        animator.setDuration(160);
        animator.setInterpolator(new DecelerateInterpolator());
        animator.addUpdateListener(a -> {
            pos = (Float) a.getAnimatedValue();
            invalidate();
        });
        animator.start();
    }

    private void toggle() {
        checked = !checked;
        animateTo(checked);
        if (listener != null) listener.onChanged(checked);
    }

    @Override
    public boolean performClick() {
        super.performClick();
        toggle();
        return true;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            setPressed(true);
            return true;
        }
        if (action == MotionEvent.ACTION_UP) {
            boolean inside = event.getX() >= 0 && event.getX() <= getWidth()
                    && event.getY() >= 0 && event.getY() <= getHeight();
            setPressed(false);
            if (inside) {
                playSoundEffect(SoundEffectConstants.CLICK);
                performClick();
            }
            return true;
        }
        if (action == MotionEvent.ACTION_CANCEL) {
            setPressed(false);
            return true;
        }
        return super.onTouchEvent(event);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = Ui.dp(getContext(), 56);
        int h = Ui.dp(getContext(), 32);
        setMeasuredDimension(resolveSize(w, widthMeasureSpec), resolveSize(h, heightMeasureSpec));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;
        float pad = Ui.dp(getContext(), 2);
        rect.set(pad, pad, w - pad, h - pad);
        float r = rect.height() / 2f;
        paint.setStyle(Paint.Style.FILL);
        if (checked) {
            paint.setShader(new LinearGradient(rect.left, 0, rect.right, 0,
                    new int[]{Ui.CYAN, Ui.VIOLET}, null, Shader.TileMode.CLAMP));
        } else {
            paint.setShader(null);
            paint.setColor(0xFF1B2945);
        }
        canvas.drawRoundRect(rect, r, r, paint);
        paint.setShader(null);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Ui.dp(getContext(), 1));
        paint.setColor(checked ? Ui.withAlpha(0xFFFFFFFF, 70) : 0xFF2C3D5E);
        canvas.drawRoundRect(rect, r, r, paint);

        paint.setStyle(Paint.Style.FILL);
        float thumbR = r - Ui.dp(getContext(), 4);
        float startX = rect.left + r;
        float endX = rect.right - r;
        float thumbX = startX + (endX - startX) * pos;
        paint.setColor(Ui.withAlpha(0xFF000000, 60));
        canvas.drawCircle(thumbX, rect.centerY() + Ui.dp(getContext(), 1), thumbR, paint);
        paint.setColor(0xFFF6FAFF);
        canvas.drawCircle(thumbX, rect.centerY(), thumbR, paint);
        if (isPressed()) {
            paint.setColor(Ui.withAlpha(0xFFFFFFFF, 40));
            canvas.drawCircle(thumbX, rect.centerY(), thumbR + Ui.dp(getContext(), 3), paint);
        }
    }
}

/** Slim glowing progress bar. Set active=true for an animated indeterminate sweep. */
final class LineProgress extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private float progress = 0f;
    private boolean active = false;

    LineProgress(Context c) {
        super(c);
    }

    void setProgress(int percent, boolean running) {
        progress = Math.max(0f, Math.min(1f, percent / 100f));
        active = running;
        invalidate();
        if (active) postInvalidateOnAnimation();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;
        float barH = Ui.dp(getContext(), 8);
        float top = (h - barH) / 2f;
        float bottom = top + barH;
        float r = barH / 2f;

        paint.setStyle(Paint.Style.FILL);
        paint.setShader(null);
        paint.setColor(0xFF14213B);
        rect.set(0, top, w, bottom);
        canvas.drawRoundRect(rect, r, r, paint);

        if (active && progress <= 0.01f) {
            float segW = Math.max(barH * 2f, w * 0.28f);
            float phase = (SystemClock.uptimeMillis() % 1500L) / 1500f;
            float x = (w + segW) * phase - segW;
            canvas.save();
            canvas.clipRect(0, top, w, bottom);
            paint.setShader(new LinearGradient(x, 0, x + segW, 0,
                    new int[]{Ui.withAlpha(Ui.CYAN, 0), Ui.CYAN, Ui.VIOLET, Ui.withAlpha(Ui.VIOLET, 0)},
                    new float[]{0f, 0.3f, 0.7f, 1f}, Shader.TileMode.CLAMP));
            rect.set(x, top, x + segW, bottom);
            canvas.drawRoundRect(rect, r, r, paint);
            canvas.restore();
            paint.setShader(null);
        } else if (progress > 0.001f) {
            float fillW = Math.max(barH, w * progress);
            paint.setShader(new LinearGradient(0, 0, w, 0,
                    new int[]{Ui.CYAN, 0xFF7C5CFF}, null, Shader.TileMode.CLAMP));
            rect.set(0, top, fillW, bottom);
            canvas.drawRoundRect(rect, r, r, paint);
            paint.setShader(null);
            paint.setColor(Ui.withAlpha(0xFFFFFFFF, 170));
            canvas.drawCircle(Math.max(r, fillW - r), (top + bottom) / 2f, r * 0.42f, paint);
        }
        if (active) postInvalidateOnAnimation();
    }
}
