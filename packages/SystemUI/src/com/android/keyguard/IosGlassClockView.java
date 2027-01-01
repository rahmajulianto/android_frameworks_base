package com.android.keyguard;

import android.animation.ValueAnimator;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.format.DateFormat;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.View;
import android.view.animation.PathInterpolator;

import com.android.systemui.qs.ios.IosLiquidGlassEngine;

import java.lang.ref.WeakReference;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Adaptive iOS 27 Lockscreen & Notification Center Glass Clock.
 * Renders real SFProDisplay / Roboto Bold vector glyph outlines via Paint.getTextPath()
 * instead of synthetic stroked polylines, eliminating stroke collapse on digits (e.g. '5')
 * and internal double-contour seams (e.g. '9'). Smoothly morphs between tall condensed
 * Lockscreen numerals and bold balanced Notification Center numerals.
 */
public class IosGlassClockView extends View {
    private static final PathInterpolator IOS_EASE = new PathInterpolator(0.22f, 1f, 0.36f, 1f);
    private static WeakReference<IosGlassClockView> sKeyguardClockRef;

    private final float mDensity;
    private final IosLiquidGlassEngine mGlassEngine;
    private final Paint mDatePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mTextPathPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mWallpaperFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mGlassWashPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mRimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix mShaderMatrix = new Matrix();
    private final Matrix mGlyphMatrix = new Matrix();
    private final Path mRawGlyphPath = new Path();
    private final Path mFillPath = new Path();
    private final RectF mRawBounds = new RectF();
    private final int[] mLoc = new int[2];
    private final Typeface mDateFont;
    private final Typeface mDigitFont;

    // Notification Center geometry, measured from the reference video at 1080 px / 420 dpi.
    /** Date baseline below the top of this view. */
    public static final float PANEL_DATE_BASELINE_DP = 29.3f;
    /** Date text size. */
    public static final float PANEL_DATE_SP = 24.5f;
    /** Top of the digits below the top of this view. */
    public static final float PANEL_DIGIT_TOP_DP = 45.3f;
    public static final float PANEL_DIGIT_HEIGHT_DP = 114.3f;
    public static final float PANEL_DIGIT_WIDTH_DP = 303.2f;
    /** The reference digits are heavier than the installed font. */
    private static final float PANEL_EMBOLDEN_DP = 2.3f;
    private static final float PANEL_DIGIT_ALPHA = 0.285f;
    private static final float PANEL_DIGIT_CONTRAST = 2.05f;

    private final Paint mEmboldenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path mEmboldenPath = new Path();
    private boolean mPanelDateDark;
    private boolean mPanelDigitDark;
    private float mPanelDigitAlpha = PANEL_DIGIT_ALPHA;
    private float mPanelBackdrop = -1f;
    private float mPanelWallpaper;

    private String mDateText = "";
    private String mTimeText = "5:09";
    private boolean mRegistered = false;
    private float mDarkAmount = 0f;
    private float mCompactFraction = 0f;
    private boolean mTargetCompact = false;
    private boolean mLockedCompact = false;
    private ValueAnimator mMorphAnimator;

    private String mCachedTime = null;
    private int mCachedW = -1;
    private int mCachedH = -1;
    private float mCachedCompact = -1f;

