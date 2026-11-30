package com.rom2card.flash.ui;

import android.content.Context;

/**
 * M3 按钮。三种常用形态：
 * <ul>
 *   <li>{@link #primary} —— 实心主色，页面上的唯一主操作</li>
 *   <li>{@link #tonal} —— 次级强调，用于「换个来源」这类平级操作</li>
 *   <li>{@link #ghost} —— 描边，用于可选、辅助操作</li>
 * </ul>
 */
public class GlassButton extends M3Button {

    public GlassButton(Context c) {
        super(c);
    }

    public static GlassButton primary(Context c, CharSequence label) {
        GlassButton b = new GlassButton(c);
        b.setVariant(FILLED);
        b.setText(label);
        return b;
    }

    public static GlassButton tonal(Context c, CharSequence label) {
        GlassButton b = new GlassButton(c);
        b.setVariant(TONAL);
        b.setText(label);
        return b;
    }

    public static GlassButton ghost(Context c, CharSequence label) {
        GlassButton b = new GlassButton(c);
        b.setVariant(OUTLINED);
        b.setText(label);
        return b;
    }

    public static GlassButton text(Context c, CharSequence label) {
        GlassButton b = new GlassButton(c);
        b.setVariant(TEXT);
        b.setText(label);
        return b;
    }

    public GlassButton danger() {
        setVariant(DANGER);
        return this;
    }
}
