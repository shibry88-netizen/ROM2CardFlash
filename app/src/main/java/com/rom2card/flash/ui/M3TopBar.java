package com.rom2card.flash.ui;

import android.content.Context;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * M3 Large Top App Bar：大标题 + 副标题。
 *
 * <p>页面往上滚时标题缩小、副标题淡出（用 transform 而不是改字号，避免每帧重排）。
 * 内容滚动到 110dp 时动作完成，之后保持紧凑态。
 */
public class M3TopBar extends LinearLayout {

    private final TextView title;
    private final TextView sub;
    private final LinearLayout actions;
    private ScrollView bound;
    private float lastT = -1f;

    public M3TopBar(Context c, String t, String s, int padTop) {
        super(c);
        setOrientation(HORIZONTAL);
        setGravity(Gravity.BOTTOM);
        setPadding(Ui.dp(c, 20), padTop, Ui.dp(c, 16), Ui.dp(c, 8));

        LinearLayout col = new LinearLayout(c);
        col.setOrientation(VERTICAL);
        addView(col, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

        title = new TextView(c);
        title.setText(t);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f);
        title.setTypeface(Ui.font(Typeface.BOLD));
        title.setTextColor(Ui.ON_SURFACE);
        title.setIncludeFontPadding(false);
        title.setLetterSpacing(-0.01f);
        col.addView(title);

        sub = new TextView(c);
        sub.setText(s);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        sub.setTextColor(Ui.ON_SURFACE_VAR);
        sub.setPadding(0, Ui.dp(c, 4), 0, 0);
        col.addView(sub);

        actions = new LinearLayout(c);
        actions.setOrientation(HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        addView(actions, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));

        title.post(new Runnable() {
            @Override
            public void run() {
                title.setPivotX(0f);
                title.setPivotY(title.getHeight() / 2f);
            }
        });
    }

    public void addAction(int iconRes, View.OnClickListener l) {
        android.widget.ImageButton b = new android.widget.ImageButton(getContext());
        b.setImageResource(iconRes);
        b.setBackground(Ui.round(getContext(), Ui.SURFACE_HIGH, Ui.R_FULL));
        b.setColorFilter(Ui.ON_SURFACE_VAR);
        b.setPadding(Ui.dp(getContext(), 10), Ui.dp(getContext(), 10),
                Ui.dp(getContext(), 10), Ui.dp(getContext(), 10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                Ui.dp(getContext(), 44), Ui.dp(getContext(), 44));
        lp.leftMargin = Ui.dp(getContext(), 8);
        actions.addView(b, lp);
        b.setOnClickListener(l);
    }

    public void bind(final ScrollView sv) {
        if (bound != null) bound.setOnScrollChangeListener(null);
        bound = sv;
        if (sv == null) return;
        sv.setOnScrollChangeListener(new View.OnScrollChangeListener() {
            @Override
            public void onScrollChange(View v, int x, int y, int ox, int oy) {
                apply(y);
            }
        });
        apply(sv.getScrollY());
    }

    private void apply(int y) {
        float range = Ui.dpf(getContext(), 110f);
        float t = Math.max(0f, Math.min(1f, y / range));
        if (Math.abs(t - lastT) < 0.008f) return;
        lastT = t;

        float scale = 1f - 0.2f * t;
        title.setScaleX(scale);
        title.setScaleY(scale);
        title.setTranslationY(-Ui.dpf(getContext(), 4f) * t);

        sub.setAlpha(Math.max(0f, 1f - t * 1.8f));
        sub.setTranslationY(-Ui.dpf(getContext(), 6f) * t);
    }

    public void setSubtitle(String s) {
        if (sub != null) sub.setText(s);
    }
}
