package com.android.systemui.qs.ios;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;

import androidx.dynamicanimation.animation.FloatValueHolder;
import androidx.dynamicanimation.animation.SpringAnimation;
import androidx.dynamicanimation.animation.SpringForce;

import java.lang.ref.WeakReference;

public class IosLiquidGlassDrawable extends Drawable {
    public static final int MODE_LIVE_SCREEN = 0;
    public static final int MODE_WALLPAPER = 1;

    private final IosLiquidGlassEngine mEngine;
    private final LumaGlassConfig mConfig;
    private final float mDensity;
    private final int mMode;
    private final float mCornerDp;
    private final boolean mCircular;
    private final Handler mUiHandler = new Handler(Looper.getMainLooper());

    private final Paint mSamplePaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Matrix mHighlightPosition = new Matrix();
    private final Paint mTouchLight = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mTintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mSheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mRimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix mShaderMatrix = new Matrix();
    private final RectF mRect = new RectF();
    private final RectF mStrokeRect = new RectF();
    private final Path mClipPath = new Path();
    private final int[] mLoc = new int[2];

    private static final long TILE_FADE_MS = 140L;
    /** Film when nothing is known about the backdrop; readable over black and over white. */
    private static final float FILM_UNKNOWN = 0.67f;

    private final float[] mLum = new float[3];
    private boolean mLumKnown;
    private boolean mCardLight;
    private boolean mTileShown;
    private long mTileShownAt;

    private WeakReference<View> mHostRef;
    private String mSurfaceKey;
    private float mFrostOverride = -1f;
    private float mBendOverride = -1f;
    private int mTintColor;
    private boolean mSolidActive = false;
    private float mLightLevel;
    private SpringAnimation mLightSpring;
    private int mAlpha = 255;

    private Bitmap mSource;
    private BitmapShader mLocalShader;
    private boolean mLastLightStyle = false;
    private int mLastGen = -1;
    private int mLastLocX = Integer.MIN_VALUE;
    private int mLastLocY = Integer.MIN_VALUE;

    private Bitmap mGlasmioTile;
    private int mTileGen = -1;
    private int mTileCfgGen = -1;
    private int mTileLocX = Integer.MIN_VALUE;
    private int mTileLocY = Integer.MIN_VALUE;
    private int mTileW = -1;
    private int mTileH = -1;
    private boolean mTileDark = true;
    private boolean mBakePending = false;
    private long mLastMoveUptime = 0L;
    private final Runnable mSettleBake = () -> {
        View host = mHostRef != null ? mHostRef.get() : null;
        if (host != null && host.isAttachedToWindow()) {
            host.invalidate();
        } else {
            invalidateSelf();
        }
    };

    public IosLiquidGlassDrawable(Context ctx, int mode, float cornerDp, boolean circular, int tintColor) {
        mEngine = IosLiquidGlassEngine.get(ctx);
        mConfig = mEngine.getConfig();
        mDensity = ctx.getResources().getDisplayMetrics().density;
        mMode = mode;
        mSurfaceKey = (mode == MODE_WALLPAPER) ? "notifications" : "controls";
        mEngine.trackCard(this, mode == MODE_WALLPAPER);
        mCornerDp = cornerDp;
        mCircular = circular;
        mTintColor = tintColor;

        mTintPaint.setStyle(Paint.Style.FILL);
        mSheenPaint.setStyle(Paint.Style.FILL);
        mRimPaint.setStyle(Paint.Style.STROKE);
        mRimPaint.setStrokeWidth(Math.max(1f, 0.78f * mDensity));
    }

    public IosLiquidGlassDrawable setSurfaceKey(String key) {
        mSurfaceKey = key;
        return this;
    }

    public IosLiquidGlassDrawable setOpticalOverrides(float frost, float bend) {
        mFrostOverride = frost;
        mBendOverride = bend;
        mTileCfgGen = -1;
        return this;
    }

    void invalidateShownHost() {
        View host = mHostRef == null ? null : mHostRef.get();
        if (host != null && host.isShown()) host.invalidate();
    }

