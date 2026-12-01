package com.rom2card.flash.ui;

import android.content.Context;
import android.graphics.Color;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.TextView;

/**
 * 胶囊按钮。三种形态：
 * <ul>
 *   <li>PRIMARY：苹果官网的蓝色主按钮，白字、26dp 全圆角</li>
 *   <li>WHITE：白底细边，用于「取消 / 后台运行」</li>
 *   <li>LINK：纯文字链接，用于「全选 / 清空」</li>
 * </ul>
 */
public class AsButton extends TextView {

    public static final int PRIMARY = 0;
    public static final int WHITE = 1;
    public static final int LINK = 2;

    private final int style;

    public AsButton(Context c, String label, int style) {
        super(c);
        this.style = style;
        setText(label);
        setGravity(Gravity.CENTER);
        setSingleLine(true);
        setEllipsize(android.text.TextUtils.TruncateAt.END);
        setIncludeFontPadding(false);
        setClickable(true);
        setFocusable(true);

        if (style == PRIMARY) {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f);
            setTypeface(As.medium(c));
            setTextColor(Color.WHITE);
            setBackground(As.fill(c, As.BLUE, 999));
            setElevation(As.dp(c, 5));
            setPadding(As.dp(c, 22), 0, As.dp(c, 22), 0);
            As.press(this, 0.978f);
        } else if (style == WHITE) {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
            setTypeface(As.medium(c));
            setTextColor(As.INK);
            setBackground(As.stroke(c, As.CARD, 0x14000000, 999));
            As.press(this, 0.97f);
        } else {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            setTypeface(As.medium(c));
            setTextColor(As.BLUE);
            setBackground(null);
            setPadding(As.dp(c, 6), As.dp(c, 6), As.dp(c, 6), As.dp(c, 6));
        }
    }

    @Override
    public void setEnabled(boolean enabled) {
        super.setEnabled(enabled);
        setAlpha(enabled ? 1f : 0.4f);
    }

    public int style() {
        return style;
    }
}
