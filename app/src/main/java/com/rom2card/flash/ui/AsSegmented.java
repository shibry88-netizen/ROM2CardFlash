package com.rom2card.flash.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

/**
 * iOS 分段控件：浅灰轨道 + 白色滑块，切换时滑块 380ms 缓出滑过去。
 */
public class AsSegmented extends ViewGroup {

    public interface OnSeg {
        void onSeg(int index);
    }

    private final String[] labels;
    private final TextView[] tabs;
    private final View thumb;
    private int index = -1;
    private float pos = -1f;
    private ValueAnimator anim;
    private OnSeg listener;
    private boolean laidOut;

    public AsSegmented(Context c, String[] labels) {
        super(c);
        this.labels = labels;
        setBackground(As.fill(c, 0xFFEDEDEF, 10));

        thumb = new View(c);
        // 不能给滑块加 elevation：ViewGroup 按 Z 排序绘制，抬高后会盖住文字
        GradientDrawable d = As.stroke(c, Color.WHITE, 0x0D000000, 8);
        thumb.setBackground(d);
        thumb.setVisibility(INVISIBLE);
        addView(thumb, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));

        tabs = new TextView[labels.length];
        for (int i = 0; i < labels.length; i++) {
            final int at = i;
            TextView t = new TextView(c);
            t.setText(labels[i]);
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            t.setGravity(Gravity.CENTER);
            t.setIncludeFontPadding(false);
            t.setSingleLine(true);
            t.setClickable(true);
            t.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (!isEnabled()) return;
                    if (listener != null) listener.onSeg(at);
                    else setIndex(at, true);
                }
            });
            tabs[i] = t;
            addView(t);
        }
        paintTabs();
    }

    public void setOnSeg(OnSeg l) {
        this.listener = l;
    }

    @Override
    public void setEnabled(boolean enabled) {
        super.setEnabled(enabled);
        setAlpha(enabled ? 1f : 0.45f);
        for (TextView t : tabs) t.setClickable(enabled);
    }

    public int index() {
        return index;
    }

    /** -1 表示当前勾选不属于任何预设，滑块隐藏。 */
    public void setIndex(int i, boolean animate) {
        if (i < -1 || i >= labels.length) i = -1;
        if (i == index && i >= 0 && laidOut && thumb.getVisibility() == VISIBLE
                && Math.abs(pos - i) < 0.01f) return;
        index = i;
        paintTabs();
        if (i < 0) {
            thumb.setVisibility(INVISIBLE);
            return;
        }
        thumb.setVisibility(VISIBLE);
        if (!laidOut || !animate) {
            pos = i;
            requestLayout();
            return;
        }
        if (anim != null) anim.cancel();
        final float from = pos < 0 ? i : pos;
        anim = ValueAnimator.ofFloat(from, i);
        anim.setDuration(380);
        anim.setInterpolator(As.EASE);
        anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator a) {
                pos = (Float) a.getAnimatedValue();
                layoutThumb();
            }
        });
        anim.start();
    }

    public void setIndex(int i) {
        setIndex(i, true);
    }

    private void paintTabs() {
        for (int i = 0; i < tabs.length; i++) {
            boolean on = i == index;
            tabs[i].setTextColor(on ? As.INK : As.INK2);
            tabs[i].setTypeface(on ? As.medium(getContext()) : As.regular(getContext()));
        }
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int w = MeasureSpec.getSize(widthSpec);
        int hMode = MeasureSpec.getMode(heightSpec);
        int h = hMode == MeasureSpec.EXACTLY ? MeasureSpec.getSize(heightSpec) : As.dp(getContext(), 34);
        setMeasuredDimension(w, h);

        int segW = (w - As.dp(getContext(), 4)) / labels.length;
        int childH = MeasureSpec.makeMeasureSpec(h - As.dp(getContext(), 4), MeasureSpec.EXACTLY);
        for (TextView t : tabs) {
            t.measure(MeasureSpec.makeMeasureSpec(segW, MeasureSpec.EXACTLY), childH);
        }
        thumb.measure(MeasureSpec.makeMeasureSpec(segW, MeasureSpec.EXACTLY), childH);
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        laidOut = true;
        int pad = As.dp(getContext(), 2);
        int segW = (getWidth() - pad * 2) / labels.length;
        int childH = getHeight() - pad * 2;
        for (int i = 0; i < tabs.length; i++) {
            int left = pad + i * segW;
            tabs[i].layout(left, pad, left + segW, pad + childH);
        }
        layoutThumb();
    }

    private void layoutThumb() {
        if (getWidth() == 0) return;
        int pad = As.dp(getContext(), 2);
        int segW = (getWidth() - pad * 2) / labels.length;
        int childH = getHeight() - pad * 2;
        float p = pos < 0 ? index : pos;
        if (p < 0) p = 0;
        int left = Math.round(pad + p * segW);
        thumb.layout(left, pad, left + segW, pad + childH);
    }
}
