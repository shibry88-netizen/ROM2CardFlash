package com.rom2card.flash.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/**
 * M3 开关：52×32 的轨道 + 会变大变小的滑块。
 *
 * <p>未选时滑块 16dp、轨道描边；选中时滑块涨到 24dp、轨道填主色并画白色对钩。
 * 这个「滑块长个儿 + 画勾」是 M3 开关区别于旧版的标志。
 */
public class M3Switch extends View {

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path tick = new Path();
    private final RectF r = new RectF();
    private boolean checked;
    private float frac;
    private ValueAnimator anim;

    public M3Switch(Context c) {
        super(c);
        setClickable(true);
    }

    public boolean isChecked() {
        return checked;
    }

    public void setChecked(boolean v) {
        setChecked(v, true);
    }

    public void setChecked(boolean v, boolean animate) {
        checked = v;
        float to = v ? 1f : 0f;
        if (!animate || !Ui.animationsEnabled(getContext())) {
            if (anim != null) anim.cancel();
            frac = to;
            invalidate();
            return;
        }
        if (anim != null) anim.cancel();
        final float from = frac;
        anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(320);
        anim.setInterpolator(Interp.expressive());
        anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator a) {
                float t = (Float) a.getAnimatedValue();
                frac = from + (to - from) * t;
                invalidate();
            }
        });
        anim.start();
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        int w = MeasureSpec.getMode(wSpec) == MeasureSpec.EXACTLY
                ? MeasureSpec.getSize(wSpec) : Ui.dp(getContext(), 52);
        int h = MeasureSpec.getMode(hSpec) == MeasureSpec.EXACTLY
                ? MeasureSpec.getSize(hSpec) : Ui.dp(getContext(), 32);
        setMeasuredDimension(w, h);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth();
        float h = getHeight();
        float t = frac;

        // 轨道
        r.set(0f, 0f, w, h);
        float cr = h / 2f;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Ui.mix(Ui.SURFACE_HIGH, Ui.PRIMARY, t));
        canvas.drawRoundRect(r, cr, cr, paint);

        if (t < 0.98f) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Ui.dpf(getContext(), 2f));
            paint.setColor(Ui.mix(Ui.alpha(Ui.OUTLINE, 0.75f), Ui.PRIMARY, t));
            canvas.drawRoundRect(r, cr, cr, paint);
        }

        // 滑块：半径 8 → 12
        float pad = Ui.dpf(getContext(), 4f);
        float rad = Ui.dpf(getContext(), 8f + 4f * t);
        float cxOff = pad + Ui.dpf(getContext(), 8f);
        float cxOn = w - pad - Ui.dpf(getContext(), 12f);
        float cx = cxOff + (cxOn - cxOff) * t;
        float cy = h / 2f;

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Ui.mix(0xFF6B6B78, Ui.ON_PRIMARY, t));
        canvas.drawCircle(cx, cy, rad, paint);

        // 选中态的对钩
        if (t > 0.35f) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Ui.dpf(getContext(), 2f));
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setColor(Ui.alpha(Ui.PRIMARY, (t - 0.35f) / 0.65f));

            float u = rad * 1.05f;
            tick.reset();
            tick.moveTo(cx - u * 0.44f, cy);
            tick.lineTo(cx - u * 0.10f, cy + u * 0.34f);
            tick.lineTo(cx + u * 0.46f, cy - u * 0.38f);
            canvas.drawPath(tick, paint);
        }
    }

    public void toggle() {
        setChecked(!checked);
        if (listener != null) listener.onChanged(checked);
    }

    public interface OnCheck {
        void onChanged(boolean checked);
    }

    private OnCheck listener;

    public void setOnCheck(OnCheck l) {
        listener = l;
    }
}
