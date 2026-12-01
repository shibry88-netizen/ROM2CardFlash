package com.rom2card.flash.ui;

import android.content.Context;
import android.widget.LinearLayout;

/**
 * 苹果式的白卡：20dp 圆角、0.5dp 发丝边、极浅投影，内容纵向排列。
 * 不用 Material 的 tonal 色阶，卡片本身永远是白的。
 */
public class AsCard extends LinearLayout {

    public AsCard(Context c) {
        this(c, 20);
    }

    public AsCard(Context c, float radius) {
        super(c);
        setOrientation(VERTICAL);
        setBackground(As.stroke(c, As.CARD, As.HAIRLINE, radius));
        setElevation(As.dp(c, 2));
    }

    public AsCard padding(int l, int t, int r, int b) {
        setPadding(As.dp(getContext(), l), As.dp(getContext(), t),
                As.dp(getContext(), r), As.dp(getContext(), b));
        return this;
    }
}
