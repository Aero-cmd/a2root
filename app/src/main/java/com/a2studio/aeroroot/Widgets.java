package com.a2studio.aeroroot;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.SoundEffectConstants;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

/** Slow-drifting aurora background. Low frame rate to keep the headset cool. */
final class AeroBackgroundView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final long start = SystemClock.uptimeMillis();
    private long lastFrame = 0L;
    private boolean attached = false;

    AeroBackgroundView(Context c) {
        super(c);
        setWillNotDraw(false);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        attached = true;
    }

    @Override
    protected void onDetachedFromWindow() {
        attached = false;
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;
        float t = (SystemClock.uptimeMillis() - start) / 1000f;

        paint.setStyle(Paint.Style.FILL);
        paint.setShader(new LinearGradient(0, 0, 0, h,
                new int[]{0xFF0B1020, 0xFF070A14, 0xFF05070E},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, w, h, paint);

        drawBlob(canvas, w * (0.12f + 0.05f * (float) Math.sin(t * 0.21f)),
                h * (0.08f + 0.05f * (float) Math.cos(t * 0.17f)),
                w * 0.62f, 0xFF3BB6E8, 54);
        drawBlob(canvas, w * (0.88f + 0.05f * (float) Math.cos(t * 0.19f)),
                h * (0.22f + 0.06f * (float) Math.sin(t * 0.23f)),
                w * 0.55f, 0xFF7B63F0, 46);
        drawBlob(canvas, w * (0.42f + 0.06f * (float) Math.sin(t * 0.15f)),
                h * (0.98f + 0.04f * (float) Math.cos(t * 0.16f)),
                w * 0.60f, 0xFF1FA594, 28);

        paint.setShader(null);
        if (attached) {
            long now = SystemClock.uptimeMillis();
            if (now - lastFrame >= 45L) {
                lastFrame = now;
                postInvalidateDelayed(45L);
            } else {
                postInvalidateDelayed(45L - (now - lastFrame));
            }
        }
    }

    private void drawBlob(Canvas canvas, float cx, float cy, float r, int color, int alpha) {
        paint.setShader(new RadialGradient(cx, cy, r,
                new int[]{Ui.withAlpha(color, alpha), Ui.withAlpha(color, alpha / 3), 0x00000000},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, getWidth(), getHeight(), paint);
        paint.setShader(null);
    }
}

/** Soft status orb with an orbit arc. Modes: 0 idle, 1 busy, 2 active, 3 error. */
final class StatusOrb extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF arcRect = new RectF();
    private int mode = 0;
    private long lastFrame = 0L;

    StatusOrb(Context c) {
        super(c);
    }

    void setMode(int m) {
        if (mode != m) {
            mode = m;
            invalidate();
        }
    }

    private int accent() {
        if (mode == 2) return Ui.GREEN;
        if (mode == 3) return Ui.RED;
        if (mode == 1) return Ui.CYAN;
        return Ui.VIOLET;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;
        float cx = w / 2f;
        float cy = h / 2f;
        float r = Math.min(w, h) * 0.5f;
        float t = (SystemClock.uptimeMillis() % 600000L) / 1000f;
        int accent = accent();
        float breath = 0.5f + 0.5f * (float) Math.sin(t * 1.7f);

        paint.setStyle(Paint.Style.FILL);
        paint.setShader(new RadialGradient(cx, cy, r * 0.98f,
                new int[]{Ui.withAlpha(accent, mode == 1 ? 96 : 66), Ui.withAlpha(accent, 20), 0x00000000},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawCircle(cx, cy, r * 0.98f, paint);
        paint.setShader(null);

        float ringR = r * 0.77f;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Ui.dp(getContext(), 1.4f));
        paint.setColor(Ui.withAlpha(accent, 66));
        canvas.drawCircle(cx, cy, ringR, paint);

        arcRect.set(cx - ringR, cy - ringR, cx + ringR, cy + ringR);
        paint.setStrokeWidth(Ui.dp(getContext(), 2.4f));
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setColor(accent);
        float start = (t * (mode == 1 ? 210f : 38f)) % 360f;
        canvas.drawArc(arcRect, start, mode == 1 ? 112f : 62f, false, paint);
        paint.setColor(Ui.withAlpha(accent, 120));
        canvas.drawArc(arcRect, start + 180f, mode == 1 ? 46f : 24f, false, paint);

        float core = r * (mode == 1 ? 0.30f + 0.02f * (float) Math.sin(t * 6f) : 0.31f + 0.015f * breath);
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(new RadialGradient(cx - core * 0.30f, cy - core * 0.34f, core * 1.9f,
                new int[]{0xFFFFFFFF, accent, Ui.blend(accent, 0xFF000000, 0.42f)},
                new float[]{0f, 0.42f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawCircle(cx, cy, core, paint);
        paint.setShader(null);
        paint.setColor(0x55FFFFFF);
        canvas.drawCircle(cx - core * 0.30f, cy - core * 0.34f, core * 0.28f, paint);

        long now = SystemClock.uptimeMillis();
        if (now - lastFrame >= (mode == 1 ? 26L : 42L)) {
            lastFrame = now;
            postInvalidateDelayed(mode == 1 ? 26L : 42L);
        }
    }
}

/** Pill toggle with a sliding, animated thumb. */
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
        animator.setDuration(190);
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
    protected void onDraw(Canvas canvas) {
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;
        float pad = Ui.dp(getContext(), 2);
        rect.set(pad, pad, w - pad, h - pad);
        float r = rect.height() / 2f;
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(null);
        paint.setColor(Ui.blend(0xFF263149, Ui.CYAN, pos));
        canvas.drawRoundRect(rect, r, r, paint);

        float thumbR = r - Ui.dp(getContext(), 4);
        float startX = rect.left + r;
        float endX = rect.right - r;
        float thumbX = startX + (endX - startX) * pos;
        paint.setColor(checked ? Ui.DARK_TEXT : 0xFFD7E0F0);
        canvas.drawCircle(thumbX, rect.centerY(), thumbR, paint);
    }
}

/** Slim progress bar with smooth fill, glow head and moving shimmer. */
final class LineProgress extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private float progress = 0f;
    private float target = 0f;
    private boolean active = false;
    private ValueAnimator animator;

    LineProgress(Context c) {
        super(c);
    }

    void setProgress(int percent, boolean running) {
        target = Math.max(0f, Math.min(1f, percent / 100f));
        active = running;
        if (animator != null) animator.cancel();
        if (Math.abs(target - progress) > 0.002f) {
            animator = ValueAnimator.ofFloat(progress, target);
            animator.setDuration(active ? 260 : 340);
            animator.setInterpolator(new DecelerateInterpolator());
            animator.addUpdateListener(a -> {
                progress = (Float) a.getAnimatedValue();
                invalidate();
            });
            animator.start();
        } else {
            progress = target;
            invalidate();
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;
        float barH = Ui.dp(getContext(), 7);
        float top = (h - barH) / 2f;
        float bottom = top + barH;
        float r = barH / 2f;

        paint.setStyle(Paint.Style.FILL);
        paint.setShader(null);
        paint.setColor(Ui.SURFACE_2);
        rect.set(0, top, w, bottom);
        canvas.drawRoundRect(rect, r, r, paint);

        long now = SystemClock.uptimeMillis();
        if (active && progress <= 0.02f) {
            float segW = Math.max(barH * 5f, w * 0.26f);
            float phase = (now % 1400L) / 1400f;
            float x = (w + segW) * phase - segW;
            canvas.save();
            canvas.clipRect(0, top, w, bottom);
            paint.setShader(new LinearGradient(x, 0, x + segW, 0,
                    new int[]{Ui.withAlpha(Ui.CYAN, 0), Ui.CYAN, Ui.VIOLET, Ui.withAlpha(Ui.VIOLET, 0)},
                    new float[]{0f, 0.35f, 0.65f, 1f}, Shader.TileMode.CLAMP));
            rect.set(x, top, x + segW, bottom);
            canvas.drawRoundRect(rect, r, r, paint);
            paint.setShader(null);
            canvas.restore();
        } else if (progress > 0.001f) {
            float fillW = Math.max(barH, w * progress);
            canvas.save();
            canvas.clipRect(0, top, fillW, bottom);
            paint.setShader(new LinearGradient(0, 0, w, 0,
                    new int[]{0xFF57D6F5, 0xFF8F7CFF}, null, Shader.TileMode.CLAMP));
            rect.set(0, top, fillW, bottom);
            canvas.drawRoundRect(rect, r, r, paint);
            paint.setShader(null);
            if (active) {
                float shimmerW = Math.max(barH * 2.5f, w * 0.10f);
                float phase = (now % 1500L) / 1500f;
                float sx = (fillW + shimmerW) * phase - shimmerW;
                paint.setShader(new LinearGradient(sx, 0, sx + shimmerW, 0,
                        new int[]{0x00FFFFFF, 0x55FFFFFF, 0x00FFFFFF}, null, Shader.TileMode.CLAMP));
                rect.set(sx, top, sx + shimmerW, bottom);
                canvas.drawRoundRect(rect, r, r, paint);
                paint.setShader(null);
            }
            canvas.restore();
            paint.setColor(0xCCFFFFFF);
            canvas.drawCircle(fillW - r, top + r, r * 0.55f, paint);
        }
        if (active) {
            long delay = 33L;
            postInvalidateDelayed(delay);
        }
    }
}
