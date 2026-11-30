package com.rom2card.flash.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/**
 * M3 勾选框：18dp 方块、2dp 圆角。未选是描边，选中填主色并画白勾。
 */
public class M3Check extends View {

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path tick = new Path();
    private final RectF box = new RectF();
    private boolean checked;
    private float anim;
    private ValueAnimator va;

    public M3Check(Context c) {
        super(c);
    }

    public boolean isChecked() {
        return checked;
    }

    public void setChecked(boolean v) {
        checked = v;
        anim = v ? 1f : 0f;
        invalidate();
    }

    public void animateTo(boolean v, boolean animate) {
        checked = v;
        float to = v ? 1f : 0f;
        if (!animate || !Ui.animationsEnabled(getContext())) {
            if (va != null) va.cancel();
            anim = to;
            invalidate();
            return;
        }
        if (va != null) va.cancel();
        final float from = anim;
        va = ValueAnimator.ofFloat(0f, 1f);
        va.setDuration(220);
        va.setInterpolator(Interp.expressive());
        va.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator a) {
                float t = (Float) a.getAnimatedValue();
                anim = from + (to - from) * t;
                invalidate();
            }
        });
        va.start();
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        int s = Ui.dp(getContext(), 18);
        setMeasuredDimension(
                MeasureSpec.getMode(wSpec) == MeasureSpec.EXACTLY
                        ? MeasureSpec.getSize(wSpec) : s,
                MeasureSpec.getMode(hSpec) == MeasureSpec.EXACTLY
                        ? MeasureSpec.getSize(hSpec) : s);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth();
        float h = getHeight();
        float inset = Ui.dpf(getContext(), 1.5f);
        float r = Ui.dpf(getContext(), 2f);
        box.set(inset, inset, w - inset, h - inset);

        p.setStyle(Paint.Style.FILL);
        p.setColor(Ui.alpha(Ui.PRIMARY, anim));
        canvas.drawRoundRect(box, r, r, p);

        if (anim < 0.98f) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Ui.dpf(getContext(), 2f));
            p.setColor(Ui.mix(Ui.ON_SURFACE_VAR, Ui.PRIMARY, anim));
            canvas.drawRoundRect(box, r, r, p);
        }

        if (anim > 0.06f) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Ui.dpf(getContext(), 2.2f));
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            p.setColor(Ui.alpha(Ui.ON_PRIMARY, anim));
            tick.reset();
            tick.moveTo(w * 0.26f, h * 0.52f);
            tick.lineTo(w * 0.43f, h * 0.69f);
            tick.lineTo(w * 0.75f, h * 0.32f);
            canvas.drawPath(tick, p);
        }
    }
}
