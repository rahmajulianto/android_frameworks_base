package com.android.systemui.qs.ios;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

/**
 * Film and hairline of a glass surface whose blur comes from {@link IosWindowGlass}. Without blur
 * the film is opaque.
 */
public final class IosGlassCard extends Drawable {
    /** Readable with dark or light text over anything. */
    public static final int FILM_LIGHT = 0xCCF4F4F8;
    public static final int FILM_DARK = 0xC21C1C20;
    /** For light content on a backdrop that is dimmed already. */
    public static final int FILM_ON_DIM = 0x3A101014;
    /** For dark text on a surface that has to glow in front of a dimmed backdrop. */
    public static final int FILM_BRIGHT = 0x78FFFFFF;

    private final Paint mFilm = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mRim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF mRect = new RectF();
    private final float mCorner;
    private final int mFilmAlpha;

    public IosGlassCard(Context context, float cornerDp, int film) {
        float density = context.getResources().getDisplayMetrics().density;
        mCorner = cornerDp * density;
        if (!IosWindowGlass.isSupported(context)) {
            film = film == FILM_ON_DIM ? 0xFF3A3A3E
                    : film == FILM_BRIGHT ? 0xFFB4C4D4 : film | 0xFF000000;
        }
        mFilm.setColor(film);
        mFilmAlpha = Color.alpha(film);
        mRim.setStyle(Paint.Style.STROKE);
        mRim.setStrokeWidth(Math.max(1f, 0.78f * density));
    }

    float getCorner() { return mCorner; }

    @Override
    protected void onBoundsChange(Rect bounds) {
        mRect.set(bounds);
        // Light catches the top left and bottom right edge, like on the notification cards.
        mRim.setShader(new LinearGradient(bounds.left, bounds.top, bounds.right, bounds.bottom,
                new int[] {0x8CFFFFFF, 0x2EFFFFFF, 0x2EFFFFFF, 0x73FFFFFF},
                new float[] {0f, 0.36f, 0.72f, 1f}, Shader.TileMode.CLAMP));
    }

    @Override
    public void draw(Canvas canvas) {
        float corner = Math.min(mCorner, Math.min(mRect.width(), mRect.height()) / 2f);
        canvas.drawRoundRect(mRect, corner, corner, mFilm);
        float half = mRim.getStrokeWidth() / 2f;
        canvas.drawRoundRect(mRect.left + half, mRect.top + half, mRect.right - half,
                mRect.bottom - half, corner - half, corner - half, mRim);
    }

    @Override
    public void setAlpha(int alpha) {
        mFilm.setAlpha(mFilmAlpha * alpha / 255);
        mRim.setAlpha(alpha);
        invalidateSelf();
    }

    @Override
    public void setColorFilter(ColorFilter filter) {
        mFilm.setColorFilter(filter);
        invalidateSelf();
    }

    @Override
    public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
