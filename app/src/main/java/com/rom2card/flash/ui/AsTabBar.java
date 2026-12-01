package com.rom2card.flash.ui;

import android.content.Context;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * iOS 标签栏：五个等分项，未选 #8E8E93、选中系统蓝，顶部一条发丝线。
 * 系统没有实时毛玻璃，这里用 96% 白 + 细线模拟官网原型的半透明底。
 */
public class AsTabBar extends FrameLayout {

    public interface OnTab {
        void onTab(int index);
    }

    private final int[] iconRes;
    private final ImageView[] icons;
    private final TextView[] labels;
    private final LinearLayout row;
    private int selected = 0;
    private OnTab listener;

    public AsTabBar(Context c, String[] texts, int[] iconRes) {
        super(c);
        setBackgroundColor(0xF7FFFFFF);

        row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, As.dp(c, 7), 0, 0);
        addView(row, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        this.iconRes = iconRes;
        icons = new ImageView[texts.length];
        labels = new TextView[texts.length];
        for (int i = 0; i < texts.length; i++) {
            final int at = i;
            LinearLayout item = new LinearLayout(c);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER_HORIZONTAL);
            item.setClickable(true);
            item.setFocusable(true);
            item.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (listener != null) listener.onTab(at);
                }
            });
            As.press(item, 0.93f);

            ImageView ic = new ImageView(c);
            ic.setImageDrawable(As.icon(c, iconRes[i], As.TAB_IDLE));
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                    As.dp(c, 25), As.dp(c, 25));
            item.addView(ic, ilp);

            TextView tv = new TextView(c);
            tv.setText(texts[i]);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
            tv.setTypeface(As.regular(c));
            tv.setTextColor(As.TAB_IDLE);
            tv.setIncludeFontPadding(false);
            tv.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            tlp.topMargin = As.dp(c, 3);
            item.addView(tv, tlp);

            row.addView(item, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.MATCH_PARENT, 1f));
            icons[i] = ic;
            labels[i] = tv;
        }

        View line = new View(c);
        line.setBackgroundColor(0x14000000);
        LayoutParams llp = new LayoutParams(LayoutParams.MATCH_PARENT, Math.max(1, As.dp(c, 0.5f)));
        llp.gravity = Gravity.TOP;
        addView(line, llp);

        setSelected(0, false);
    }

    public void setOnTab(OnTab l) {
        this.listener = l;
    }

    public int selected() {
        return selected;
    }

    public void setSelected(int index, boolean animate) {
        if (index < 0 || index >= icons.length) return;
        selected = index;
        for (int i = 0; i < icons.length; i++) {
            boolean on = i == index;
            int color = on ? As.BLUE : As.TAB_IDLE;
            icons[i].setImageDrawable(As.icon(getContext(), iconRes[i], color));
            labels[i].setTextColor(color);
            labels[i].setTypeface(on ? As.medium(getContext()) : As.regular(getContext()));
            if (animate) {
                icons[i].animate().cancel();
                icons[i].setScaleX(on ? 1.1f : 1f);
                icons[i].setScaleY(on ? 1.1f : 1f);
                icons[i].animate().scaleX(1f).scaleY(1f)
                        .setDuration(380).setInterpolator(As.SPRING).start();
            }
        }
    }
}
