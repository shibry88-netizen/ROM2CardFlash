package com.rom2card.flash.ui;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

/**
 * 滚动后出现的小标题条：36dp 内容高度 + 状态栏，17sp 居中标题、底部发丝线。
 * 未滚动时整体透明，不抢首页大标题的视线。
 */
public class AsNavBar extends FrameLayout {

    private final TextView title;
    private final View line;

    public AsNavBar(Context c, int statusHeight) {
        super(c);
        setBackgroundColor(0xFFFBFBFD);

        title = As.text(c, "", 17f, As.INK, true);
        title.setGravity(Gravity.CENTER);
        LayoutParams tlp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        tlp.gravity = Gravity.BOTTOM;
        tlp.bottomMargin = As.dp(c, 11);
        addView(title, tlp);

        line = new View(c);
        line.setBackgroundColor(0x14000000);
        LayoutParams llp = new LayoutParams(LayoutParams.MATCH_PARENT, Math.max(1, As.dp(c, 0.5f)));
        llp.gravity = Gravity.BOTTOM;
        addView(line, llp);

        setAlpha(0f);
        setVisibility(INVISIBLE);
        setClickable(false);
        setFocusable(false);
    }

    public void setTitle(String t) {
        title.setText(t);
    }

    /** t: 0=完全透明，1=完全显示。 */
    public void setFade(float t) {
        t = As.clamp(t, 0f, 1f);
        setAlpha(t);
        setVisibility(t <= 0.01f ? INVISIBLE : VISIBLE);
        title.setTranslationY((1f - t) * As.dp(getContext(), 5));
    }
}
