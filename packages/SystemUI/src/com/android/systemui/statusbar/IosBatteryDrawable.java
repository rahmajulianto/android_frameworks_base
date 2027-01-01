package com.android.systemui.statusbar;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;

/**
 * Exact iOS 16-27 battery drawable supporting BOTH modes:
 *  1) Status Bar Solid Percent-Inside Pill (mShowPercent=true, matching user's 23.19 / 4G / [57] screenshot):
 *     - Solid rounded capsule with NO outer outline border and NO inner gap
 *     - Translucent gray unfilled track + crisp solid level fill clipped cleanly inside capsule
 *     - Bold percentage centered inside pill (white on light bar / clip-split high-contrast on dark bar)
 *     - Tiny subtle terminal nub on the right
 *  2) Control Center Header Outlined Pill (mShowPercent=false, matching Ref #2 "78% [====]"):
 *     - Hairline outer stroke + slim 0.9dp clear inner gap + rounded fill + right nub
 */
public class IosBatteryDrawable extends Drawable {
    private static final int COLOR_CHARGING_GREEN = 0xFF30D158;
    private static final int COLOR_LOW_RED = 0xFFFF3B30;
    private static final int COLOR_POWERSAVE_YELLOW = 0xFFFFCC00;

    private final float mDensity;
    private final Paint mBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mTrackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mNubPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mBoltPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF mOuterRect = new RectF();
    private final RectF mInnerRect = new RectF();
    private final RectF mFillRect = new RectF();
    private final RectF mNubRect = new RectF();
    private final Path mBodyPath = new Path();
    private final Path mBoltPath = new Path();

    private int mLevel = 100;
    private boolean mCharging = false;
    private boolean mPowerSave = false;
    private boolean mShowPercent = true;
    private int mFgColor = Color.WHITE;
    private int mBorderColor = 0x70FFFFFF;
    private int mTrackColor = 0x52FFFFFF;

    public IosBatteryDrawable(Context context) {
        mDensity = context.getResources().getDisplayMetrics().density;
        mBorderPaint.setStyle(Paint.Style.STROKE);
        mBorderPaint.setStrokeWidth(0.90f * mDensity);
        mTrackPaint.setStyle(Paint.Style.FILL);
        mFillPaint.setStyle(Paint.Style.FILL);
        mNubPaint.setStyle(Paint.Style.FILL);
        mBoltPaint.setStyle(Paint.Style.FILL);

        Typeface tf = Typeface.create("sans-serif", Typeface.BOLD);
        try {
            java.io.File sf = new java.io.File("/system/fonts/SFProText-Medium.ttf");
            if (sf.exists()) tf = Typeface.create(Typeface.createFromFile(sf), Typeface.BOLD);
        } catch (Throwable ignored) {}
        mTextPaint.setTypeface(tf);
        mTextPaint.setFakeBoldText(false);
        mTextPaint.setTextAlign(Paint.Align.CENTER);
        mTextPaint.setSubpixelText(true);
    }

    public void setBatteryLevel(int level) {
        int clamped = Math.max(0, Math.min(100, level));
        if (mLevel != clamped) {
            mLevel = clamped;
            invalidateSelf();
        }
    }

    public void setCharging(boolean charging) {
        if (mCharging != charging) {
            mCharging = charging;
            invalidateSelf();
        }
    }

    public void setPowerSaveEnabled(boolean powerSave) {
        if (mPowerSave != powerSave) {
            mPowerSave = powerSave;
            invalidateSelf();
        }
    }

    public void setShowPercent(boolean showPercent) {
        if (mShowPercent != showPercent) {
            mShowPercent = showPercent;
            invalidateSelf();
        }
    }

    public boolean isShowingPercent() {
        return mShowPercent;
    }

    public void setColors(int fgColor, int bgColor, int singleToneColor) {
        mFgColor = singleToneColor != 0 ? singleToneColor : fgColor;
        boolean darkIcon = isColorDark(mFgColor);
        mBorderColor = darkIcon ? 0x70000000 : 0x70FFFFFF;
        mTrackColor = darkIcon ? 0x52000000 : 0x52FFFFFF;
        invalidateSelf();
    }

    private static boolean isColorDark(int color) {
        double lum = (0.299 * Color.red(color) + 0.587 * Color.green(color) + 0.114 * Color.blue(color)) / 255.0;
        return lum < 0.55;
    }

    @Override
    public int getIntrinsicWidth() {
        return Math.round((mShowPercent ? 27.0f : 28.0f) * mDensity);
    }

    @Override
    public int getIntrinsicHeight() {
        return Math.round((mShowPercent ? 13.4f : 15.5f) * mDensity);
    }

