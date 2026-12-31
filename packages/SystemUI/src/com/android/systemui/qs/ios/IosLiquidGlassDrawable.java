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
    private final Paint mTintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mSheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mRimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix mShaderMatrix = new Matrix();
    private final RectF mRect = new RectF();
    private final RectF mStrokeRect = new RectF();
    private final Path mClipPath = new Path();
    private final int[] mLoc = new int[2];

    private WeakReference<View> mHostRef;
    private String mSurfaceKey;
    private float mFrostOverride = -1f;
    private float mBendOverride = -1f;
    private int mTintColor;
    private boolean mSolidActive = false;
    private boolean mPressed = false;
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
        mEngine.trackCard(this);
        mCornerDp = cornerDp;
        mCircular = circular;
        mTintColor = tintColor;

        mTintPaint.setStyle(Paint.Style.FILL);
        mSheenPaint.setStyle(Paint.Style.FILL);
        mRimPaint.setStyle(Paint.Style.STROKE);
        mRimPaint.setStrokeWidth(0.75f * mDensity);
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

    public void setTintColor(int tintColor, boolean solidActive) {
        if (mTintColor != tintColor || mSolidActive != solidActive) {
            mTintColor = tintColor;
            mSolidActive = solidActive;
            invalidateSelf();
        }
    }

    public void setPressedState(boolean pressed) {
        if (mPressed != pressed) {
            mPressed = pressed;
            invalidateSelf();
        }
    }

    private void rebuildShaders(Rect bounds, boolean lightStyle) {
        if (bounds.isEmpty()) return;
        mLastLightStyle = lightStyle;
        float hl = mConfig.getHighlights();
        if (lightStyle) {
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
            int topA = Math.min(255, Math.round(118f * Math.max(0.25f, hl)));
            int botA = Math.min(255, Math.round(62f * Math.max(0.25f, hl)));
            mRimPaint.setShader(new LinearGradient(
                    bounds.left, bounds.top, bounds.right, bounds.bottom,
                    new int[]{Color.argb(topA, 255, 255, 255), 0x14FFFFFF, 0x0CFFFFFF, Color.argb(botA, 255, 255, 255)},
                    new float[]{0f, 0.36f, 0.70f, 1f},
                    Shader.TileMode.CLAMP));
            mSheenPaint.setShader(new LinearGradient(
                    0f, bounds.top, 0f, bounds.top + bounds.height() * 0.40f,
                    0x16FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
        }
    }

    @Override
    protected void onBoundsChange(Rect bounds) {
        super.onBoundsChange(bounds);
        mRect.set(bounds);
        float halfStroke = mRimPaint.getStrokeWidth() * 0.5f;
        mStrokeRect.set(bounds.left + halfStroke, bounds.top + halfStroke,
                bounds.right - halfStroke, bounds.bottom - halfStroke);
        float r = mCircular ? Math.min(bounds.width(), bounds.height()) * 0.5f : mCornerDp * mDensity;
        mClipPath.reset();
        mClipPath.addRoundRect(mRect, r, r, Path.Direction.CW);
        boolean live = mMode == MODE_LIVE_SCREEN || mEngine.useAppBackground();
        rebuildShaders(bounds, mEngine.useLightGlassStyle(live));
    }

    @Override
    public void draw(Canvas canvas) {
        Rect b = getBounds();
        if (b.isEmpty()) return;
        int w = b.width();
        int h = b.height();
        float r = mCircular ? Math.min(w, h) * 0.5f : mCornerDp * mDensity;
        boolean live = mMode == MODE_LIVE_SCREEN || mEngine.useAppBackground();
        boolean lightStyle = mEngine.useLightGlassStyle(live);
        boolean darkGlass = !lightStyle;
        if (lightStyle != mLastLightStyle) rebuildShaders(b, lightStyle);

        boolean glassActive = !mSolidActive && mConfig.isSurfaceEnabled(mSurfaceKey);
        boolean nativeLivePassThrough = live && mEngine.isNativeLiveBlurEnabled();

        if (glassActive && !nativeLivePassThrough) {
            Bitmap backdropBmp = live ? mEngine.getLiveGlassBlur() : mEngine.getWallpaperGlassBlur();
            int curGen = live ? mEngine.getLiveGen() : mEngine.getWallpaperGen();
            int cfgGen = mConfig.getGeneration();

            int locX = b.left, locY = b.top;
            View host = mHostRef != null ? mHostRef.get() : null;
            if (host != null && host.isAttachedToWindow()) {
                host.getLocationOnScreen(mLoc);
                locX = mLoc[0] + b.left;
                locY = mLoc[1] + b.top;
            }

            long now = SystemClock.uptimeMillis();
            boolean moved = (mLastLocX != Integer.MIN_VALUE)
                    && (Math.abs(locX - mLastLocX) > 3 || Math.abs(locY - mLastLocY) > 3);
            if (moved) {
                mLastMoveUptime = now;
            }
            boolean rapidlyMoving = (now - mLastMoveUptime) < 75L && mMode == MODE_WALLPAPER;

            boolean tileMatches = mGlasmioTile != null && !mGlasmioTile.isRecycled()
                    && mTileGen == curGen && mTileCfgGen == cfgGen
                    && mTileW == w && mTileH == h && mTileDark == darkGlass
                    && Math.abs(mTileLocX - locX) <= 3 && Math.abs(mTileLocY - locY) <= 3;

            if (!tileMatches && backdropBmp != null && !backdropBmp.isRecycled()) {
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
                mSamplePaint.setShader(null);
                mSamplePaint.setAlpha(mAlpha);
                canvas.drawBitmap(mGlasmioTile, null, mRect, mSamplePaint);

                if (mPressed) {
                    mTintPaint.setColor(lightStyle ? 0x1A000000 : 0x24FFFFFF);
                    canvas.drawRoundRect(mRect, r, r, mTintPaint);
                }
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
                mSamplePaint.setAlpha(Math.round(mAlpha * mConfig.getOpacity()));
                canvas.drawRoundRect(mRect, r, r, mSamplePaint);
            }
        }

        int baseTint = mTintColor;
        if (!mSolidActive) {
            float frost = mFrostOverride >= 0f ? mFrostOverride : mConfig.getTint();
            if (!glassActive) {
                baseTint = lightStyle ? Color.argb(232, 244, 246, 250) : Color.argb(232, 34, 36, 44);
            } else if (lightStyle) {
                float bias = nativeLivePassThrough ? 0.18f : 0.14f;
                int a = Math.max(44, Math.min(220, Math.round((frost + bias) * 255f)));
                baseTint = Color.argb(a, 240, 245, 252);
            } else {
                float bias = nativeLivePassThrough ? 0.15f : 0.06f;
                int a = Math.max(46, Math.min(210, Math.round((frost + bias) * 255f)));
                baseTint = Color.argb(a, 44, 46, 56);
            }
        }
        if (mAlpha < 255) {
            int a = (Color.alpha(baseTint) * mAlpha) / 255;
            baseTint = (baseTint & 0x00FFFFFF) | (a << 24);
        }
        mTintPaint.setColor(baseTint);
        canvas.drawRoundRect(mRect, r, r, mTintPaint);

        if (mPressed) {
            mTintPaint.setColor(mSolidActive ? 0x22000000 : (lightStyle ? 0x16000000 : 0x24FFFFFF));
            canvas.drawRoundRect(mRect, r, r, mTintPaint);
        }

        if (!mSolidActive) {
            mSheenPaint.setAlpha(mAlpha);
            canvas.drawRoundRect(mRect, r, r, mSheenPaint);
            mRimPaint.setAlpha(mAlpha);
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
