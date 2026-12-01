package com.rom2card.flash.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;
import android.view.animation.LinearInterpolator;

/**
 * 任务页的环形进度：12.5dp 粗、圆头、蓝到深蓝的线性渐变。
 * 未拿到确定进度时画一段旋转的弧，和官网原型的「呼吸」感一致。
 */
public class AsRing extends View {

    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arc = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF oval = new RectF();

    private float stroke;
    private float progress;
    private float shown;
    private boolean indeterminate;
    private float spin;
    private ValueAnimator indeterminateAnim;
    private ValueAnimator progressAnim;

    public AsRing(Context c) {
        super(c);
        stroke = As.dpf(c, 12.5f);
        track.setStyle(Paint.Style.STROKE);
        track.setStrokeWidth(stroke);
        track.setStrokeCap(Paint.Cap.ROUND);
        track.setColor(0xFFE9E9EE);

        arc.setStyle(Paint.Style.STROKE);
        arc.setStrokeWidth(stroke);
        arc.setStrokeCap(Paint.Cap.ROUND);
    }

    public void setProgress(int pct, boolean animate) {
        pct = Math.max(0, Math.min(100, pct));
        if (progressAnim != null) progressAnim.cancel();
        if (!animate || getWidth() == 0) {
            progress = shown = pct;
            invalidate();
            return;
        }
        progressAnim = ValueAnimator.ofFloat(shown, pct);
        progressAnim.setDuration(480);
        progressAnim.setInterpolator(new LinearInterpolator());
        progressAnim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator a) {
                shown = (Float) a.getAnimatedValue();
                progress = shown;
                invalidate();
            }
        });
        progressAnim.start();
    }

    public void setProgress(int pct) {
        setProgress(pct, true);
    }

    public void setImmediate(int pct) {
        setProgress(pct, false);
    }

    public int progress() {
        return Math.round(progress);
    }

    public void setIndeterminate(boolean on) {
        if (indeterminate == on) return;
        indeterminate = on;
        if (on) {
            if (indeterminateAnim == null) {
                indeterminateAnim = ValueAnimator.ofFloat(0f, 360f);
                indeterminateAnim.setDuration(1100);
                indeterminateAnim.setRepeatCount(ValueAnimator.INFINITE);
                indeterminateAnim.setInterpolator(new LinearInterpolator());
                indeterminateAnim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                    @Override
                    public void onAnimationUpdate(ValueAnimator a) {
                        spin = (Float) a.getAnimatedValue();
                        invalidate();
                    }
                });
            }
            indeterminateAnim.start();
        } else if (indeterminateAnim != null) {
            indeterminateAnim.cancel();
        }
        invalidate();
    }

    public boolean isIndeterminate() {
        return indeterminate;
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        float pad = stroke / 2f + As.dpf(getContext(), 1f);
        oval.set(pad, pad, w - pad, h - pad);
        arc.setShader(new LinearGradient(0, 0, w, h, 0xFF0A84FF, 0xFF0060D1,
                Shader.TileMode.CLAMP));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float cx = getWidth() / 2f;
        float cy = getHeight() / 2f;
        float r = Math.min(getWidth(), getHeight()) / 2f - stroke / 2f - As.dpf(getContext(), 1f);
        if (r <= 0) return;

        canvas.drawCircle(cx, cy, r, track);
        if (indeterminate) {
            canvas.drawArc(oval, -90 + spin, 78, false, arc);
        } else if (shown > 0) {
            canvas.drawArc(oval, -90, 360f * shown / 100f, false, arc);
        }
    }
}
