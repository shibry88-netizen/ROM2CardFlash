package com.rom2card.flash.ui;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.text.method.ScrollingMovementMethod;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * M3 基础对话框：surfaceContainerHigh 面 + 28dp 圆角 + 右对齐文字按钮。
 *
 * <p>正文超过 360 字时自动限高可滚动，避免说明类长文把屏幕撑爆。
 */
public final class GlassDialog {

    private GlassDialog() {
    }

    public static Dialog build(Context c, String title, String msg,
                               String posText, final Runnable posRun,
                               String negText, final Runnable negRun) {
        final Dialog d = new Dialog(c);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);

        int pad = Ui.dp(c, 24);
        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(pad, pad, pad, Ui.dp(c, 16));
        GradientDrawable bgd = new GradientDrawable();
        bgd.setColor(Ui.SURFACE_HIGH);
        bgd.setCornerRadius(Ui.dpf(c, Ui.R_XL));
        card.setBackground(bgd);

        TextView t = new TextView(c);
        t.setText(title);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f);
        t.setTypeface(Ui.font(Typeface.BOLD));
        t.setTextColor(Ui.ON_SURFACE);
        t.setIncludeFontPadding(false);
        t.setLineSpacing(Ui.dpf(c, 2f), 1f);
        card.addView(t);

        TextView body = new TextView(c);
        body.setText(msg);
        body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        body.setTextColor(Ui.ON_SURFACE_VAR);
        body.setLineSpacing(Ui.dpf(c, 5f), 1f);
        body.setPadding(0, Ui.dp(c, 14), 0, 0);
        body.setMovementMethod(new ScrollingMovementMethod());
        body.setTextIsSelectable(true);

        if (msg != null && msg.length() > 360) {
            ScrollView sv = new ScrollView(c);
            sv.setVerticalScrollBarEnabled(false);
            sv.addView(body);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(c, 380));
            card.addView(sv, slp);
        } else {
            card.addView(body);
        }

        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.END);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = Ui.dp(c, 12);
        card.addView(row, rlp);

        if (negText != null && negText.length() > 0) {
            M3Button neg = new M3Button(c);
            neg.setVariant(M3Button.TEXT);
            neg.setText(negText);
            neg.setCorner(22);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(c, 44));
            lp.rightMargin = Ui.dp(c, 4);
            row.addView(neg, lp);
            neg.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    d.dismiss();
                    if (negRun != null) negRun.run();
                }
            });
        }

        if (posText != null && posText.length() > 0) {
            M3Button pos = new M3Button(c);
            pos.setVariant(M3Button.FILLED);
            pos.setText(posText);
            pos.setCorner(22);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(c, 44));
            row.addView(pos, lp);
            pos.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    d.dismiss();
                    if (posRun != null) posRun.run();
                }
            });
        }

        d.setContentView(card);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setDimAmount(0.34f);
            w.addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            int sw = c.getResources().getDisplayMetrics().widthPixels;
            int width = Math.min(sw - Ui.dp(c, 48), Ui.dp(c, 400));
            w.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        return d;
    }

    public static void showAnimated(Dialog d) {
        if (d == null) return;
        d.setOnShowListener(new android.content.DialogInterface.OnShowListener() {
            @Override
            public void onShow(final android.content.DialogInterface di) {
                Dialog dlg = (Dialog) di;
                if (dlg.getWindow() == null) return;
                final View v = dlg.getWindow().getDecorView();
                if (!Ui.animationsEnabled(v.getContext())) return;
                v.setAlpha(0f);
                v.setScaleX(0.92f);
                v.setScaleY(0.92f);
                v.animate().alpha(1f).scaleX(1f).scaleY(1f)
                        .setDuration(280)
                        .setInterpolator(Interp.expressive()).start();
            }
        });
        d.show();
    }
}