    @Override
    public void draw(Canvas canvas) {
        Rect b = getBounds();
        if (b.isEmpty()) return;

        if (mShowPercent) {
            drawSolidPercentPill(canvas, b);
        } else {
            drawOutlinedPill(canvas, b);
        }
    }

    /** Exact iOS 16-27 solid capsule with bold percentage inside (no outline border, no gap) */
    private void drawSolidPercentPill(Canvas canvas, Rect b) {
        boolean darkIcon = isColorDark(mFgColor);
        float h = Math.min(b.height(), 14.1f * mDensity);
        float top = b.exactCenterY() - h * 0.5f;
        float nubW = 1.45f * mDensity;
        float nubGap = 0.95f * mDensity;
        float bodyW = Math.max(20f * mDensity, b.width() - nubW - nubGap - 0.3f * mDensity);
        float left = b.left + 0.15f * mDensity;
        float r = h * 0.31f;

        mOuterRect.set(left, top, left + bodyW, top + h);
        mBodyPath.reset();
        mBodyPath.addRoundRect(mOuterRect, r, r, Path.Direction.CW);

        int fillColor;
        if (mCharging) {
            fillColor = COLOR_CHARGING_GREEN;
        } else if (mPowerSave) {
            fillColor = COLOR_POWERSAVE_YELLOW;
        } else if (mLevel <= 20) {
            fillColor = COLOR_LOW_RED;
        } else {
            fillColor = mFgColor;
        }

        // 1. Solid unfilled translucent track capsule (no outline border)
        mTrackPaint.setColor(mTrackColor);
        canvas.drawPath(mBodyPath, mTrackPaint);

        // 2. Clipped solid charge fill from left to exact percentage
        float frac = mLevel / 100f;
        float fillRight = left + bodyW * frac;
        if (frac > 0f) {
            canvas.save();
            canvas.clipPath(mBodyPath);
            mFillPaint.setColor(fillColor);
            canvas.drawRect(left, top, fillRight, top + h, mFillPaint);
            canvas.restore();
        }

        // 3. Subtle terminal nub on the right
        float nubH = h * 0.33f;
        float nubLeft = mOuterRect.right + nubGap;
        float nubTop = b.exactCenterY() - nubH * 0.5f;
        mNubRect.set(nubLeft, nubTop, nubLeft + nubW, nubTop + nubH);
        mNubPaint.setColor(mLevel >= 98 ? fillColor : mTrackColor);
        canvas.drawRoundRect(mNubRect, nubW * 0.65f, nubW * 0.65f, mNubPaint);

        // 4. Bold centered percentage inside capsule (exact [57] look!)
        String pct = String.valueOf(mLevel);
        float textSp = (mLevel >= 100) ? 8.8f : 10.2f;
        mTextPaint.setTextSize(textSp * mDensity);
        mTextPaint.setLetterSpacing(-0.03f);
        Paint.FontMetrics fm = mTextPaint.getFontMetrics();
        float textY = mOuterRect.centerY() - (fm.ascent + fm.descent) * 0.5f;
        float textX = mOuterRect.centerX();
        if (mCharging) {
            float gap = h * 0.49f;
            mTextPaint.setTextSize(Math.min(textSp * mDensity,
                    textSp * mDensity * (bodyW - gap - mDensity) / mTextPaint.measureText(pct)));
            Paint.FontMetrics metrics = mTextPaint.getFontMetrics();
            textY = mOuterRect.centerY() - (metrics.ascent + metrics.descent) * 0.5f;
            textX -= gap / 2;
            drawBolt(canvas, mOuterRect.right - gap * 0.65f, mOuterRect.centerY(), h * 0.94f);
        }

        if (mCharging || mLevel <= 20) {
            mTextPaint.setColor(Color.WHITE);
            canvas.drawText(pct, textX, textY, mTextPaint);
        } else if (mPowerSave) {
            mTextPaint.setColor(0xFF141414);
            canvas.drawText(pct, textX, textY, mTextPaint);
        } else if (darkIcon) {
            // Light status bar (exact media_1798632253804_b78cf132.png): crisp white bold digits over black+gray!
            mTextPaint.setColor(Color.WHITE);
            canvas.drawText(pct, textX, textY, mTextPaint);
        } else {
            // Dark status bar: dark digits over white filled region + white digits over translucent unfilled region!
            canvas.save();
            canvas.clipRect(left, top, fillRight, top + h);
            mTextPaint.setColor(0xFF111318);
            canvas.drawText(pct, textX, textY, mTextPaint);
            canvas.restore();

            if (fillRight < mOuterRect.right) {
                canvas.save();
                canvas.clipRect(fillRight, top, mOuterRect.right, top + h);
                mTextPaint.setColor(Color.WHITE);
                canvas.drawText(pct, textX, textY, mTextPaint);
                canvas.restore();
            }
        }

    }

