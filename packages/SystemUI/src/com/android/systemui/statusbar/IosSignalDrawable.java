package com.android.systemui.statusbar;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;

/** One view owns both rows. Subscription changes never leak into another view. */
public class IosSignalDrawable extends Drawable {
    private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float density;
    private int color = Color.WHITE, alpha = 255, second = -1;

    public IosSignalDrawable(Context context) {
        density = context.getResources().getDisplayMetrics().density;
    }

    public static int decodeBars(int packed) {
        int bins = (packed >> 8) & 255;
        int level = packed & 255;
        return Math.min(4, bins > 5 ? Math.round(level * 4f / (bins - 1)) : level);
    }

    public void setSecondStrength(int strength) {
        second = strength < 0 ? -1 : decodeBars(strength);
        invalidateSelf();
    }

    @Override protected boolean onLevelChange(int level) { invalidateSelf(); return true; }
    @Override public void setTintList(ColorStateList tint) {
        color = tint == null ? Color.WHITE : tint.getDefaultColor();
        invalidateSelf();
    }
    @Override public void setAlpha(int value) { alpha = value; invalidateSelf(); }
    @Override public void setColorFilter(ColorFilter filter) { ink.setColorFilter(filter); invalidateSelf(); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    @Override public int getIntrinsicWidth() { return Math.round(21 * density); }
    @Override public int getIntrinsicHeight() { return Math.round(14 * density); }

    @Override public void draw(Canvas canvas) {
        Rect b = getBounds();
        float scale = Math.min(b.width() / 21f, b.height() / 14f);
        canvas.save();
        canvas.translate(b.exactCenterX() - 10.5f * scale, b.exactCenterY() - 7f * scale);
        canvas.scale(scale, scale);
        int full = Color.alpha(color) * alpha / 255;
        int bars = decodeBars(getLevel());
        ink.setColor(color);
        for (int i = 0; i < 4; i++) {
            float x = 0.45f + i * 5.55f;
            float base = second < 0 ? 13.45f : 8.55f;
            ink.setAlpha(i < bars ? full : full / 5);
            canvas.drawRoundRect(x, base - 4f - i * (second < 0 ? 2.92f : 1.35f),
                    x + 3.45f, base, 1.1f, 1.1f, ink);
            if (second >= 0) {
                ink.setAlpha(i < second ? full : full / 5);
                canvas.drawRoundRect(x, 10.05f, x + 3.45f, 13.55f, 1, 1, ink);
            }
        }
        canvas.restore();
    }
}
