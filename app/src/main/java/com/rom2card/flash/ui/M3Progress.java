package com.rom2card.flash.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

/**
 * M3 Expressive 波浪进度条。
 *
 * <p>不是传统的实心长条，而是一条 <b>粗振幅正弦带</b>：底轨是平的，
 * 进度部分起伏流动，两端圆头。这是 Material 3 Expressive 里最有辨识度的组件之一。
 * 确定进度时波形静止（避免持续重绘），不定态时才逐帧流动。
 */
public class M3Progress extends View {

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();

    private float pct;
    private float target;
    private boolean indeterminate;
    private float phase;
    private float march;      // 不定态段的位置 0..1
    private ValueAnimator anim;
    private long lastFrame;

    public M3Progress(Context c) {
        super(c);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStrokeWidth(Ui.dpf(c, 13f));
    }

    public void setImmediate(int p) {
        if (anim != null) anim.cancel();
        target = pct = clamp(p);
        indeterminate = false;
        invalidate();
    }

    public void setProgress(int p) {
        final float to = clamp(p);
        indeterminate = false;
        if (!Ui.animationsEnabled(getContext())) {
            target = pct = to;
            invalidate();
            return;
        }
        if (anim != null) anim.cancel();
        final float from = pct;
        anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(460);
        anim.setInterpolator(Interp.expressive());
        anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator a) {
                float t = (Float) a.getAnimatedValue();
                pct = from + (to - from) * t;
                invalidate();
            }
        });
        anim.start();
        target = to;
    }

    public void setIndeterminate(boolean on) {
        if (indeterminate == on) return;
        indeterminate = on;
        if (anim != null) anim.cancel();
        if (on) {
            march = 0f;
            postInvalidateOnAnimation();
        } else {
            invalidate();
        }
    }

    private static float clamp(int p) {
        return Math.max(0f, Math.min(100f, p));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        float sw = paint.getStrokeWidth();
        float amp = Ui.dpf(getContext(), 3.6f);
        float wl = Ui.dpf(getContext(), 26f);
        float cy = h / 2f;
        float x0 = sw / 2f + Ui.dpf(getContext(), 2f);
        float x1 = w - sw / 2f - Ui.dpf(getContext(), 2f);
        if (x1 <= x0) return;

        // 底轨：一条平的圆头线
        paint.setColor(Ui.SURFACE_HIGHEST);
        path.reset();
        path.moveTo(x0, cy);
        path.lineTo(x1, cy);
        canvas.drawPath(path, paint);

        if (indeterminate) {
            float usable = x1 - x0;
            float seg = usable * 0.34f;
            float sx = x0 - seg + (usable + seg) * march;
            float ex = Math.min(x1, sx + seg);
            float bx = Math.max(x0, sx);
            if (ex > bx) {
                paint.setColor(Ui.PRIMARY);
                wave(canvas, bx, ex, cy, amp, wl, phase, sw);
            }
            march += 0.022f;
            if (march > 1f) march = 0f;
            phase -= 1.9f;
            throttle();
        } else if (pct > 0.2f) {
            float end = x0 + (x1 - x0) * (pct / 100f);
            paint.setColor(Ui.PRIMARY);
            wave(canvas, x0, Math.max(x0 + sw * 0.6f, end), cy, amp, wl, 0f, sw);
        } else {
            // 0% 时留一个起点圆头，避免整条进度条看起来是"空轨"
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Ui.alpha(Ui.PRIMARY, 0.45f));
            canvas.drawCircle(x0, cy, sw * 0.34f, paint);
            paint.setStyle(Paint.Style.STROKE);
        }
    }

    /** 用一条粗描边的正弦路径表示进度，端点自然成为圆头。 */
    private void wave(Canvas canvas, float x0, float x1, float cy,
                      float amp, float wl, float phase, float sw) {
        path.reset();
        float step = Math.max(2f, wl / 12f);
        path.moveTo(x0, cy + amp * (float) Math.sin((x0 + phase) / wl * 2 * Math.PI));
        for (float x = x0 + step; x < x1; x += step) {
            path.lineTo(x, cy + amp * (float) Math.sin((x + phase) / wl * 2 * Math.PI));
        }
        path.lineTo(x1, cy + amp * (float) Math.sin((x1 + phase) / wl * 2 * Math.PI));
        canvas.drawPath(path, paint);
    }

    /** 不定态 30fps 重绘，够顺滑又不烧电。 */
    private void throttle() {
        long now = System.currentTimeMillis();
        if (now - lastFrame < 32) {
            postInvalidateDelayed(16);
        } else {
            lastFrame = now;
            postInvalidateOnAnimation();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        if (anim != null) anim.cancel();
    }
}
