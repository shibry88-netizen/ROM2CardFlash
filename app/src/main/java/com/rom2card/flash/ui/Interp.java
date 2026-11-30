package com.rom2card.flash.ui;

import android.view.animation.Interpolator;
import android.view.animation.PathInterpolator;

/**
 * M3 Expressive 动效曲线。
 *
 * <p>Expressive 把动效拆成两族：<b>spatial</b>（位移、缩放这类空间变化，允许过冲，
 * 400ms 以内完成）与 <b>effects</b>（颜色、透明度这类属性变化，柔和收尾，不抢注意力）。
 * 两者都用 cubic-bezier 近似 Material 的 spring token。
 */
public final class Interp {

    private static Interpolator spring;
    private static Interpolator expressive;
    private static Interpolator standard;
    private static Interpolator easeOut;
    private static Interpolator easeInOut;
    private static Interpolator linear;

    private Interp() {
    }

    /** spatial 默认：快起、轻收，用于页面与卡片。 */
    public static Interpolator spring() {
        if (spring == null) spring = new PathInterpolator(0.2f, 0f, 0f, 1f);
        return spring;
    }

    /** spatial 强调：末端过冲约 4%，用于选中块、开关滑块。 */
    public static Interpolator expressive() {
        if (expressive == null) expressive = new PathInterpolator(0.34f, 1.42f, 0.44f, 1f);
        return expressive;
    }

    /** effects：无过冲，用于淡入淡出与颜色。 */
    public static Interpolator standard() {
        if (standard == null) standard = new PathInterpolator(0.2f, 0f, 0.2f, 1f);
        return standard;
    }

    public static Interpolator easeOut() {
        if (easeOut == null) easeOut = new PathInterpolator(0.05f, 0.7f, 0.1f, 1f);
        return easeOut;
    }

    public static Interpolator easeInOut() {
        if (easeInOut == null) easeInOut = new PathInterpolator(0.4f, 0f, 0.2f, 1f);
        return easeInOut;
    }

    public static Interpolator linear() {
        if (linear == null) linear = new PathInterpolator(0f, 0f, 1f, 1f);
        return linear;
    }
}