    private final BroadcastReceiver mReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            refreshTime();
        }
    };

    public IosGlassClockView(Context context) { this(context, null); }
    public IosGlassClockView(Context context, AttributeSet attrs) { this(context, attrs, 0); }

    public IosGlassClockView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        mDensity = context.getResources().getDisplayMetrics().density;
        mGlassEngine = IosLiquidGlassEngine.get(context);
        mDateFont = loadFont(new String[]{
                "/system/fonts/SFProDisplay-Medium.ttf",
                "/system/fonts/GoogleSans-Medium.ttf",
                "/system/fonts/Roboto-Medium.ttf"
        }, Typeface.NORMAL);
        mDigitFont = loadFont(new String[]{
                "/system/fonts/SFProDisplay-Medium.ttf",
                "/system/fonts/GoogleSans-Bold.ttf",
                "/system/fonts/Roboto-Bold.ttf"
        }, Typeface.BOLD);

        mDatePaint.setColor(0xF5FFFFFF);
        mDatePaint.setTextAlign(Paint.Align.CENTER);
        mDatePaint.setTypeface(mDateFont);
        mDatePaint.setTextSize(sp(19.5f));
        mDatePaint.setShadowLayer(4f * mDensity, 0f, 1.5f * mDensity, 0x55000000);

        mTextPathPaint.setTypeface(mDigitFont);
        mTextPathPaint.setTextSize(220f);
        mTextPathPaint.setSubpixelText(true);
        mTextPathPaint.setLetterSpacing(-0.02f);

        mWallpaperFillPaint.setStyle(Paint.Style.FILL);
        mGlassWashPaint.setStyle(Paint.Style.FILL);

        mRimPaint.setStyle(Paint.Style.STROKE);
        mRimPaint.setStrokeWidth(Math.max(1f, 0.55f * mDensity));
        mRimPaint.setStrokeJoin(Paint.Join.ROUND);
        mRimPaint.setStrokeCap(Paint.Cap.ROUND);
        mRimPaint.setColor(0x30FFFFFF);

        mEmboldenPaint.setStyle(Paint.Style.FILL_AND_STROKE);
        mEmboldenPaint.setStrokeJoin(Paint.Join.ROUND);
        mEmboldenPaint.setStrokeWidth(PANEL_EMBOLDEN_DP * mDensity);

        refreshTime();
    }

    private static Typeface loadFont(String[] candidates, int fallbackStyle) {
        for (String path : candidates) {
            try {
                java.io.File f = new java.io.File(path);
                if (f.exists()) {
                    Typeface base = Typeface.createFromFile(f);
                    return fallbackStyle == Typeface.BOLD
                            ? Typeface.create(base, Typeface.BOLD)
                            : base;
                }
            } catch (Throwable ignored) {}
        }
        return Typeface.create("sans-serif-medium", fallbackStyle);
    }

    public static void setKeyguardCompact(boolean compact, boolean animate) {
        IosGlassClockView v = sKeyguardClockRef != null ? sKeyguardClockRef.get() : null;
        if (v != null && !v.mLockedCompact) v.setCompact(compact, animate);
    }

    public void setAsKeyguardClock() { sKeyguardClockRef = new WeakReference<>(this); }

    public void setLockedCompact(boolean locked) {
        mLockedCompact = locked;
        if (locked) setCompact(true, false);
        requestLayout();
    }

    public void setCompact(boolean compact, boolean animate) {
        if (mLockedCompact) compact = true;
        if (mTargetCompact == compact && animate) return;
        mTargetCompact = compact;
        float target = compact ? 1f : 0f;
        if (mMorphAnimator != null) {
            mMorphAnimator.cancel();
            mMorphAnimator = null;
        }
        if (!animate || !ValueAnimator.areAnimatorsEnabled()) {
            mCompactFraction = target;
            invalidate();
            return;
        }
        mMorphAnimator = ValueAnimator.ofFloat(mCompactFraction, target);
        mMorphAnimator.setDuration(300L);
        mMorphAnimator.setInterpolator(IOS_EASE);
        mMorphAnimator.addUpdateListener(anim -> {
            mCompactFraction = (Float) anim.getAnimatedValue();
            invalidate();
        });
        mMorphAnimator.start();
    }

    public float getCompactFraction() { return mCompactFraction; }

    /**
     * Tells the Notification Center clock what is behind it right now.
     *
     * @param digitBackdrop linear luminance behind the digits
     * @param wallpaper share of the wallpaper in that backdrop, 0..1
     */
    public void setPanelBackdrop(boolean dateDark, boolean digitDark, float digitBackdrop,
            float wallpaper) {
        boolean moved = mPanelWallpaper > 0f || wallpaper > 0f;
        boolean changed = dateDark != mPanelDateDark || digitDark != mPanelDigitDark
                || Math.abs(digitBackdrop - mPanelBackdrop) > 0.004f;
        if (changed) {
            mPanelDigitAlpha = digitAlpha(digitDark, digitBackdrop);
            mPanelBackdrop = digitBackdrop;
        }
        mPanelDateDark = dateDark;
        mPanelDigitDark = digitDark;
        mPanelWallpaper = wallpaper;
        if (moved || changed) invalidate();
    }

    /** Lowest opacity, starting at the reference value, that keeps the digits visible. */
    private static float digitAlpha(boolean dark, float backdrop) {
        float back = srgb(backdrop);
        float ink = dark ? 0.11f : 0.94f;
        float a = PANEL_DIGIT_ALPHA;
        while (a < 0.8f) {
            float lum = linear(back + (ink - back) * a);
            float ratio = (Math.max(lum, backdrop) + 0.05f) / (Math.min(lum, backdrop) + 0.05f);
            if (ratio >= PANEL_DIGIT_CONTRAST) break;
            a += 0.035f;
        }
        return Math.min(a, 0.8f);
    }

    private static float srgb(float v) {
        v = Math.max(0f, Math.min(1f, v));
        return v <= 0.0031308f ? v * 12.92f : (float) (1.055 * Math.pow(v, 1 / 2.4) - 0.055);
    }

    private static float linear(float v) {
        return v <= 0.04045f ? v / 12.92f : (float) Math.pow((v + 0.055f) / 1.055f, 2.4);
    }

    private boolean isPanelPortrait() { return mLockedCompact && !isLandscape(); }

    private float sp(float v) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v,
                getResources().getDisplayMetrics());
    }

    private float dp(float v) { return v * mDensity; }

    public void setDarkAmount(float darkAmount) {
        mDarkAmount = darkAmount;
        invalidate();
    }

    public void refreshTime() {
        Date now = new Date();
        Locale loc = Locale.getDefault();
        SimpleDateFormat dateFmt = new SimpleDateFormat(DateFormat.getBestDateTimePattern(loc, "EEEdMMM"), loc);
        String rawDate = dateFmt.format(now);
        if (!rawDate.isEmpty()) {
            rawDate = rawDate.substring(0, 1).toUpperCase(loc) + rawDate.substring(1);
        }
        // The reference panel writes "Rab 30 Des" without the comma of the locale pattern.
        mDateText = mLockedCompact ? rawDate.replace(",", "") : rawDate;
        boolean is24 = DateFormat.is24HourFormat(getContext());
        String sep = "id".equalsIgnoreCase(loc.getLanguage()) || "in".equalsIgnoreCase(loc.getLanguage())
                ? "." : ":";
        String pattern = is24 ? ("H" + sep + "mm") : ("h" + sep + "mm");
        mTimeText = new SimpleDateFormat(pattern, loc).format(now);
        setContentDescription(mDateText + " " + mTimeText);
        mCachedTime = null;
        invalidate();
    }

    @Override
    protected void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        mCachedW = -1;
        requestLayout();
        invalidate();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (!mLockedCompact) mGlassEngine.ensureWallpaperAsync(this::invalidate);
        if (!mRegistered) {
            IntentFilter f = new IntentFilter();
            f.addAction(Intent.ACTION_TIME_TICK);
            f.addAction(Intent.ACTION_TIME_CHANGED);
            f.addAction(Intent.ACTION_TIMEZONE_CHANGED);
            f.addAction(Intent.ACTION_LOCALE_CHANGED);
            getContext().registerReceiver(mReceiver, f);
            mRegistered = true;
        }
        refreshTime();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        if (mMorphAnimator != null) {
            mMorphAnimator.cancel();
            mMorphAnimator = null;
        }
        if (mRegistered) {
            try { getContext().unregisterReceiver(mReceiver); } catch (Throwable ignored) {}
            mRegistered = false;
        }
    }

    private boolean isLandscape() {
        return getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = MeasureSpec.getSize(widthMeasureSpec);
        if (w <= 0) w = getResources().getDisplayMetrics().widthPixels;
        int screenH = getResources().getDisplayMetrics().heightPixels;
        boolean land = isLandscape();
        float desiredH;
        if (mLockedCompact) {
            desiredH = land ? Math.min(screenH * 0.23f, dp(78f))
                            : Math.min(screenH * 0.24f, dp(170f));
        } else {
            desiredH = land ? Math.min(screenH * 0.40f, dp(150f))
                            : Math.min(screenH * 0.208f, w * 0.38f);
        }
        setMeasuredDimension(w, resolveSize(Math.round(desiredH), heightMeasureSpec));
    }

    private void ensureClockPath(int w, int h, float dateY) {
        if (mTimeText.equals(mCachedTime) && w == mCachedW && h == mCachedH
                && Math.abs(mCompactFraction - mCachedCompact) < 0.001f) {
            return;
        }
        mCachedTime = mTimeText;
        mCachedW = w;
        mCachedH = h;
        mCachedCompact = mCompactFraction;

        boolean land = isLandscape();
        float t = mLockedCompact ? 1f : mCompactFraction;
        boolean panel = isPanelPortrait();
        float grow = panel ? dp(PANEL_EMBOLDEN_DP) : 0f;
        float top = panel ? dp(PANEL_DIGIT_TOP_DP) + grow * 0.5f
                : dateY + dp(land ? 10f : (18f - 6f * t));

        float maxDigitH = Math.max(dp(36f), h - top - dp(8f));
        float expandedDigitH = land ? Math.min(maxDigitH, dp(104f)) : Math.min(maxDigitH, w * 0.196f);
        float compactDigitH = land ? Math.min(maxDigitH, dp(50f))
                : Math.min(maxDigitH, panel ? dp(PANEL_DIGIT_HEIGHT_DP) - grow : dp(88f));
        float targetH = expandedDigitH + (compactDigitH - expandedDigitH) * t;
        float maxRowW = land ? Math.min(w * 0.52f, dp(300f)) : panel
                ? Math.min(w * 0.80f, dp(PANEL_DIGIT_WIDTH_DP)) - grow : w * (0.68f + 0.02f * t);

        mRawGlyphPath.reset();
        mTextPathPaint.getTextPath(mTimeText, 0, mTimeText.length(), 0f, 0f, mRawGlyphPath);
        mRawGlyphPath.computeBounds(mRawBounds, true);
        if (mRawBounds.width() <= 1f || mRawBounds.height() <= 1f) {
            mFillPath.reset();
            return;
        }

        float stretchY = panel ? 1f : land ? (1.15f - 0.12f * t) : (1.01f - 0.02f * t);
        float scaleY = targetH / mRawBounds.height();
        float scaleX = scaleY / stretchY;

        if (mRawBounds.width() * scaleX > maxRowW) {
            float clampRatio = maxRowW / (mRawBounds.width() * scaleX);
            if (panel) {
                // Long times get narrower at full height, and only shrink when that is not enough.
                float narrow = Math.max(clampRatio, 0.74f);
                scaleX *= clampRatio;
                scaleY *= clampRatio / narrow;
            } else {
                scaleX *= clampRatio;
                scaleY *= Math.max(clampRatio, 0.86f);
            }
        }

        float finalW = mRawBounds.width() * scaleX;
        float finalH = mRawBounds.height() * scaleY;
        float dx = (w - finalW) * 0.5f - mRawBounds.left * scaleX;
        float dy = top - mRawBounds.top * scaleY + Math.max(0f, (targetH - finalH) * 0.25f);

        mGlyphMatrix.reset();
        mGlyphMatrix.postScale(scaleX, scaleY);
        mGlyphMatrix.postTranslate(dx, dy);

        mFillPath.reset();
        mRawGlyphPath.transform(mGlyphMatrix, mFillPath);
        if (panel) {
            mEmboldenPath.reset();
            if (mEmboldenPaint.getFillPath(mFillPath, mEmboldenPath)) mFillPath.set(mEmboldenPath);
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        super.onSizeChanged(w, h, oldW, oldH);
        if (w > 0 && h > 0) {
            mRimPaint.setShader(new android.graphics.LinearGradient(0, 0, w, h,
                    new int[]{0xDAFFFFFF, 0x54FFFFFF, 0xABFFFFFF, 0x48FFFFFF, 0xE0FFFFFF},
                    null, android.graphics.Shader.TileMode.CLAMP));
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;

        float cx = w * 0.5f;
        if (mLockedCompact) {
            drawPanel(canvas, w, h, cx);
            return;
        }
        BitmapShader wpShader = mGlassEngine.getWallpaperClockShader();
        Bitmap wpBmp = mGlassEngine.getWallpaperClockBlur();
        boolean darkInk = mGlassEngine.isClockBackdropLight(false);

        int tone = darkInk ? Math.round(28f + 222f * mDarkAmount) : 244;

        float dateY = dp(isLandscape() ? 18f : 23f);
        mDatePaint.setTextSize(sp(isLandscape() ? 15.5f : 19.5f));
        mDatePaint.setColor(Color.rgb(tone, tone, tone));
        mDatePaint.setAlpha(Math.round(244f * (1f - mDarkAmount * 0.22f)));
        mDatePaint.setShadowLayer(4f * mDensity, 0f, darkInk ? 0f : 1.5f * mDensity,
                darkInk ? 0x35FFFFFF : 0x55000000);
        canvas.drawText(mDateText, cx, dateY, mDatePaint);

        ensureClockPath(w, h, dateY);
        if (mFillPath.isEmpty()) return;

        boolean lockGlass = mGlassEngine.getConfig().isSurfaceEnabled("lock");
        if (lockGlass && wpShader != null && wpBmp != null && !wpBmp.isRecycled() && mDarkAmount < 0.85f) {
            alignToScreen(wpShader, wpBmp);
            mWallpaperFillPaint.setAlpha(Math.round(146f * (1f - mDarkAmount)));
            canvas.drawPath(mFillPath, mWallpaperFillPaint);
        }

        float baseWash = darkInk ? 183f : 195f;
        int washAlpha = Math.round(baseWash + (236f - baseWash) * mDarkAmount);
        int rTone = darkInk ? tone : Math.min(255, tone - 10);
        int gTone = darkInk ? tone : Math.min(255, tone - 8);
        int bTone = darkInk ? tone : Math.min(255, tone - 2);
        mGlassWashPaint.setColor(Color.argb(washAlpha, rTone, gTone, bTone));
        canvas.drawPath(mFillPath, mGlassWashPaint);

        mRimPaint.setAlpha(Math.round(255f * (1f - mDarkAmount)));
        if (lockGlass && mCompactFraction < 0.7f) {
            canvas.drawPath(mFillPath, mRimPaint);
        }
    }

    private void alignToScreen(BitmapShader shader, Bitmap bitmap) {
        getLocationOnScreen(mLoc);
        float sx = (float) mGlassEngine.getScreenWidth() / Math.max(1, bitmap.getWidth());
        float sy = (float) mGlassEngine.getScreenHeight() / Math.max(1, bitmap.getHeight());
        mShaderMatrix.reset();
        mShaderMatrix.postScale(sx, sy);
        mShaderMatrix.postTranslate(-mLoc[0], -mLoc[1]);
        shader.setLocalMatrix(mShaderMatrix);
        mWallpaperFillPaint.setShader(shader);
    }

    /** Notification Center clock: plain date and flat translucent digits, as in the reference. */
    private void drawPanel(Canvas canvas, int w, int h, float cx) {
        boolean land = isLandscape();
        float dateY = dp(land ? 18f : PANEL_DATE_BASELINE_DP);
        mDatePaint.setTextSize(sp(land ? 15.5f : PANEL_DATE_SP));
        mDatePaint.setColor(mPanelDateDark ? 0xF01C1C1E : 0xF0F2F2F4);
        mDatePaint.setShadowLayer(4f * mDensity, 0f, 0f, mPanelDateDark ? 0x40FFFFFF : 0x4D000000);
        canvas.drawText(mDateText, cx, dateY, mDatePaint);

        ensureClockPath(w, h, dateY);
        if (mFillPath.isEmpty()) return;

        // Soften the wallpaper inside the digits so detail behind them does not break them up.
        BitmapShader shader = mGlassEngine.getWallpaperClockShader();
        Bitmap bitmap = mGlassEngine.getWallpaperClockBlur();
        if (mPanelWallpaper > 0f && shader != null && bitmap != null && !bitmap.isRecycled()) {
            alignToScreen(shader, bitmap);
            mWallpaperFillPaint.setAlpha(Math.round(140f * mPanelWallpaper));
            canvas.drawPath(mFillPath, mWallpaperFillPaint);
        }
        int alpha = Math.round(255f * mPanelDigitAlpha);
        mGlassWashPaint.setColor(mPanelDigitDark ? Color.argb(alpha, 28, 28, 30)
                : Color.argb(alpha, 242, 235, 249));
        canvas.drawPath(mFillPath, mGlassWashPaint);
    }
}
