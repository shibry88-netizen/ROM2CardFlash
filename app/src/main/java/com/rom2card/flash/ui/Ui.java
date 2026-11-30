package com.rom2card.flash.ui;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.View;

/**
 * Material 3 Expressive 设计令牌。
 *
 * 颜色取自 M3 light scheme（violet primary + teal tertiary），
 * 形状与字阶按 M3 shape scale / type scale 定义，
 * 动效按 Expressive motion 的「空间弹簧 + 效果缓出」两套曲线。
 */
public final class Ui {

    private Ui() {}

    // ---------------------------------------------------------------- 颜色角色

    public static final int PRIMARY = 0xFF4C56E0;
    public static final int ON_PRIMARY = 0xFFFFFFFF;
    public static final int PRIMARY_CONTAINER = 0xFFE2E0FF;
    public static final int ON_PRIMARY_CONTAINER = 0xFF0F1160;

    public static final int SECONDARY_CONTAINER = 0xFFE3E1F9;
    public static final int ON_SECONDARY_CONTAINER = 0xFF191A2C;

    public static final int TERTIARY = 0xFF00696E;
    public static final int ON_TERTIARY = 0xFFFFFFFF;
    public static final int TERTIARY_CONTAINER = 0xFF9CF1F6;
    public static final int ON_TERTIARY_CONTAINER = 0xFF002022;

    public static final int ERROR = 0xFFBA1A1A;
    public static final int ON_ERROR = 0xFFFFFFFF;
    public static final int ERROR_CONTAINER = 0xFFFFDAD6;
    public static final int ON_ERROR_CONTAINER = 0xFF410002;

    public static final int SURFACE = 0xFFFBF8FF;
    public static final int SURFACE_LOWEST = 0xFFFFFFFF;
    public static final int SURFACE_LOW = 0xFFF5F2FB;
    public static final int SURFACE_CONT = 0xFFEFEDF6;
    public static final int SURFACE_HIGH = 0xFFE9E7F1;
    public static final int SURFACE_HIGHEST = 0xFFE3E1EC;

    public static final int ON_SURFACE = 0xFF1B1B22;
    public static final int ON_SURFACE_VAR = 0xFF46464F;
    public static final int OUTLINE = 0xFF777680;
    public static final int OUTLINE_VARIANT = 0xFFC7C5D0;

    public static final int SUCCESS = 0xFF1F6F45;
    public static final int SUCCESS_CONTAINER = 0xFFB8F2CE;
    public static final int WARNING = 0xFF8A5100;
    public static final int WARNING_CONTAINER = 0xFFFFDEA6;

    // ---------------------------------------------------------------- 兼容别名
    // 上层界面用这套名字，值已全部映射到 M3 角色。

    public static final int INK = ON_SURFACE;
    public static final int INK2 = ON_SURFACE_VAR;
    public static final int INK3 = 0xFF6E6E7A;
    public static final int ACCENT = PRIMARY;
    public static final int ACCENT2 = TERTIARY;
    public static final int OK = SUCCESS;
    public static final int WARN = WARNING;
    public static final int DANGER = ERROR;
    public static final int TRACK = SURFACE_HIGHEST;
    public static final int LINE = 0x1F1B1B22;

    // ---------------------------------------------------------------- 形状

    public static final int R_XS = 4;
    public static final int R_S = 8;
    public static final int R_M = 12;
    public static final int R_L = 16;
    public static final int R_XL = 28;
    public static final int R_XXL = 36;
    public static final int R_FULL = 999;

    public static final int R_CARD = R_L;
    public static final int R_PANEL = R_XL;
    public static final int R_PILL = R_FULL;

    // ---------------------------------------------------------------- 时长

    public static final int DUR_FAST = 160;
    public static final int DUR_MID = 260;
    public static final int DUR_SLOW = 400;

    // ---------------------------------------------------------------- 单位

    public static int dp(Context c, float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                c.getResources().getDisplayMetrics()));
    }

    public static float dpf(Context c, float v) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                c.getResources().getDisplayMetrics());
    }

    public static float sp(Context c, float v) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v,
                c.getResources().getDisplayMetrics());
    }

    public static Typeface font(int style) {
        return Typeface.create("sans-serif", style);
    }

    /** 数字统一等宽，避免进度与体积数字左右跳动。 */
    public static Typeface num(int style) {
        return Typeface.create("sans-serif", style);
    }

    public static Typeface mono() {
        return Typeface.MONOSPACE;
    }

    // ---------------------------------------------------------------- 工具

    public static boolean animationsEnabled(Context c) {
        try {
            float s = Settings.Global.getFloat(c.getContentResolver(),
                    Settings.Global.ANIMATOR_DURATION_SCALE, 1f);
            return s > 0.01f;
        } catch (Throwable t) {
            return true;
        }
    }

    public static int alpha(int color, float a) {
        int al = Math.round(255 * Math.max(0f, Math.min(1f, a)));
        return (al << 24) | (color & 0x00FFFFFF);
    }

    public static int mix(int a, int b, float t) {
        float k = Math.max(0f, Math.min(1f, t));
        int aa = (a >>> 24), ar = (a >> 16) & 0xFF, ag = (a >> 8) & 0xFF, ab = a & 0xFF;
        int ba = (b >>> 24), br = (b >> 16) & 0xFF, bg = (b >> 8) & 0xFF, bb = b & 0xFF;
        return (Math.round(aa + (ba - aa) * k) << 24)
                | (Math.round(ar + (br - ar) * k) << 16)
                | (Math.round(ag + (bg - ag) * k) << 8)
                | Math.round(ab + (bb - ab) * k);
    }

    public static GradientDrawable round(Context c, int color, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dpf(c, radiusDp));
        return d;
    }

    public static GradientDrawable strokeRound(Context c, int fill, int stroke, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dpf(c, radiusDp));
        d.setStroke(Math.max(1, dp(c, 1)), stroke);
        return d;
    }

    public static GradientDrawable accentGradient(Context c, int radiusDp) {
        GradientDrawable d = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{0xFF5B63F5, PRIMARY, 0xFF3F49D6});
        d.setCornerRadius(dpf(c, radiusDp));
        return d;
    }

    /** 依次淡入上浮，用于卡片入场。 */
    public static void fadeInUp(View v, int delay) {
        if (!animationsEnabled(v.getContext())) return;
        v.setAlpha(0f);
        v.setTranslationY(dpf(v.getContext(), 14));
        v.animate().alpha(1f).translationY(0f)
                .setStartDelay(delay)
                .setDuration(DUR_SLOW)
                .setInterpolator(Interp.spring()).start();
    }
}
