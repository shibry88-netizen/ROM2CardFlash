package com.rom2card.flash.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.view.View;

/**
 * M3 背景：surface 打底，顶部一层 primaryContainer 的色调渐变，
 * 右上角一团极淡的 tertiary 光晕。静态、不耗电。
 */
public class M3Backdrop extends View {

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private LinearGradient top;
    private RadialGradient corner;
    private int w, h;

    public M3Backdrop(Context c) {
        super(c);
        setLayerType(LAYER_TYPE_HARDWARE, null);
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        this.w = w;
        this.h = h;
        top = new LinearGradient(0f, 0f, 0f, h * 0.42f,
                new int[]{0xFFF2EFFF, 0xFFF8F5FF, Ui.SURFACE},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
        corner = new RadialGradient(w * 0.88f, -h * 0.02f, Math.max(w * 0.75f, h * 0.35f),
                new int[]{0x269CF1F6, 0x0D9CF1F6, 0x009CF1F6},
                new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        canvas.drawColor(Ui.SURFACE);
        if (top != null) {
            p.setShader(top);
            canvas.drawRect(0f, 0f, w, h * 0.42f, p);
        }
        if (corner != null) {
            p.setShader(corner);
            canvas.drawRect(0f, 0f, w, h * 0.5f, p);
        }
        p.setShader(null);
    }
}
