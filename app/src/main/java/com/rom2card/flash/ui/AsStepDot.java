package com.rom2card.flash.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

/**
 * 任务页步骤左侧的状态点：待开始灰环、进行中蓝环内点、已完成绿底白勾。
 */
public class AsStepDot extends View {

    public static final int TODO = 0;
    public static final int NOW = 1;
    public static final int DONE = 2;

    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint body = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mark = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path check = new Path();
    private int state = TODO;

    public AsStepDot(Context c) {
        super(c);
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(As.dpf(c, 1.5f));
        body.setStyle(Paint.Style.FILL);
        mark.setStyle(Paint.Style.STROKE);
        mark.setStrokeWidth(As.dpf(c, 2.2f));
        mark.setStrokeCap(Paint.Cap.ROUND);
        mark.setStrokeJoin(Paint.Join.ROUND);
        mark.setColor(0xFFFFFFFF);
    }

    public void setState(int s) {
        if (state == s) return;
        state = s;
        animate().cancel();
        setScaleX(0.8f);
        setScaleY(0.8f);
        animate().scaleX(1f).scaleY(1f).setDuration(320).setInterpolator(As.SPRING).start();
        invalidate();
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        setMeasuredDimension(As.dp(getContext(), 21), As.dp(getContext(), 21));
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        float s = Math.min(w, h);
        check.reset();
        check.moveTo(s * 0.28f, s * 0.52f);
        check.lineTo(s * 0.44f, s * 0.67f);
        check.lineTo(s * 0.72f, s * 0.35f);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float s = Math.min(getWidth(), getHeight());
        float cx = getWidth() / 2f;
        float cy = getHeight() / 2f;
        float r = s / 2f - As.dpf(getContext(), 1f);

        if (state == DONE) {
            body.setColor(As.GREEN);
            canvas.drawCircle(cx, cy, r, body);
            canvas.drawPath(check, mark);
        } else if (state == NOW) {
            ring.setColor(As.BLUE);
            ring.setStrokeWidth(As.dpf(getContext(), 2f));
            body.setColor(0xFFFFFFFF);
            canvas.drawCircle(cx, cy, r, body);
            canvas.drawCircle(cx, cy, r - ring.getStrokeWidth() / 2f, ring);
            body.setColor(As.BLUE);
            canvas.drawCircle(cx, cy, s * 0.16f, body);
        } else {
            ring.setColor(0xFFD4D4DA);
            ring.setStrokeWidth(As.dpf(getContext(), 1.5f));
            body.setColor(0xFFFFFFFF);
            canvas.drawCircle(cx, cy, r, body);
            canvas.drawCircle(cx, cy, r - ring.getStrokeWidth() / 2f, ring);
        }
    }
}