    void refreshSource() {
        releaseSample();
        View host = mHostRef == null ? null : mHostRef.get();
        if (host != null) host.invalidate();
    }

    public void releaseSample() {
        mSource = null;
        mLocalShader = null;
        mSamplePaint.setShader(null);
        mLastGen = -1;
        mTileGen = -1;
        mTileCfgGen = -1;
        mTileShown = false;
        mBakePending = false;
        mUiHandler.removeCallbacks(mSettleBake);
    }

    void clearPendingBake() {
        mBakePending = false;
    }

    void onGlasmioTileReady(Bitmap bmp, int backdropGen, int cfgGen,
            int locX, int locY, int w, int h, boolean dark) {
        mBakePending = false;
        if (bmp == null || bmp.isRecycled()) return;
        mGlasmioTile = bmp;
        mTileGen = backdropGen;
        mTileCfgGen = cfgGen;
        mTileLocX = locX;
        mTileLocY = locY;
        mTileW = w;
        mTileH = h;
        mTileDark = dark;
        View host = mHostRef != null ? mHostRef.get() : null;
        if (host != null && host.isAttachedToWindow()) {
            host.invalidate();
        } else {
            invalidateSelf();
        }
    }

    public void attachHost(View host) {
        mHostRef = host != null ? new WeakReference<>(host) : null;
    }

    private boolean isNotificationCard() {
        return mMode == MODE_WALLPAPER && !mCircular && "notifications".equals(mSurfaceKey);
    }

    /**
     * Rows are inflated with a night configuration, so their text is light in both themes. The
     * film is only as strong as that text needs on the wallpaper or app behind this card.
     */
    private void drawNotificationContrast(Canvas canvas, float radius) {
        if (mCircular || !"notifications".equals(mSurfaceKey)) return;
        if (!mEngine.isSystemDarkMode()) {
            drawLightFilm(canvas, radius);
            return;
        }
        float film = FILM_UNKNOWN;
        if (mLumKnown) {
            // The worst spot counts most, but one small highlight must not grey out a card.
            float lum = mLum[1] * 0.65f + mLum[2] * 0.35f;
            float back = IosLiquidGlassEngine.linearToSrgb(lum);
            film = Math.max(0.04f, back > 0.465f ? (back - 0.465f) / (back - 0.09f) : 0f);
            film = Math.min(0.74f, film);
        }
        mTintPaint.setColor(0xff15171d);
        mTintPaint.setAlpha(Math.round(mAlpha * film));
        canvas.drawRoundRect(mRect, radius, radius, mTintPaint);
    }

    /** White film for the light theme, strong enough for dark text on the darkest spot. */
    private void drawLightFilm(Canvas canvas, float radius) {
        float film = FILM_UNKNOWN;
        if (mLumKnown) {
            float back = IosLiquidGlassEngine.linearToSrgb(mLum[0] * 0.65f + mLum[2] * 0.35f);
            film = Math.max(0.40f, back < 0.74f ? (0.74f - back) / (1f - back) : 0f);
        }
        mTintPaint.setColor(Color.WHITE);
        mTintPaint.setAlpha(Math.round(mAlpha * film));
        canvas.drawRoundRect(mRect, radius, radius, mTintPaint);
    }

    /** Finds out how bright the backdrop is right behind this surface. */
    private boolean resolveLightStyle(int locX, int locY, int w, int h) {
        mLumKnown = mEngine.sampleBackdrop(locX, locY, locX + w, locY + h, mLum);
        // The text of a notification card follows the theme, so its glass does too.
        if (isNotificationCard()) return mCardLight = !mEngine.isSystemDarkMode();
        mCardLight = mLum[2] > (mCardLight ? 0.26f : 0.34f);
        return mCardLight;
    }

    public void setTintColor(int tintColor, boolean solidActive) {
        if (mTintColor != tintColor || mSolidActive != solidActive) {
            mTintColor = tintColor;
            mSolidActive = solidActive;
            invalidateSelf();
        }
    }

