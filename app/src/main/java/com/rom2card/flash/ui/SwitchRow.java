package com.rom2card.flash.ui;

import android.content.Context;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * M3 设置行：左标题 + 说明，右侧开关，整行可点。
 * 危险项用 error 色标题，配合 errorContainer 卡片。
 */
public class SwitchRow extends LinearLayout {

    public interface OnCheckedChange {
        void onChanged(boolean checked);
    }

    private final TextView title;
    private final TextView desc;
    private final M3Switch toggle;
    private OnCheckedChange listener;

    public SwitchRow(Context c, String t, String d, boolean init) {
        super(c);
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setPadding(0, Ui.dp(c, 12), 0, Ui.dp(c, 12));
        setClickable(true);

        LinearLayout col = new LinearLayout(c);
        col.setOrientation(VERTICAL);
        addView(col, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

        title = new TextView(c);
        title.setText(t);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        title.setTypeface(Ui.font(Typeface.NORMAL));
        title.setTextColor(Ui.ON_SURFACE);
        title.setIncludeFontPadding(false);
        col.addView(title);

        desc = new TextView(c);
        desc.setText(d);
        desc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        desc.setTextColor(Ui.ON_SURFACE_VAR);
        desc.setLineSpacing(Ui.dpf(c, 2f), 1f);
        desc.setPadding(0, Ui.dp(c, 3), Ui.dp(c, 8), 0);
        col.addView(desc);

        toggle = new M3Switch(c);
        toggle.setChecked(init, false);
        addView(toggle, new LayoutParams(Ui.dp(c, 52), Ui.dp(c, 32)));

        OnClickListener tap = new OnClickListener() {
            @Override
            public void onClick(View v) {
                toggle.toggle();
                if (listener != null) listener.onChanged(toggle.isChecked());
            }
        };
        toggle.setOnClickListener(tap);
        setOnClickListener(tap);
    }

    public boolean isChecked() {
        return toggle.isChecked();
    }

    public void setChecked(boolean v) {
        toggle.setChecked(v, false);
    }

    public void setDanger(boolean danger) {
        title.setTextColor(danger ? Ui.ERROR : Ui.ON_SURFACE);
    }

    public void setDesc(String d) {
        if (TextUtils.isEmpty(d)) {
            desc.setVisibility(GONE);
        } else {
            desc.setVisibility(VISIBLE);
            desc.setText(d);
        }
    }

    public void setOnChecked(OnCheckedChange l) {
        listener = l;
    }
}
