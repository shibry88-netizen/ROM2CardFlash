package com.rom2card.flash.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.text.TextPaint;
import android.view.MotionEvent;
import android.view.View;

/**
 * M3 分段按钮（segmented button）。
 *
 * <p>整体是一枚填充胶囊，中间用 1px 竖线分隔。选中段覆盖 secondaryContainer，
 * 换段时高亮块滑到新位置、文字颜色跟着过渡 —— 比瞬间跳变更有连贯感。
 */
public class SegControl extends View {

    public interface OnSeg {
        void onSeg(int index);
    }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Path clip = new Path();
    private final RectF r = new RectF();

    private final String[] items;
    private int index;
    private float pos;      // 高亮块中心（像素）
    private float segW;
    private OnSeg listener;

    public SegControl(Context c, String[] items) {
        super(c);
        this.items = items;
        tp.setTextSize(Ui.sp(c, 14f));
        tp.setTypeface(Ui.font(android.graphics.Typeface.BOLD));
        tp.setTextAlign(Paint.Align.CENTER);
        setClickable(true);
    }

    public void setOnSeg(OnSeg l) {
        listener = l;
    }

    public int index() {
        return index;
    }

    public void setIndex(int i) {
        if (i < 0 || i >= items.length) return;
        final float to = segW * (i + 0.5f);
        index = i;
        if (segW == 0 || !Ui.animationsEnabled(getContext())) {
            pos = to;
            invalidate();
            return;
        }
        final float from = pos;
        ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        a.setDuration(280);
        a.setInterpolator(Interp.expressive());
        a.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator an) {
                float t = (Float) an.getAnimatedValue();
                pos = from + (to - from) * t;
                invalidate();
            }
        });
        a.start();
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        segW = w / (float) items.length;
        pos = segW * (index + 0.5f);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth();
        float h = getHeight();
        if (w <= 0) return;
        segW = w / (float) items.length;
        float inset = Ui.dpf(getContext(), 1.5f);
        r.set(inset, inset, w - inset, h - inset);
        float cr = r.height() / 2f;

        // 底：surfaceContainer 胶囊
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Ui.SURFACE_CONT);
        canvas.drawRoundRect(r, cr, cr, paint);

        // 高亮块
        clip.reset();
        clip.addRoundRect(r, cr, cr, Path.Direction.CW);
        canvas.save();
        canvas.clipPath(clip);
        float bw = segW - Ui.dpf(getContext(), 6f);
        RectF hi = new RectF(pos - bw / 2f, r.top + Ui.dpf(getContext(), 3.5f),
                pos + bw / 2f, r.bottom - Ui.dpf(getContext(), 3.5f));
        // 选中块用白面 + 一层淡投影，从灰底上"浮"起来
        paint.setColor(0x12000000);
        canvas.drawRoundRect(new RectF(hi.left, hi.top + Ui.dpf(getContext(), 1.5f),
                hi.right, hi.bottom + Ui.dpf(getContext(), 1.5f)),
                hi.height() / 2f, hi.height() / 2f, paint);
        paint.setColor(Ui.SURFACE_LOWEST);
        canvas.drawRoundRect(hi, hi.height() / 2f, hi.height() / 2f, paint);
        canvas.restore();

        // 分隔线：被高亮块盖住的那段不画
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(1, Ui.dp(getContext(), 0.8f)));
        paint.setColor(Ui.alpha(Ui.OUTLINE, 0.5f));
        for (int i = 1; i < items.length; i++) {
            float x = segW * i;
            if (Math.abs(x - pos) < segW * 0.5f - Ui.dpf(getContext(), 4f)) continue;
            canvas.drawLine(x, r.top + r.height() * 0.3f,
                    x, r.bottom - r.height() * 0.3f, paint);
        }

        // 文字
        paint.setStyle(Paint.Style.FILL);
        float baseY = h / 2f - (tp.descent() + tp.ascent()) / 2f;
        for (int i = 0; i < items.length; i++) {
            float cx = segW * (i + 0.5f);
            float cover = Math.max(0f, 1f - Math.abs(cx - pos) / segW);
            tp.setColor(Ui.mix(Ui.ON_SURFACE_VAR, Ui.PRIMARY, cover));
            canvas.drawText(items[i], cx, baseY, tp);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_UP) {
            int i = (int) (e.getX() / segW);
            if (i >= 0 && i < items.length && i != index) {
                setIndex(i);
                if (listener != null) listener.onSeg(i);
            }
        }
        return true;
    }
}