    @Override
    public void setHotspot(float x, float y) {
        if (mTouchLight.getShader() == null) return;
        mHighlightPosition.setTranslate(x, y);
        mTouchLight.getShader().setLocalMatrix(mHighlightPosition);
        if (mLightLevel > 0f) redrawLight();
    }

    private void redrawLight() {
        View host = mHostRef == null ? null : mHostRef.get();
        if (host != null) host.invalidate();
        else invalidateSelf();
    }

    public void setPressedState(boolean pressed) {
        float target = pressed ? 1f : 0f;
        if (!android.animation.ValueAnimator.areAnimatorsEnabled()) {
            if (mLightSpring != null) mLightSpring.cancel();
            mLightLevel = target;
            redrawLight();
            return;
        }
        if (mLightSpring == null) {
            mLightSpring = new SpringAnimation(new FloatValueHolder(mLightLevel));
            mLightSpring.setSpring(new SpringForce(target).setStiffness(300f).setDampingRatio(0.5f));
            mLightSpring.setMinimumVisibleChange(0.001f);
            mLightSpring.addUpdateListener((animation, value, velocity) -> {
                mLightLevel = Math.max(0f, Math.min(1f, value));
                redrawLight();
            });
        }
        mLightSpring.animateToFinalPosition(target);
    }

    private void drawLight(Canvas canvas, float radius, boolean lightStyle) {
        if (mLightLevel <= 0f) return;
        if (!mSolidActive && mTouchLight.getShader() != null) {
            mTouchLight.setAlpha(Math.round(mAlpha * mLightLevel * 0.15f));
            canvas.drawRoundRect(mRect, radius, radius, mTouchLight);
        }
        mTintPaint.setColor(mSolidActive || lightStyle ? Color.BLACK : Color.WHITE);
        mTintPaint.setAlpha(Math.round(mAlpha * mLightLevel * 0.08f));
        canvas.drawRoundRect(mRect, radius, radius, mTintPaint);
    }

