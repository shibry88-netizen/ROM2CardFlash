package com.rom2card.flash.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

/**
 * 列表左侧的圆形勾选框（23dp）。radio 模式下画成单选圆点。
 */
public class AsCheck extends View {

    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mark = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path check = new Path();

    private boolean checked;
    private boolean radio;

    public AsCheck(Context c) {
        super(c);
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(As.dpf(c, 1.5f));
        ring.setColor(0xFFC9C9CE);
        ring.setStrokeCap(Paint.Cap.ROUND);
        fill.setStyle(Paint.Style.FILL);
        fill.setColor(As.BLUE);
        mark.setStyle(Paint.Style.STROKE);
        mark.setStrokeWidth(As.dpf(c, 2.4f));
        mark.setColor(0xFFFFFFFF);
        mark.setStrokeCap(Paint.Cap.ROUND);
        mark.setStrokeJoin(Paint.Join.ROUND);
        dot.setStyle(Paint.Style.FILL);
        dot.setColor(0xFFFFFFFF);
    }

    public void setRadio(boolean radio) {
        this.radio = radio;
        invalidate();
    }

    public void setChecked(boolean on) {
        if (checked == on) return;
        checked = on;
        animate().cancel();
        setScaleX(0.86f);
        setScaleY(0.86f);
        animate().scaleX(1f).scaleY(1f).setDuration(300).setInterpolator(As.SPRING).start();
        invalidate();
    }

    public boolean isChecked() {
        return checked;
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int w = MeasureSpec.getMode(widthSpec) == MeasureSpec.EXACTLY
                ? MeasureSpec.getSize(widthSpec) : As.dp(getContext(), 23);
        int h = MeasureSpec.getMode(heightSpec) == MeasureSpec.EXACTLY
                ? MeasureSpec.getSize(heightSpec) : As.dp(getContext(), 23);
        setMeasuredDimension(w, h);
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        float s = Math.min(w, h);
        check.reset();
        check.moveTo(s * 0.28f, s * 0.52f);
        check.lineTo(s * 0.44f, s * 0.67f);
        check.lineTo(s * 0.73f, s * 0.35f);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float s = Math.min(getWidth(), getHeight());
        float cx = getWidth() / 2f;
        float cy = getHeight() / 2f;
        float r = s / 2f - As.dpf(getContext(), 1f);

        if (checked) {
            canvas.drawCircle(cx, cy, r, fill);
            if (radio) {
                canvas.drawCircle(cx, cy, s * 0.15f, dot);
            } else {
                canvas.drawPath(check, mark);
            }
        } else {
            canvas.drawCircle(cx, cy, r - ring.getStrokeWidth() / 2f, ring);
        }
    }
}
