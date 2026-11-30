package com.rom2card.flash.ui;

import android.content.Context;

/**
 * M3 卡片：默认 surfaceContainerLow 的填充面 + 16dp 圆角 + 16dp 内边距。
 * 需要更强对比时用 {@link #variant(int)} 切到 TONAL / OUTLINED / ELEVATED。
 */
public class GlassCard extends M3Card {

    public GlassCard(Context c) {
        super(c);
    }

    /** 兼容旧调用：设置圆角（dp）。 */
    public GlassCard setCardRadius(int dp) {
        setRadius(dp);
        return this;
    }

    /** 兼容旧调用：内容边距。 */
    public GlassCard setContentPadding(int l, int t, int r, int b) {
        setPadding(l, t, r, b);
        return this;
    }

    public GlassCard style(int v) {
        variant(v);
        return this;
    }
}
