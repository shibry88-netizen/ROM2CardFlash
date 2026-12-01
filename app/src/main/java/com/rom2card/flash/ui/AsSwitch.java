package com.rom2card.flash.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/**
 * iOS 开关：51×31dp，灰轨道 / 绿轨道，白色圆钮带一点投影。
 */
public class AsSwitch extends View {

    public interface OnChecked {
        void onChecked(boolean checked);
    }

    private static final int TRACK_OFF = 0xFFE5E5EA;

    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumb = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbShadow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    private boolean checked;
    private float t;
    private ValueAnimator anim;
    private OnChecked listener;

    public AsSwitch(Context c) {
        super(c);
        setClickable(true);
        setFocusable(true);
        thumb.setColor(0xFFFFFFFF);
        thumbShadow.setColor(0x26000000);
    }

    public void setOnChecked(OnChecked l) {
        this.listener = l;
    }

    public boolean isChecked() {
        return checked;
    }

    public void setChecked(boolean on) {
        setChecked(on, true);
    }

    public void setChecked(boolean on, boolean animate) {
        if (checked == on && (anim == null || !anim.isRunning())) {
            checked = on;
            t = on ? 1f : 0f;
            invalidate();
            return;
        }
        checked = on;
        if (!animate || getWidth() == 0) {
            t = on ? 1f : 0f;
            invalidate();
            return;
        }
        if (anim != null) anim.cancel();
        anim = ValueAnimator.ofFloat(t, on ? 1f : 0f);
        anim.setDuration(280);
        anim.setInterpolator(As.SPRING);
        anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator a) {
                t = (Float) a.getAnimatedValue();
                invalidate();
            }
        });
        anim.start();
    }

    @Override
    public boolean performClick() {
        setChecked(!checked);
        if (listener != null) listener.onChecked(checked);
        return true;
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int w = MeasureSpec.getMode(widthSpec) == MeasureSpec.EXACTLY
                ? MeasureSpec.getSize(widthSpec) : As.dp(getContext(), 51);
        int h = MeasureSpec.getMode(heightSpec) == MeasureSpec.EXACTLY
                ? MeasureSpec.getSize(heightSpec) : As.dp(getContext(), 31);
        setMeasuredDimension(w, h);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth();
        float h = getHeight();
        float r = h / 2f;

        int color = As.blend(TRACK_OFF, As.GREEN, t);
        track.setColor(color);
        rect.set(0, 0, w, h);
        canvas.drawRoundRect(rect, r, r, track);

        float radius = r - As.dpf(getContext(), 2f);
        float travel = w - 2 * As.dpf(getContext(), 2f) - radius * 2;
        float cx = As.dpf(getContext(), 2f) + radius + travel * t;
        float cy = h / 2f;

        canvas.drawCircle(cx, cy + As.dpf(getContext(), 0.7f), radius + As.dpf(getContext(), 0.4f), thumbShadow);
        canvas.drawCircle(cx, cy, radius, thumb);
    }
}
