package com.rom2card.flash.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.widget.LinearLayout;

/**
 * M3 卡片容器。
 *
 * <p>FILLED 用 surfaceContainerLow 的低色调面，ELEVATED 额外加一层 1dp 阴影，
 * OUTLINED 只有 1px outlineVariant 描边，TONAL 用 primaryContainer 强调，
 * ERROR 用 errorContainer 表警告。四种变体都不带玻璃与模糊，纯色块 + 大圆角。
 */
public class M3Card extends LinearLayout {

    public static final int FILLED = 0;
    public static final int ELEVATED = 1;
    public static final int OUTLINED = 2;
    public static final int TONAL = 3;
    public static final int TERTIARY = 4;
    public static final int ERROR = 5;

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private int variant = FILLED;
    private float radius;

    public M3Card(Context c) {
        super(c);
        setOrientation(VERTICAL);
        setWillNotDraw(false);
        radius = Ui.dpf(c, Ui.R_CARD);
        // 16dp 内容边距是 M3 卡片默认值
        int pad = Ui.dp(c, 16);
        setPadding(pad, pad, pad, pad);
        shadow.setColor(0x14000000);
        shadow.setStyle(Paint.Style.FILL);
    }

    public M3Card variant(int v) {
        this.variant = v;
        invalidate();
        return this;
    }

    public M3Card setRadius(float radiusDp) {
        this.radius = Ui.dpf(getContext(), radiusDp);
        invalidate();
        return this;
    }

    public int variantValue() {
        return variant;
    }

    private int bg() {
        switch (variant) {
            case ELEVATED:
                return Ui.SURFACE_LOWEST;
            case OUTLINED:
                return Ui.SURFACE_LOWEST;
            case TONAL:
                return Ui.PRIMARY_CONTAINER;
            case TERTIARY:
                return Ui.TERTIARY_CONTAINER;
            case ERROR:
                return Ui.ERROR_CONTAINER;
            default:
                return Ui.SURFACE_LOW;
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float inset = Ui.dpf(getContext(), 1.5f);
        r.set(inset, inset, getWidth() - inset, getHeight() - inset);

        if (variant == ELEVATED) {
            // 两层内缩阴影，模仿 1dp elevation，不触发软件层
            shadow.setColor(0x0F000000);
            canvas.drawRoundRect(r.left + 1f, r.top + Ui.dpf(getContext(), 3f),
                    r.right - 1f, r.bottom + Ui.dpf(getContext(), 2f), radius, radius, shadow);
            shadow.setColor(0x08000000);
            canvas.drawRoundRect(r.left + 1f, r.top + Ui.dpf(getContext(), 7f),
                    r.right - 1f, r.bottom + Ui.dpf(getContext(), 1f), radius, radius, shadow);
        }

        p.setStyle(Paint.Style.FILL);
        p.setColor(bg());
        canvas.drawRoundRect(r, radius, radius, p);

        if (variant == OUTLINED) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Ui.dpf(getContext(), 1f));
            p.setColor(Ui.OUTLINE_VARIANT);
            canvas.drawRoundRect(r, radius, radius, p);
        }
    }
}
