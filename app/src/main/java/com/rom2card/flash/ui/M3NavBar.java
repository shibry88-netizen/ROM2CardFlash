package com.rom2card.flash.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.text.TextPaint;
import android.view.MotionEvent;
import android.view.View;

/**
 * M3 NavigationBar：4 个等宽 item，选中的图标落在 64×32 的 pill 指示器上。
 *
 * <p>切换时指示器宽度从 32dp 拉到 64dp、图标轻微放大，走 expressive 曲线（带回弹）。
 */
public class M3NavBar extends View {

    public interface OnTab {
        void onTab(int index);
    }

    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint label = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();

    private final String[] labels;
    private final Drawable[] icons;
    private final float[] frac;
    private int selected;
    private OnTab listener;

    public M3NavBar(Context c, String[] labels, int[] iconRes) {
        super(c);
        this.labels = labels;
        this.icons = new Drawable[iconRes.length];
        this.frac = new float[iconRes.length];
        for (int i = 0; i < iconRes.length; i++) {
            icons[i] = c.getResources().getDrawable(iconRes[i], null);
            icons[i].mutate();
        }
        frac[0] = 1f;
        label.setTextSize(Ui.sp(c, 12f));
        label.setTypeface(Ui.font(android.graphics.Typeface.BOLD));
        label.setTextAlign(Paint.Align.CENTER);
        track.setColor(Ui.SURFACE_CONT);
    }

    public void setOnTab(OnTab l) {
        listener = l;
    }

    public int selected() {
        return selected;
    }

    public void setSelected(int idx, boolean animate) {
        if (idx < 0 || idx >= labels.length) return;
        if (idx == selected && frac[idx] > 0.99f) return;
        final float[] from = frac.clone();
        final int target = idx;
        selected = idx;
        if (!animate || !Ui.animationsEnabled(getContext())) {
            for (int i = 0; i < frac.length; i++) frac[i] = i == idx ? 1f : 0f;
            invalidate();
            return;
        }
        ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        a.setDuration(380);
        a.setInterpolator(Interp.expressive());
        a.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator an) {
                float t = (Float) an.getAnimatedValue();
                for (int i = 0; i < frac.length; i++) {
                    float to = i == target ? 1f : 0f;
                    frac[i] = from[i] + (to - from[i]) * t;
                }
                invalidate();
            }
        });
        a.start();
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int w = MeasureSpec.getMode(widthSpec) == MeasureSpec.EXACTLY
                ? MeasureSpec.getSize(widthSpec)
                : Ui.dp(getContext(), 360);
        int h = MeasureSpec.getMode(heightSpec) == MeasureSpec.EXACTLY
                ? MeasureSpec.getSize(heightSpec)
                : Ui.dp(getContext(), 80);
        setMeasuredDimension(w, h);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int h = getHeight();
        canvas.drawRect(0, 0, getWidth(), h, track);

        // 顶部一条极淡的分隔线
        track.setColor(0x14000000);
        canvas.drawRect(0, 0, getWidth(), Math.max(1, Ui.dp(getContext(), 0.6f)), track);
        track.setColor(Ui.SURFACE_CONT);

        float itemW = getWidth() / (float) labels.length;
        float pillH = Ui.dpf(getContext(), 32f);
        float pillW = Ui.dpf(getContext(), 64f);
        float pillTop = Ui.dpf(getContext(), 10f);
        float iconSize = Ui.dpf(getContext(), 24f);

        for (int i = 0; i < labels.length; i++) {
            float cx = itemW * (i + 0.5f);
            float f = frac[i];

            // 指示器：宽 32→64，透明→secondaryContainer
            if (f > 0.01f) {
                float w = pillW * (0.5f + 0.5f * f);
                r.set(cx - w / 2f, pillTop, cx + w / 2f, pillTop + pillH);
                pill.setColor(Ui.alpha(Ui.PRIMARY_CONTAINER, Math.min(1f, f * 1.6f)));
                canvas.drawRoundRect(r, pillH / 2f, pillH / 2f, pill);
            }

            // 图标
            float s = iconSize * (1f + 0.02f * f);
            int left = Math.round(cx - s / 2f);
            int top = Math.round(pillTop + pillH / 2f - s / 2f);
            icons[i].setBounds(left, top, Math.round(left + s), Math.round(top + s));
            int tint = Ui.mix(Ui.ON_SURFACE_VAR, Ui.ON_PRIMARY_CONTAINER, f);
            icons[i].setTint(tint);
            icons[i].draw(canvas);

            // 文字
            label.setColor(tint);
            label.setTypeface(Ui.font(f > 0.5f
                    ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL));
            float ty = pillTop + pillH + Ui.dpf(getContext(), 15f);
            canvas.drawText(labels[i], cx, ty, label);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_UP) {
            int idx = (int) (e.getX() / (getWidth() / (float) labels.length));
            if (idx >= 0 && idx < labels.length && idx != selected) {
                if (listener != null) listener.onTab(idx);
            } else if (idx == selected && listener != null) {
                listener.onTab(idx);
            }
        }
        return true;
    }
}