    private void rebuildShaders(Rect bounds, boolean lightStyle) {
        if (bounds.isEmpty()) return;
        mLastLightStyle = lightStyle;
        float hl = mConfig.getHighlights();
        if (isNotificationCard()) {
            // Reference cards are nearly clear and only marked by a hairline that catches light
            // at the top left and bottom right.
            float k = Math.max(0.3f, hl) / 0.65f;
            int strong = Math.min(255, Math.round((lightStyle ? 150f : 92f) * k));
            int weak = Math.min(255, Math.round((lightStyle ? 70f : 34f) * k));
            mRimPaint.setShader(new LinearGradient(
                    bounds.left, bounds.top, bounds.right, bounds.bottom,
                    new int[]{Color.argb(strong, 255, 255, 255), Color.argb(weak, 255, 255, 255),
                            Color.argb(weak, 255, 255, 255), Color.argb(strong, 255, 255, 255)},
                    new float[]{0f, 0.36f, 0.72f, 1f},
                    Shader.TileMode.CLAMP));
            mSheenPaint.setShader(new LinearGradient(
                    0f, bounds.top, 0f, bounds.top + bounds.height() * 0.40f,
                    lightStyle ? 0x14FFFFFF : 0x05FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
        } else if (lightStyle) {
            int topA = Math.min(255, Math.round(184f * Math.max(0.3f, hl)));
            int botA = Math.min(255, Math.round(112f * Math.max(0.3f, hl)));
            mRimPaint.setShader(new LinearGradient(
                    bounds.left, bounds.top, bounds.right, bounds.bottom,
                    new int[]{Color.argb(topA, 255, 255, 255), 0x22000000, 0x14000000, Color.argb(botA, 255, 255, 255)},
                    new float[]{0f, 0.36f, 0.72f, 1f},
                    Shader.TileMode.CLAMP));
            mSheenPaint.setShader(new LinearGradient(
                    0f, bounds.top, 0f, bounds.top + bounds.height() * 0.42f,
                    0x2AFFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
        } else {
            int topA = Math.min(255, Math.round(180f * Math.max(0.25f, hl)));
            int botA = Math.min(255, Math.round(156f * Math.max(0.25f, hl)));
            mRimPaint.setShader(new LinearGradient(
                    bounds.left, bounds.top, bounds.right, bounds.bottom,
                    new int[]{Color.argb(topA, 255, 255, 255), 0x81FFFFFF, 0x66FFFFFF, Color.argb(botA, 255, 255, 255)},
                    new float[]{0f, 0.36f, 0.70f, 1f},
                    Shader.TileMode.CLAMP));
            mSheenPaint.setShader(new LinearGradient(
                    0f, bounds.top, 0f, bounds.top + bounds.height() * 0.40f,
                    0x08FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
        }
    }

    float cornerRadius(int width, int height) {
        return mCircular ? Math.min(width, height) * 0.5f : mCornerDp * mDensity;
    }

    @Override
    protected void onBoundsChange(Rect bounds) {
        super.onBoundsChange(bounds);
        mRect.set(bounds);
        if (!bounds.isEmpty() && mMode == MODE_LIVE_SCREEN) {
            mTouchLight.setShader(new android.graphics.RadialGradient(0, 0,
                    Math.min(bounds.width(), bounds.height()) * 1.5f,
                    new int[] {Color.WHITE, Color.WHITE, 0xD7FFFFFF, 0x80FFFFFF, 0x28FFFFFF, 0x00FFFFFF},
                    new float[] {0f, 0.5f, 0.625f, 0.75f, 0.875f, 1f},
                    Shader.TileMode.CLAMP));
            setHotspot(bounds.exactCenterX(), bounds.exactCenterY());
        }
        float halfStroke = mRimPaint.getStrokeWidth() * 0.5f;
        mStrokeRect.set(bounds.left + halfStroke, bounds.top + halfStroke,
                bounds.right - halfStroke, bounds.bottom - halfStroke);
        float r = cornerRadius(bounds.width(), bounds.height());
        mClipPath.reset();
        mClipPath.addRoundRect(mRect, r, r, Path.Direction.CW);
        // Notification surfaces learn their style from the pixels behind them in draw().
        rebuildShaders(bounds, mMode == MODE_LIVE_SCREEN
                ? mEngine.useLightGlassStyle(true) : mCardLight);
    }

    @Override
    public void draw(Canvas canvas) {
        Rect b = getBounds();
        if (b.isEmpty()) return;
        int w = b.width();
        int h = b.height();
        float r = cornerRadius(w, h);
        boolean panel = mMode == MODE_WALLPAPER;
        boolean nativeBlur = mEngine.isNativeLiveBlurEnabled();
        // Over an app the compositor blurs what is behind the card. As the wallpaper takes over
        // during the pull, its blurred copy fades in on top of that.
        float wall = panel ? mEngine.getWallpaperWeight() : 0f;
        boolean live = !panel || wall <= 0.001f || (!nativeBlur && wall < 0.5f);
        float sampleAlpha = live || !nativeBlur ? 1f : wall;

        int locX = b.left, locY = b.top;
        View host = mHostRef != null ? mHostRef.get() : null;
        if (host != null && host.isAttachedToWindow()) {
            host.getLocationOnScreen(mLoc);
            locX = mLoc[0] + b.left;
            locY = mLoc[1] + b.top;
        }

        boolean lightStyle = panel ? resolveLightStyle(locX, locY, w, h)
                : mEngine.useLightGlassStyle(true);
        boolean darkGlass = !lightStyle;
        if (lightStyle != mLastLightStyle) rebuildShaders(b, lightStyle);

        boolean fastTranslucent = mEngine.isFastTranslucentMode();
        boolean glassActive = !mSolidActive && mConfig.isSurfaceEnabled(mSurfaceKey);
        boolean nativeLivePassThrough = fastTranslucent || (live && nativeBlur);
        float tileFade = 0f;

        if (glassActive && !nativeLivePassThrough) {
            // The refracted tile only knows the lock wallpaper, so a home sample goes without it.
            boolean homeSample = !live && mEngine.usesHomeSample();
            // Notification cards are clear with a hairline; the tile would add a thick bright rim.
            boolean home = homeSample || isNotificationCard();
            Bitmap backdropBmp = live ? mEngine.getLiveGlassBlur()
                    : homeSample ? mEngine.getHomeGlassBlur() : mEngine.getWallpaperGlassBlur();
            int curGen = live ? mEngine.getLiveGen() : mEngine.getWallpaperGen();
            int cfgGen = mConfig.getGeneration();

            long now = SystemClock.uptimeMillis();
            boolean moved = (mLastLocX != Integer.MIN_VALUE)
                    && (Math.abs(locX - mLastLocX) > 3 || Math.abs(locY - mLastLocY) > 3);
            if (moved) {
                mLastMoveUptime = now;
            }
            boolean rapidlyMoving = (now - mLastMoveUptime) < 75L && mMode == MODE_WALLPAPER;

            boolean tileMatches = !home && sampleAlpha >= 0.999f && mGlasmioTile != null && !mGlasmioTile.isRecycled()
                    && mTileGen == curGen && mTileCfgGen == cfgGen
                    && mTileW == w && mTileH == h && mTileDark == darkGlass
                    && Math.abs(mTileLocX - locX) <= 3 && Math.abs(mTileLocY - locY) <= 3;

            if (!home && !tileMatches && sampleAlpha >= 0.999f && backdropBmp != null && !backdropBmp.isRecycled()) {
                if (rapidlyMoving) {
                    mUiHandler.removeCallbacks(mSettleBake);
                    mUiHandler.postDelayed(mSettleBake, 80L);
                } else if (!mBakePending) {
                    mBakePending = true;
                    mEngine.requestGlasmioTile(this, live, locX, locY, w, h, r, darkGlass,
                            mFrostOverride, mBendOverride, curGen, cfgGen, mGlasmioTile);
                }
            }

            if (tileMatches) {
                // Blend from the moving look into the refracted tile instead of popping.
                if (!mTileShown) {
                    mTileShown = true;
                    mTileShownAt = panel && android.animation.ValueAnimator.areAnimatorsEnabled()
                            ? now : 0L;
                }
                tileFade = Math.min(1f, (now - mTileShownAt) / (float) TILE_FADE_MS);
                if (tileFade < 1f) {
                    if (host != null) host.postInvalidateOnAnimation();
                    else invalidateSelf();
                }
            } else {
                mTileShown = false;
            }

            if (tileFade >= 1f) {
                mSamplePaint.setShader(null);
                mSamplePaint.setAlpha(mAlpha);
                canvas.drawBitmap(mGlasmioTile, null, mRect, mSamplePaint);

                drawNotificationContrast(canvas, r);
                drawLight(canvas, r, lightStyle);
                mLastLocX = locX;
                mLastLocY = locY;
                return;
            }

            if (backdropBmp != null && !backdropBmp.isRecycled()) {
                if (mSource != backdropBmp) {
                    mSource = backdropBmp;
                    mLocalShader = new BitmapShader(backdropBmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
                }
                BitmapShader shader = mLocalShader;
                if (curGen != mLastGen || locX != mLastLocX || locY != mLastLocY
                        || mSamplePaint.getShader() != shader) {
                    mLastGen = curGen;
                    mLastLocX = locX;
                    mLastLocY = locY;
                    float sx = (float) mEngine.getScreenWidth() / Math.max(1, backdropBmp.getWidth());
                    float sy = (float) mEngine.getScreenHeight() / Math.max(1, backdropBmp.getHeight());
                    float refract = 1.0f + (mConfig.getRefractionDp() * 0.006f);
                    mShaderMatrix.reset();
                    mShaderMatrix.postScale(sx, sy);
                    mShaderMatrix.postTranslate(-locX + b.left, -locY + b.top);
                    mShaderMatrix.postScale(refract, refract, b.centerX(), b.centerY());
                    shader.setLocalMatrix(mShaderMatrix);
                }
                mSamplePaint.setShader(shader);
                mSamplePaint.setAlpha(Math.round(mAlpha * mConfig.getOpacity() * sampleAlpha));
                canvas.drawRoundRect(mRect, r, r, mSamplePaint);
            }
        }

        int baseTint = mTintColor;
        if (!mSolidActive) {
            float frost = mFrostOverride >= 0f ? mFrostOverride : mConfig.getTint();
            if (!glassActive) {
                baseTint = lightStyle ? Color.argb(232, 244, 246, 250) : Color.argb(232, 34, 36, 44);
            } else if (isNotificationCard()) {
                // Nearly clear: the contrast film below does the work where text needs it.
                baseTint = Color.argb(Math.round(Math.max(0f, frost) * 255f), 249, 249, 252);
            } else if (fastTranslucent) {
                if (lightStyle) {
                    int a = "controls".equals(mSurfaceKey) ? 84 : 210;
                    baseTint = "controls".equals(mSurfaceKey) ? Color.argb(a, 54, 60, 76)
                            : Color.argb(a, 248, 250, 254);
                } else {
                    int a = "controls".equals(mSurfaceKey) ? 62 : 168;
                    baseTint = "controls".equals(mSurfaceKey) ? Color.argb(a, 255, 255, 255)
                            : Color.argb(a, 32, 35, 44);
                }
            } else if (lightStyle) {
                float bias = nativeLivePassThrough ? 0.09f : 0.08f;
                int a = Math.max(44, Math.min(220, Math.round((frost + bias) * 255f)));
                baseTint = "controls".equals(mSurfaceKey) ? Color.argb(Math.min(65, a), 50, 56, 72)
                        : Color.argb(a, 240, 245, 252);
            } else {
                // One translucent film over the compositor's blur; no second grey layer. Over a
                // bright app the tiles have to stand out more from the dimmed backdrop.
                if (!panel) frost += (mEngine.isSystemDarkMode() ? 0.11f : 0.20f) * Math.max(0f, Math.min(1f,
                        (mEngine.appBrightness() - 0.25f) / 0.55f));
                int a = Math.max(12, Math.min(156, Math.round((frost + ("controls".equals(mSurfaceKey) ? 0.018f + (mEngine.getGlassTintLevel() - 0.5f) * 0.22f : 0.035f)) * 255f)));
                baseTint = Color.argb(a, 249, 249, 249);
            }
        }
        if (mAlpha < 255) {
            int a = (Color.alpha(baseTint) * mAlpha) / 255;
            baseTint = (baseTint & 0x00FFFFFF) | (a << 24);
        }
        mTintPaint.setColor(baseTint);
        canvas.drawRoundRect(mRect, r, r, mTintPaint);

        if (tileFade > 0f) {
            mSamplePaint.setShader(null);
            mSamplePaint.setAlpha(Math.round(mAlpha * tileFade));
            canvas.drawBitmap(mGlasmioTile, null, mRect, mSamplePaint);
        }

        drawNotificationContrast(canvas, r);
        drawLight(canvas, r, lightStyle);

        if (!mSolidActive) {
            int edge = Math.round(mAlpha * (1f - tileFade));
            mSheenPaint.setAlpha(edge);
            canvas.drawRoundRect(mRect, r, r, mSheenPaint);
            mRimPaint.setAlpha(edge);
            canvas.drawRoundRect(mStrokeRect, r, r, mRimPaint);
        } else {
            mRimPaint.setAlpha((mAlpha * 88) / 255);
            canvas.drawRoundRect(mStrokeRect, r, r, mRimPaint);
        }
    }

    @Override
    public void setAlpha(int alpha) {
        if (alpha == mAlpha) return;
        mAlpha = Math.max(0, Math.min(255, alpha));
        invalidateSelf();
    }

    @Override
    public void setColorFilter(ColorFilter colorFilter) { mTintPaint.setColorFilter(colorFilter); }

    @Override
    public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
