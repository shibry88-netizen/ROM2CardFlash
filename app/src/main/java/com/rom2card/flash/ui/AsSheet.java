package com.rom2card.flash.ui;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * 两种弹层：
 * <ul>
 *   <li>{@link #alert} —— 居中卡片，iOS 的「标题 + 说明 + 竖排按钮」</li>
 *   <li>{@link #sheet} —— 底部操作表，用于选包、清空、删除这类需要先选再执行的场景</li>
 * </ul>
 * 弹层只负责外观与动效，业务回调由调用方传入。
 */
public final class AsSheet {

    public interface Run {
        void run();
    }

    /** 只有内容超高时才滚动的容器，短文本仍然按内容高度显示。 */
    private static final class MaxScroll extends ScrollView {
        final int maxHeight;

        MaxScroll(Activity a, int maxHeight) {
            super(a);
            this.maxHeight = maxHeight;
            setVerticalScrollBarEnabled(false);
            setOverScrollMode(OVER_SCROLL_NEVER);
        }

        @Override
        protected void onMeasure(int widthSpec, int heightSpec) {
            super.onMeasure(widthSpec, heightSpec);
            if (getMeasuredHeight() > maxHeight) {
                setMeasuredDimension(getMeasuredWidth(), maxHeight);
            }
        }
    }

    private AsSheet() {}

    public static Dialog alert(Activity a, String title, String message,
                               String[] buttons, Run[] runs, boolean[] destructive) {
        final Dialog d = new Dialog(a);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(As.fill(a, 0xFFFBFBFD, 14));

        TextView t = As.text(a, title, 17f, As.INK, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(As.dp(a, 18), As.dp(a, 20), As.dp(a, 18), 0);
        card.addView(t);

        if (!TextUtils.isEmpty(message)) {
            boolean longText = message.length() > 140 || message.indexOf('\n') >= 0;
            TextView m = As.text(a, message, 13f, As.INK2, false);
            m.setGravity(longText ? Gravity.START : Gravity.CENTER);
            m.setLineSpacing(As.dp(a, 4), 1f);
            m.setPadding(As.dp(a, 18), As.dp(a, 9), As.dp(a, 18), As.dp(a, 18));
            if (longText) {
                MaxScroll sc = new MaxScroll(a,
                        (int) (a.getResources().getDisplayMetrics().heightPixels * 0.52f));
                // 底部留一点空，最后一行被裁掉时不会贴着按钮的分隔线
                sc.setPadding(0, 0, 0, As.dp(a, 8));
                sc.addView(m);
                card.addView(sc, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            } else {
                card.addView(m);
            }
        } else {
            t.setPadding(As.dp(a, 18), As.dp(a, 22), As.dp(a, 18), As.dp(a, 22));
        }

        for (int i = 0; i < buttons.length; i++) {
            final Run run = runs != null && i < runs.length ? runs[i] : null;
            TextView b = new TextView(a);
            b.setText(buttons[i]);
            b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f);
            b.setTypeface((destructive != null && i < destructive.length && destructive[i])
                    ? As.medium(a) : As.regular(a));
            b.setTextColor((destructive != null && i < destructive.length && destructive[i])
                    ? As.RED : As.BLUE);
            b.setGravity(Gravity.CENTER);
            b.setIncludeFontPadding(false);
            b.setClickable(true);
            b.setBackgroundColor(Color.TRANSPARENT);
            b.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    d.dismiss();
                    if (run != null) run.run();
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, As.dp(a, 45));
            b.setLayoutParams(lp);
            View line = new View(a);
            line.setBackgroundColor(0x1A000000);
            card.addView(line, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, As.dp(a, 0.5f))));
            card.addView(b);
        }

        d.setContentView(card);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.setDimAmount(0.28f);
            w.setGravity(Gravity.CENTER);
            w.setLayout(Math.min(As.dp(a, 300), (int) (As.screenWidth(a) * 0.82f)),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        d.show();
        if (w != null) {
            w.setLayout(Math.min(As.dp(a, 300), (int) (As.screenWidth(a) * 0.82f)),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        card.setScaleX(1.06f);
        card.setScaleY(1.06f);
        card.setAlpha(0f);
        card.animate().scaleX(1f).scaleY(1f).alpha(1f)
                .setDuration(340).setInterpolator(As.EASE).start();
        return d;
    }


    /** 长文档弹层：标题 + 可滚动正文 + 一个「知道了」。用于使用说明。 */
    public static Dialog doc(Activity a, String title, String message) {
        final Dialog d = new Dialog(a);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(As.fill(a, 0xFFFBFBFD, 14));

        TextView t = As.text(a, title, 17f, As.INK, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(As.dp(a, 18), As.dp(a, 18), As.dp(a, 18), As.dp(a, 10));
        card.addView(t);

        ScrollView sc = new ScrollView(a);
        sc.setVerticalScrollBarEnabled(false);
        TextView m = As.text(a, message, 13f, As.INK2, false);
        m.setLineSpacing(As.dp(a, 4), 1f);
        m.setPadding(As.dp(a, 18), 0, As.dp(a, 18), As.dp(a, 14));
        sc.addView(m);
        int maxH = Math.min(As.dp(a, 420),
                (int) (a.getResources().getDisplayMetrics().heightPixels * 0.58f));
        card.addView(sc, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, maxH));

        View line = new View(a);
        line.setBackgroundColor(0x1A000000);
        card.addView(line, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, As.dp(a, 0.5f))));

        TextView ok = new TextView(a);
        ok.setText("知道了");
        ok.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f);
        ok.setTypeface(As.medium(a));
        ok.setTextColor(As.BLUE);
        ok.setGravity(Gravity.CENTER);
        ok.setIncludeFontPadding(false);
        ok.setClickable(true);
        ok.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                d.dismiss();
            }
        });
        card.addView(ok, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, As.dp(a, 45)));

        d.setContentView(card);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.setDimAmount(0.28f);
            w.setGravity(Gravity.CENTER);
        }
        d.show();
        if (w != null) {
            w.setLayout(Math.min(As.dp(a, 330), (int) (As.screenWidth(a) * 0.88f)),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        card.setScaleX(1.04f);
        card.setScaleY(1.04f);
        card.setAlpha(0f);
        card.animate().scaleX(1f).scaleY(1f).alpha(1f)
                .setDuration(340).setInterpolator(As.EASE).start();
        return d;
    }

    public static Dialog sheet(Activity a, String title, String[] items,
                               Run[] runs, boolean[] destructive) {
        final Dialog d = new Dialog(a);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout wrap = new LinearLayout(a);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(As.dp(a, 10), 0, As.dp(a, 10), As.dp(a, 10));

        final LinearLayout sheet = new LinearLayout(a);
        sheet.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFFF2F2F5);
        float r = As.dpf(a, 20);
        bg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        sheet.setBackground(bg);
        sheet.setPadding(As.dp(a, 12), As.dp(a, 12), As.dp(a, 12), As.dp(a, 14));
        wrap.addView(sheet, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        if (!TextUtils.isEmpty(title)) {
            TextView t = As.text(a, title, 13f, As.INK3, false);
            t.setGravity(Gravity.CENTER);
            t.setLineSpacing(As.dp(a, 3), 1f);
            t.setPadding(As.dp(a, 10), As.dp(a, 10), As.dp(a, 10), As.dp(a, 6));
            sheet.addView(t);
        }

        for (int i = 0; i < items.length; i++) {
            final Run run = runs != null && i < runs.length ? runs[i] : null;
            boolean red = destructive != null && i < destructive.length && destructive[i];
            TextView b = new TextView(a);
            b.setText(items[i]);
            b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f);
            b.setTypeface(As.regular(a));
            b.setTextColor(red ? As.RED : As.INK);
            b.setGravity(Gravity.CENTER);
            b.setIncludeFontPadding(false);
            b.setClickable(true);
            b.setBackground(As.stroke(a, Color.WHITE, 0x0A000000, 14));
            b.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    d.dismiss();
                    if (run != null) run.run();
                }
            });
            As.press(b, 0.985f);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, As.dp(a, 52));
            lp.topMargin = As.dp(a, 8);
            sheet.addView(b, lp);
        }

        TextView cancel = new TextView(a);
        cancel.setText("取消");
        cancel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f);
        cancel.setTypeface(As.medium(a));
        cancel.setTextColor(As.INK);
        cancel.setGravity(Gravity.CENTER);
        cancel.setIncludeFontPadding(false);
        cancel.setBackground(As.stroke(a, Color.WHITE, 0x0A000000, 14));
        cancel.setClickable(true);
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                d.dismiss();
            }
        });
        As.press(cancel, 0.985f);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, As.dp(a, 52));
        clp.topMargin = As.dp(a, 8);
        sheet.addView(cancel, clp);

        d.setContentView(wrap);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.setDimAmount(0.26f);
            w.setGravity(Gravity.BOTTOM);
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        d.show();
        sheet.setTranslationY(As.dp(a, 60));
        sheet.setAlpha(0f);
        sheet.animate().translationY(0f).alpha(1f)
                .setDuration(420).setInterpolator(As.EASE).start();
        return d;
    }
}
