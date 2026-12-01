package com.rom2card.flash.ui;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.PathInterpolator;
import android.widget.TextView;

/**
 * Apple 官网风格的设计令牌：一套中性灰阶 + 单一强调蓝，圆角白卡与发丝线代替阴影堆叠。
 *
 * <p>与 {@link Ui}（M3 令牌）并存，新界面全部走这里。数值对照
 * {@code ROM2CardFlash-UI-apple.html} 的 CSS 变量。
 */
public final class As {

    private As() {}

    // ---------------------------------------------------------------- 颜色

    public static final int BG = 0xFFFBFBFD;
    public static final int CARD = 0xFFFFFFFF;
    public static final int INK = 0xFF1D1D1F;
    public static final int INK2 = 0xFF6E6E73;
    public static final int INK3 = 0xFF86868B;
    public static final int TAB_IDLE = 0xFF8E8E93;

    /** rgba(0,0,0,.07) */
    public static final int LINE = 0x12000000;
    /** rgba(0,0,0,.12) */
    public static final int LINE_STRONG = 0x1F000000;

    public static final int BLUE = 0xFF0071E3;
    public static final int BLUE_DARK = 0xFF0068D1;
    public static final int BLUE_SOFT = 0x1A0071E3;
    public static final int GREEN = 0xFF34C759;
    public static final int ORANGE = 0xFFFF9F0A;
    public static final int RED = 0xFFFF3B30;
    public static final int FILL = 0xFFF5F5F7;
    public static final int TRACK = 0xFFF0F0F2;
    public static final int CHEVRON = 0xFFC1C1C6;
    public static final int HAIRLINE = 0x0A000000;

    public static final int WHITE = 0xFFFFFFFF;

    // ---------------------------------------------------------------- 动效

    /** cubic-bezier(.32,.72,0,1) —— 页面切换与控件位移 */
    public static final PathInterpolator EASE = new PathInterpolator(0.32f, 0.72f, 0f, 1f);
    /** cubic-bezier(.34,1.4,.64,1) —— 开关、勾选的回弹 */
    public static final PathInterpolator SPRING = new PathInterpolator(0.34f, 1.4f, 0.64f, 1f);

    // ---------------------------------------------------------------- 度量

    public static int dp(Context c, float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                c.getResources().getDisplayMetrics()));
    }

    public static float dpf(Context c, float v) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                c.getResources().getDisplayMetrics());
    }

    public static int sp(Context c, float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v,
                c.getResources().getDisplayMetrics()));
    }

    private static Typeface MEDIUM;
    private static Typeface REGULAR;

    /** 中文没有真正的 SF Pro，用系统 medium 字重最接近苹果标题的观感。 */
    public static Typeface medium(Context c) {
        if (MEDIUM == null) MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL);
        return MEDIUM;
    }

    public static Typeface regular(Context c) {
        if (REGULAR == null) REGULAR = Typeface.create("sans-serif", Typeface.NORMAL);
        return REGULAR;
    }

    public static Typeface mono(Context c) {
        return Typeface.create("monospace", Typeface.NORMAL);
    }

    // ---------------------------------------------------------------- 文本

    public static TextView text(Context c, CharSequence s, float sizeSp, int color, boolean medium) {
        TextView v = new TextView(c);
        v.setText(s);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
        v.setTypeface(medium ? medium(c) : regular(c));
        v.setTextColor(color);
        v.setIncludeFontPadding(false);
        return v;
    }

    // ---------------------------------------------------------------- 背景

    public static GradientDrawable fill(Context c, int color, float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dpf(c, radiusDp));
        return d;
    }

    public static GradientDrawable stroke(Context c, int fillColor, int strokeColor, float radiusDp) {
        GradientDrawable d = fill(c, fillColor, radiusDp);
        d.setStroke(Math.max(1, dp(c, 0.5f)), strokeColor);
        return d;
    }

    public static GradientDrawable vertical(Context c, int top, int bottom, float radiusDp) {
        GradientDrawable d = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{top, bottom});
        d.setCornerRadius(dpf(c, radiusDp));
        return d;
    }

    public static Drawable icon(Context c, int res, int color) {
        Drawable d = c.getResources().getDrawable(res, c.getTheme()).mutate();
        d.setTint(color);
        return d;
    }

    // ---------------------------------------------------------------- 交互

    /** 按下轻微缩小、松手回弹，替代水波纹。返回 false 不吞点击事件。 */
    public static void press(final View v) {
        press(v, 0.985f);
    }

    public static void press(final View v, final float scale) {
        v.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View view, MotionEvent e) {
                int a = e.getActionMasked();
                if (a == MotionEvent.ACTION_DOWN) {
                    view.animate().scaleX(scale).scaleY(scale)
                            .setDuration(150).setInterpolator(EASE).start();
                } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                    view.animate().scaleX(1f).scaleY(1f)
                            .setDuration(260).setInterpolator(SPRING).start();
                }
                return false;
            }
        });
    }

    /** 把 view 做成一枚标签：小圆角、浅底、彩色文字。 */
    public static TextView pill(Context c, String text, int bg, int fg) {
        TextView v = text(c, text, 11.5f, fg, true);
        v.setPadding(dp(c, 9), dp(c, 4), dp(c, 9), dp(c, 4));
        v.setBackground(fill(c, bg, 7));
        v.setGravity(android.view.Gravity.CENTER);
        return v;
    }

    public static int statusBar(Context c) {
        int res = c.getResources().getIdentifier("status_bar_height", "dimen", "android");
        return res > 0 ? c.getResources().getDimensionPixelSize(res) : dp(c, 24);
    }

    public static int navBar(Context c) {
        int res = c.getResources().getIdentifier("navigation_bar_height", "dimen", "android");
        int h = res > 0 ? c.getResources().getDimensionPixelSize(res) : 0;
        // 手势导航下这个值仍会返回三键栏高度，超过 36dp 时按手势条处理
        return Math.min(h, dp(c, 48));
    }

    public static int screenWidth(Context c) {
        return c.getResources().getDisplayMetrics().widthPixels;
    }

    /** 线性混色，用于开关轨道由灰变绿。 */
    public static int blend(int from, int to, float t) {
        t = clamp(t, 0f, 1f);
        int a = (int) (((from >>> 24) & 0xFF) + (((to >>> 24) & 0xFF) - ((from >>> 24) & 0xFF)) * t);
        int r = (int) (((from >> 16) & 0xFF) + (((to >> 16) & 0xFF) - ((from >> 16) & 0xFF)) * t);
        int g = (int) (((from >> 8) & 0xFF) + (((to >> 8) & 0xFF) - ((from >> 8) & 0xFF)) * t);
        int b = (int) ((from & 0xFF) + ((to & 0xFF) - (from & 0xFF)) * t);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    public static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }
}
