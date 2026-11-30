package com.rom2card.flash.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.text.TextPaint;
import android.view.View;

/**
 * M3 状态标签（assist chip）：8dp 圆角，14% 透明度的同色底 + 同色文字。
 * 比纯色胶囊更轻，不会在长列表里抢视线。
 */
public class Pill extends View {

    private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();

    private CharSequence text = "";
    private int color = Ui.PRIMARY;

    public Pill(Context c) {
        super(c);
        tp.setTextSize(Ui.sp(c, 12f));
        tp.setTypeface(Ui.font(android.graphics.Typeface.BOLD));
        tp.setTextAlign(Paint.Align.LEFT);
    }

    public static Pill make(Context c, String text, int color) {
        Pill p = new Pill(c);
        p.text = text == null ? "" : text;
        p.color = color;
        return p;
    }

    public void update(String t, int c) {
        text = t == null ? "" : t;
        color = c;
        requestLayout();
        invalidate();
    }

    public void setColor(int c) {
        color = c;
        invalidate();
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        float tw = tp.measureText(text.toString());
        int w = (int) (tw + Ui.dpf(getContext(), 16f));
        int h = Ui.dp(getContext(), 22);
        if (MeasureSpec.getMode(wSpec) == MeasureSpec.EXACTLY) {
            w = MeasureSpec.getSize(wSpec);
        }
        if (MeasureSpec.getMode(hSpec) == MeasureSpec.EXACTLY) {
            h = MeasureSpec.getSize(hSpec);
        }
        setMeasuredDimension(w, h);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float cr = Ui.dpf(getContext(), Ui.R_S);
        r.set(0f, 0f, getWidth(), getHeight());
        bg.setColor(Ui.alpha(color, 0.14f));
        canvas.drawRoundRect(r, cr, cr, bg);

        tp.setColor(color);
        float ty = getHeight() / 2f - (tp.descent() + tp.ascent()) / 2f;
        canvas.drawText(text.toString(), Ui.dpf(getContext(), 8f), ty, tp);
    }
}
