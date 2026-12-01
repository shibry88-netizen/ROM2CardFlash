package com.rom2card.flash.ui;

import android.app.Activity;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

/**
 * 深色胶囊提示，浮在标签栏上方。比系统 Toast 更贴近这套界面，也不受通知权限影响。
 */
public final class AsToast {

    private static TextView current;
    private static final Handler UI = new Handler(Looper.getMainLooper());

    private AsToast() {}

    public static void show(final Activity a, String message) {
        if (a == null || a.isFinishing() || message == null) return;
        final ViewGroup root = a.findViewById(android.R.id.content);
        if (root == null) return;

        if (current != null && current.getParent() instanceof ViewGroup) {
            ((ViewGroup) current.getParent()).removeView(current);
            current = null;
        }

        final TextView t = new TextView(a);
        t.setText(message);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        t.setTypeface(As.medium(a));
        t.setTextColor(Color.WHITE);
        t.setIncludeFontPadding(false);
        t.setPadding(As.dp(a, 18), As.dp(a, 11), As.dp(a, 18), As.dp(a, 11));
        t.setBackground(As.fill(a, 0xEB1D1D1F, 100));
        t.setElevation(As.dp(a, 8));
        t.setGravity(Gravity.CENTER);

        int bottom = As.dp(a, 56) + As.dp(a, 14);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        lp.bottomMargin = bottom;
        root.addView(t, lp);
        current = t;

        t.setAlpha(0f);
        t.setTranslationY(As.dp(a, 14));
        t.animate().alpha(1f).translationY(0f)
                .setDuration(300).setInterpolator(As.EASE).start();

        UI.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (t.getParent() == null) return;
                t.animate().alpha(0f).translationY(As.dp(a, 8))
                        .setDuration(260).setInterpolator(As.EASE)
                        .withEndAction(new Runnable() {
                            @Override
                            public void run() {
                                if (t.getParent() instanceof ViewGroup) {
                                    ((ViewGroup) t.getParent()).removeView(t);
                                }
                                if (current == t) current = null;
                            }
                        }).start();
            }
        }, 1900);
    }
}
