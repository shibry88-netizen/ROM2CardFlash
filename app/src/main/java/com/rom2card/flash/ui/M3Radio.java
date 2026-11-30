package com.rom2card.flash.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

/** M3 单选钮：外环 2dp，选中时中心填充并带一圈浅色光晕。 */
public class M3Radio extends View {

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private boolean checked;

    public M3Radio(Context c) {
        super(c);
    }

    public void setChecked(boolean v) {
        checked = v;
        invalidate();
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        int s = Ui.dp(getContext(), 20);
        setMeasuredDimension(
                MeasureSpec.getMode(wSpec) == MeasureSpec.EXACTLY
                        ? MeasureSpec.getSize(wSpec) : s,
                MeasureSpec.getMode(hSpec) == MeasureSpec.EXACTLY
                        ? MeasureSpec.getSize(hSpec) : s);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float cx = getWidth() / 2f;
        float cy = getHeight() / 2f;
        float r = Math.min(cx, cy) - Ui.dpf(getContext(), 2f);

        if (checked) {
            p.setStyle(Paint.Style.FILL);
            p.setColor(Ui.alpha(Ui.PRIMARY, 0.12f));
            canvas.drawCircle(cx, cy, r, p);

            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Ui.dpf(getContext(), 2f));
            p.setColor(Ui.PRIMARY);
            canvas.drawCircle(cx, cy, r - Ui.dpf(getContext(), 1f), p);

            p.setStyle(Paint.Style.FILL);
            p.setColor(Ui.PRIMARY);
            canvas.drawCircle(cx, cy, r * 0.46f, p);
        } else {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Ui.dpf(getContext(), 2f));
            p.setColor(Ui.ON_SURFACE_VAR);
            canvas.drawCircle(cx, cy, r - Ui.dpf(getContext(), 1f), p);
        }
    }
}