    /** Sleek outlined horizontal battery aligned with iOS signal/Wi-Fi icon height */
    private void drawOutlinedPill(Canvas canvas, Rect b) {
        float strokeW = mBorderPaint.getStrokeWidth();
        float h = Math.min(b.height() - strokeW, 13.3f * mDensity);
        float top = b.exactCenterY() - h * 0.5f;
        float nubW = 1.30f * mDensity;
        float nubGap = 0.90f * mDensity;
        float bodyW = b.width() - nubW - nubGap - strokeW - 0.4f * mDensity;
        if (bodyW <= strokeW || h <= strokeW) return;
        float left = b.left + strokeW * 0.5f + 0.2f * mDensity;
        float outerR = h * 0.32f;

        mOuterRect.set(left, top, left + bodyW, top + h);
        int fillColor = mCharging ? COLOR_CHARGING_GREEN
                : (mPowerSave ? COLOR_POWERSAVE_YELLOW
                : (mLevel <= 20 ? COLOR_LOW_RED : mFgColor));

        mBorderPaint.setColor(mBorderColor);
        canvas.drawRoundRect(mOuterRect, outerR, outerR, mBorderPaint);

        float inset = strokeW * 0.5f + 1.03f * mDensity;
        mInnerRect.set(mOuterRect.left + inset, mOuterRect.top + inset,
                mOuterRect.right - inset, mOuterRect.bottom - inset);
        float innerR = Math.max(1.3f * mDensity, outerR - inset);

        mTrackPaint.setColor(isColorDark(mFgColor) ? 0x08000000 : 0x08FFFFFF);
        canvas.drawRoundRect(mInnerRect, innerR, innerR, mTrackPaint);

        float fraction = mLevel / 100f;
        if (fraction > 0f) {
            float fillW = Math.max(mInnerRect.width() * fraction, mDensity);
            mFillRect.set(mInnerRect.left, mInnerRect.top,
                    Math.min(mInnerRect.left + fillW, mInnerRect.right), mInnerRect.bottom);
            mFillPaint.setColor(fillColor);
            canvas.drawRoundRect(mFillRect, innerR, innerR, mFillPaint);
        }

        float nubH = h * 0.34f;
        float nubLeft = mOuterRect.right + strokeW * 0.5f + nubGap - 0.1f * mDensity;
        float nubTop = b.exactCenterY() - nubH * 0.5f;
        mNubRect.set(nubLeft, nubTop, nubLeft + nubW, nubTop + nubH);
        mNubPaint.setColor(mBorderColor);
        canvas.drawRoundRect(mNubRect, nubW * 0.65f, nubW * 0.65f, mNubPaint);
        if (mCharging) {
            drawBolt(canvas, mInnerRect.centerX(), mInnerRect.centerY(),
                    Math.min(h * 1.35f, (b.height() - 1.65f * mDensity) / 0.84f));
        }
    }

    private void drawBolt(Canvas canvas, float x, float y, float ih) {
        mBoltPath.reset();
        mBoltPath.moveTo(x + ih * 0.08f, y - ih * 0.42f);
        mBoltPath.lineTo(x - ih * 0.24f, y + ih * 0.04f);
        mBoltPath.lineTo(x - ih * 0.02f, y + ih * 0.04f);
        mBoltPath.lineTo(x - ih * 0.09f, y + ih * 0.42f);
        mBoltPath.lineTo(x + ih * 0.24f, y - ih * 0.05f);
        mBoltPath.lineTo(x + ih * 0.02f, y - ih * 0.05f);
        mBoltPath.close();
        if (!mShowPercent) {
            mBoltPaint.setStyle(Paint.Style.STROKE);
            mBoltPaint.setStrokeJoin(Paint.Join.ROUND);
            mBoltPaint.setStrokeWidth(1.35f * mDensity);
            mBoltPaint.setColor(0xE0101010);
            canvas.drawPath(mBoltPath, mBoltPaint);
        }
        mBoltPaint.setStyle(Paint.Style.FILL);
        mBoltPaint.setColor(Color.WHITE);
        canvas.drawPath(mBoltPath, mBoltPaint);
    }

    @Override
    public void setAlpha(int alpha) {
        mBorderPaint.setAlpha(alpha);
        mTrackPaint.setAlpha(alpha);
        mFillPaint.setAlpha(alpha);
        mNubPaint.setAlpha(alpha);
        mTextPaint.setAlpha(alpha);
        mBoltPaint.setAlpha(alpha);
    }

    @Override
    public void setColorFilter(ColorFilter colorFilter) {
        mFillPaint.setColorFilter(colorFilter);
        mTextPaint.setColorFilter(colorFilter);
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
