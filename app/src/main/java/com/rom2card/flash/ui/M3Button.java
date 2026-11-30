package com.rom2card.flash.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.text.TextPaint;
import android.view.MotionEvent;
import android.view.View;

/**
 * M3 按钮：Filled / Tonal / Outlined / Text / Danger 五种。
 *
 * <p>全部为 pill 形状（圆角 = 高度一半），高度由布局给（标准 56dp）。
 * 按下时叠一层 12% 的状态层并缩到 0.96，松手用 expressive 曲线弹回。
 */
public class M3Button extends View {

    public static final int FILLED = 0;
    public static final int TONAL = 1;
    public static final int OUTLINED = 2;
    public static final int TEXT = 3;
    public static final int DANGER = 4;

    private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint state = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();

    private int variant = FILLED;
    private CharSequence text = "";
    private boolean enabled = true;
    private float press;   // 0..1 状态层
    private float downAt;
    private float radius = -1; // <0 表示 pill

    public M3Button(Context c) {
        super(c);
        tp.setTextSize(Ui.sp(c, 15f));
        tp.setTypeface(Ui.font(android.graphics.Typeface.BOLD));
        tp.setTextAlign(Paint.Align.CENTER);
        setClickable(true);
        setFocusable(true);
    }

    public static M3Button of(Context c, CharSequence label, int variant) {
        M3Button b = new M3Button(c);
        b.text = label;
        b.variant = variant;
        return b;
    }

    public M3Button setVariant(int v) {
        variant = v;
        invalidate();
        return this;
    }

    public M3Button setText(CharSequence t) {
        text = t == null ? "" : t;
        requestLayout();
        invalidate();
        return this;
    }

    public CharSequence getText() {
        return text;
    }

    /** 固定圆角（默认 pill）。 */
    public M3Button setCorner(float dp) {
        radius = Ui.dpf(getContext(), dp);
        invalidate();
        return this;
    }

    @Override
    public void setEnabled(boolean e) {
        enabled = e;
        setAlpha(e ? 1f : 0.38f);
        super.setEnabled(e);
    }

    private int fill() {
        switch (variant) {
            case TONAL:
                return Ui.SECONDARY_CONTAINER;
            case OUTLINED:
            case TEXT:
                return 0x00000000;
            case DANGER:
                return Ui.ERROR;
            default:
                return Ui.PRIMARY;
        }
    }

    private int fg() {
        switch (variant) {
            case TONAL:
                return Ui.ON_SECONDARY_CONTAINER;
            case OUTLINED:
            case TEXT:
                return Ui.PRIMARY;
            case DANGER:
                return Ui.ON_ERROR;
            default:
                return Ui.ON_PRIMARY;
        }
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int wMode = MeasureSpec.getMode(widthSpec);
        int hMode = MeasureSpec.getMode(heightSpec);
        int w;
        if (wMode == MeasureSpec.EXACTLY) {
            w = MeasureSpec.getSize(widthSpec);
        } else {
            float tw = tp.measureText(text.toString());
            w = (int) (tw + Ui.dpf(getContext(), 48));
            if (wMode == MeasureSpec.AT_MOST) w = Math.min(w, MeasureSpec.getSize(widthSpec));
        }
        int h = hMode == MeasureSpec.EXACTLY ? MeasureSpec.getSize(heightSpec)
                : Ui.dp(getContext(), 56);
        setMeasuredDimension(w, h);
    }

    private float corner() {
        return radius >= 0 ? radius : getHeight() / 2f;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float inset = Ui.dpf(getContext(), 1.5f);
        r.set(inset, inset, getWidth() - inset, getHeight() - inset);
        float cr = Math.min(corner(), r.height() / 2f);

        int f = fill();
        if (f != 0) {
            bg.setStyle(Paint.Style.FILL);
            bg.setColor(f);
            canvas.drawRoundRect(r, cr, cr, bg);
        } else if (variant == OUTLINED) {
            bg.setStyle(Paint.Style.STROKE);
            bg.setStrokeWidth(Ui.dpf(getContext(), 1f));
            bg.setColor(Ui.OUTLINE);
            canvas.drawRoundRect(r, cr, cr, bg);
        }

        if (press > 0.01f && variant != TEXT) {
            state.setColor(Ui.alpha(fg(), 0.12f * press));
            canvas.drawRoundRect(r, cr, cr, state);
        } else if (press > 0.01f) {
            state.setColor(Ui.alpha(Ui.PRIMARY, 0.10f * press));
            canvas.drawRoundRect(r, cr, cr, state);
        }

        tp.setColor(fg());
        float ty = getHeight() / 2f - (tp.descent() + tp.ascent()) / 2f;
        canvas.drawText(text.toString(), getWidth() / 2f, ty, tp);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (!enabled) return false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downAt = System.currentTimeMillis();
                animatePress(1f);
                break;
            case MotionEvent.ACTION_CANCEL:
                animatePress(0f);
                break;
            case MotionEvent.ACTION_UP:
                animatePress(0f);
                if (System.currentTimeMillis() - downAt < 600) performClick();
                break;
            default:
                break;
        }
        return true;
    }

    private void animatePress(final float to) {
        final float from = press;
        if (!Ui.animationsEnabled(getContext())) {
            press = to;
            setScaleX(to > 0 ? 0.96f : 1f);
            setScaleY(to > 0 ? 0.96f : 1f);
            invalidate();
            return;
        }
        android.animation.ValueAnimator a =
                android.animation.ValueAnimator.ofFloat(0f, 1f);
        a.setDuration(to > 0 ? 90 : 240);
        a.setInterpolator(to > 0 ? Interp.linear() : Interp.expressive());
        a.addUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(android.animation.ValueAnimator an) {
                float t = (Float) an.getAnimatedValue();
                press = from + (to - from) * t;
                float s = 1f - 0.04f * press;
                setScaleX(s);
                setScaleY(s);
                invalidate();
            }
        });
        a.start();
    }

    /** 入场：轻微放大 + 淡入。 */
    public void enter(int delay) {
        if (!Ui.animationsEnabled(getContext())) return;
        setAlpha(0f);
        setScaleX(0.94f);
        setScaleY(0.94f);
        animate().alpha(1f).scaleX(1f).scaleY(1f)
                .setStartDelay(delay)
                .setDuration(Ui.DUR_SLOW)
                .setInterpolator(Interp.expressive()).start();
    }
}
