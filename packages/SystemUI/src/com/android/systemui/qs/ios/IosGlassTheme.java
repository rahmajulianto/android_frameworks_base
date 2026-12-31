package com.android.systemui.qs.ios;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.view.MotionEvent;
import android.view.View;

/**
 * Liquid Glass drawing primitives and pure Canvas iOS 18/26 vector icons
 * for Control Center cards, circles, sliders, and expanded overlays.
 */
final class IosGlassTheme {
    static final int BLUE_ACTIVE = 0xFF0A84FF;
    static final int GREEN_ACTIVE = 0xFF30D158;
    static final int ORANGE_ACTIVE = 0xFFFF9F0A;
    static final int WHITE_ACTIVE = 0xFFFFFFFF;
    static final int GLASS_SURFACE = 0x5E2C3037;
    static final int GLASS_SURFACE_DEEP = 0x7A22262C;
    static final int GLASS_INNER_CIRCLE = 0x45585E68;
    static final int ICON_WHITE = 0xFFFFFFFF;
    static final int ICON_DARK = 0xFF14161A;
    static final int TEXT_PRIMARY = 0xF5FFFFFF;
    static final int TEXT_SECONDARY = 0xA8FFFFFF;

    static final int IC_PLUS = 1;
    static final int IC_POWER = 2;
    static final int IC_AIRPLANE = 3;
    static final int IC_CELLULAR = 4;
    static final int IC_WIFI = 5;
    static final int IC_BLUETOOTH = 6;
    static final int IC_MUSIC = 7;
    static final int IC_AIRPLAY = 8;
    static final int IC_PREV = 9;
    static final int IC_PLAY = 10;
    static final int IC_PAUSE = 11;
    static final int IC_NEXT = 12;
    static final int IC_MOON = 13;
    static final int IC_BATTERY_SAVER = 14;
    static final int IC_SCREEN_MIRROR = 15;
    static final int IC_VOLUME = 16;
    static final int IC_SUN = 17;
    static final int IC_DARK_MODE = 18;
    static final int IC_ROTATION_LOCK = 19;
    static final int IC_FLASHLIGHT = 20;
    static final int IC_LOCATION = 21;
    static final int IC_SOUND_WAVE = 22;
    static final int IC_HOTSPOT = 23;
    static final int IC_NIGHT_SHIFT = 24;
    static final int IC_TRUE_TONE = 25;
    static final int IC_VPN_KEY = 26;
    static final int IC_SETTINGS = 27;
    static final int IC_PERF_BOLT = 28;
    static final int IC_SHIELD = 29;
    static final int IC_HEART = 30;
    static final int IC_MINUS = 31;

    static int dp(Context ctx, float v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }

    static float dpf(Context ctx, float v) {
        return v * ctx.getResources().getDisplayMetrics().density;
    }

    static void attachSpringPress(View v) {
        v.setOnTouchListener((view, ev) -> {
            int a = ev.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) {
                view.animate().scaleX(0.93f).scaleY(0.93f).setDuration(90).start();
            } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                view.animate().scaleX(1f).scaleY(1f).setDuration(140).start();
            }
            return false;
        });
    }

    static final class LiquidGlassDrawable extends Drawable {
        private final float mDensity;
        private final float mRadiusDp;
        private final boolean mOval;
        private int mFillColor;
        private boolean mActiveSolid;
        private boolean mEditMode;
        private final Paint mFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mSheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mRimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mHandlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF mRect = new RectF();
        private final RectF mArcRect = new RectF();

        LiquidGlassDrawable(Context ctx, float radiusDp, boolean oval, int fillColor, boolean activeSolid) {
            mDensity = ctx.getResources().getDisplayMetrics().density;
            mRadiusDp = radiusDp;
            mOval = oval;
            mFillColor = fillColor;
            mActiveSolid = activeSolid;
            mFillPaint.setStyle(Paint.Style.FILL);
            mSheenPaint.setStyle(Paint.Style.FILL);
            mRimPaint.setStyle(Paint.Style.STROKE);
            mRimPaint.setStrokeWidth(1.0f * mDensity);
            mHandlePaint.setStyle(Paint.Style.STROKE);
            mHandlePaint.setStrokeWidth(2.6f * mDensity);
            mHandlePaint.setStrokeCap(Paint.Cap.ROUND);
            mHandlePaint.setColor(0xEEFFFFFF);
        }

        void setStateColor(int fillColor, boolean activeSolid) {
            mFillColor = fillColor;
            mActiveSolid = activeSolid;
            invalidateSelf();
        }

        void setEditMode(boolean editMode) {
            if (mEditMode != editMode) {
                mEditMode = editMode;
                invalidateSelf();
            }
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            if (b.isEmpty()) return;
            float inset = 0.6f * mDensity;
            mRect.set(b.left + inset, b.top + inset, b.right - inset, b.bottom - inset);
            float r = mOval ? Math.min(mRect.width(), mRect.height()) * 0.5f : mRadiusDp * mDensity;

            mFillPaint.setColor(mFillColor);
            if (mOval) {
                canvas.drawOval(mRect, mFillPaint);
            } else {
                canvas.drawRoundRect(mRect, r, r, mFillPaint);
            }

            if (!mActiveSolid) {
                mSheenPaint.setShader(new LinearGradient(
                        mRect.left, mRect.top, mRect.right, mRect.bottom,
                        new int[]{0x24FFFFFF, 0x08FFFFFF, 0x16FFFFFF},
                        new float[]{0f, 0.5f, 1f},
                        Shader.TileMode.CLAMP));
                if (mOval) {
                    canvas.drawOval(mRect, mSheenPaint);
                } else {
                    canvas.drawRoundRect(mRect, r, r, mSheenPaint);
                }

                mRimPaint.setShader(new LinearGradient(
                        mRect.left, mRect.top, mRect.right, mRect.bottom,
                        new int[]{0x5CFFFFFF, 0x1EFFFFFF, 0x42FFFFFF},
                        new float[]{0f, 0.5f, 1f},
                        Shader.TileMode.CLAMP));
                if (mOval) {
                    canvas.drawOval(mRect, mRimPaint);
                } else {
                    canvas.drawRoundRect(mRect, r, r, mRimPaint);
                }
            }

            if (mEditMode) {
                float arcR = Math.min(r, 16f * mDensity);
                float pad = 3.5f * mDensity;
                mArcRect.set(mRect.right - arcR * 2f - pad, mRect.bottom - arcR * 2f - pad,
                        mRect.right - pad, mRect.bottom - pad);
                canvas.drawArc(mArcRect, 20f, 52f, false, mHandlePaint);
            }
        }

        @Override public void setAlpha(int a) { mFillPaint.setAlpha(a); }
        @Override public void setColorFilter(ColorFilter cf) { mFillPaint.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    static final class GlyphDrawable extends Drawable {
        private int mId;
        private int mColor;
        private final Paint mStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mFill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path mPath = new Path();

        GlyphDrawable(int id, int color) {
            mId = id;
            mColor = color;
            mStroke.setStyle(Paint.Style.STROKE);
            mStroke.setStrokeCap(Paint.Cap.ROUND);
            mStroke.setStrokeJoin(Paint.Join.ROUND);
            mFill.setStyle(Paint.Style.FILL);
        }

        void setGlyphId(int id) {
            if (mId != id) {
                mId = id;
                invalidateSelf();
            }
        }

        void setGlyphColor(int color) {
            if (mColor != color) {
                mColor = color;
                invalidateSelf();
            }
        }

        @Override
        public void draw(Canvas c) {
            Rect b = getBounds();
            if (b.isEmpty()) return;
            float s = Math.min(b.width(), b.height()) / 24f;
            c.save();
            c.translate(b.centerX() - 12f * s, b.centerY() - 12f * s);
            c.scale(s, s);

            mStroke.setColor(mColor);
            mStroke.setStrokeWidth(2.0f);
            mFill.setColor(mColor);
            mPath.reset();

            switch (mId) {
                case IC_PLUS:
                    c.drawLine(12, 5.5f, 12, 18.5f, mStroke);
                    c.drawLine(5.5f, 12, 18.5f, 12, mStroke);
                    break;
                case IC_MINUS:
                    mStroke.setStrokeWidth(2.5f);
                    c.drawLine(6.5f, 12, 17.5f, 12, mStroke);
                    break;
                case IC_POWER:
                    c.drawArc(new RectF(5.5f, 5.5f, 18.5f, 18.5f), -58f, 296f, false, mStroke);
                    c.drawLine(12, 4.0f, 12, 11.5f, mStroke);
                    break;
                case IC_AIRPLANE:
                    mPath.moveTo(21, 13.5f); mPath.lineTo(21, 11.5f); mPath.lineTo(13.5f, 8.8f);
                    mPath.lineTo(13.5f, 3.8f); mPath.cubicTo(13.5f, 2.7f, 12.8f, 2f, 12, 2f);
                    mPath.cubicTo(11.2f, 2f, 10.5f, 2.7f, 10.5f, 3.8f);
                    mPath.lineTo(10.5f, 8.8f); mPath.lineTo(3, 11.5f); mPath.lineTo(3, 13.5f);
                    mPath.lineTo(10.5f, 12.2f); mPath.lineTo(10.5f, 17.6f); mPath.lineTo(8.2f, 19.3f);
                    mPath.lineTo(8.2f, 21f); mPath.lineTo(12, 20f); mPath.lineTo(15.8f, 21f);
                    mPath.lineTo(15.8f, 19.3f); mPath.lineTo(13.5f, 17.6f); mPath.lineTo(13.5f, 12.2f);
                    mPath.close();
                    c.drawPath(mPath, mFill);
                    break;
                case IC_CELLULAR:
                    c.drawCircle(12, 10.5f, 1.8f, mFill);
                    mStroke.setStrokeWidth(2.1f);
                    c.drawLine(12, 12.2f, 12, 20f, mStroke);
                    mStroke.setStrokeWidth(1.8f);
                    c.drawArc(new RectF(7.2f, 5.7f, 16.8f, 15.3f), 140f, 80f, false, mStroke);
                    c.drawArc(new RectF(7.2f, 5.7f, 16.8f, 15.3f), -40f, 80f, false, mStroke);
                    c.drawArc(new RectF(3.6f, 2.5f, 20.4f, 18.5f), 145f, 70f, false, mStroke);
                    c.drawArc(new RectF(3.6f, 2.5f, 20.4f, 18.5f), -35f, 70f, false, mStroke);
                    break;
                case IC_WIFI:
                    mStroke.setStrokeWidth(2.35f);
                    mStroke.setStrokeCap(Paint.Cap.ROUND);
                    c.drawArc(new RectF(-0.6f, 7.0f, 24.6f, 32.2f), -137f, 94f, false, mStroke);
                    c.drawArc(new RectF(3.9f, 11.5f, 20.1f, 27.7f), -137f, 94f, false, mStroke);
                    mPath.moveTo(12.0f, 20.0f);
                    mPath.lineTo(8.5f, 16.6f);
                    mPath.arcTo(new RectF(7.1f, 14.9f, 16.9f, 24.7f), -135f, 90f, false);
                    mPath.close();
                    c.drawPath(mPath, mFill);
                    break;
                case IC_BLUETOOTH:
                    mStroke.setStrokeWidth(1.9f);
                    mPath.moveTo(7.5f, 7.5f); mPath.lineTo(16.5f, 16.0f); mPath.lineTo(12, 20.2f);
                    mPath.lineTo(12, 3.8f); mPath.lineTo(16.5f, 8.0f); mPath.lineTo(7.5f, 16.5f);
                    c.drawPath(mPath, mStroke);
                    break;
                case IC_MUSIC:
                    c.drawCircle(8.5f, 17.5f, 2.7f, mFill);
                    c.drawCircle(17.0f, 15.8f, 2.7f, mFill);
                    mPath.moveTo(10.5f, 17.5f); mPath.lineTo(10.5f, 6.2f); mPath.lineTo(19.0f, 4.4f);
                    mPath.lineTo(19.0f, 15.8f); mPath.lineTo(17.0f, 15.8f); mPath.lineTo(17.0f, 7.2f);
                    mPath.lineTo(12.5f, 8.2f); mPath.lineTo(12.5f, 17.5f); mPath.close();
                    c.drawPath(mPath, mFill);
                    break;
                case IC_AIRPLAY:
                    mStroke.setStrokeWidth(1.7f);
                    c.drawRoundRect(new RectF(3.5f, 5.0f, 20.5f, 15.8f), 2.0f, 2.0f, mStroke);
                    mPath.moveTo(12, 13.8f); mPath.lineTo(7.5f, 19.5f); mPath.lineTo(16.5f, 19.5f); mPath.close();
                    c.drawPath(mPath, mFill);
                    break;
                case IC_PREV:
                    mPath.moveTo(11.5f, 12f); mPath.lineTo(19.5f, 7.2f); mPath.lineTo(19.5f, 16.8f); mPath.close();
                    mPath.moveTo(4.0f, 12f); mPath.lineTo(12.0f, 7.2f); mPath.lineTo(12.0f, 16.8f); mPath.close();
                    c.drawPath(mPath, mFill);
                    break;
                case IC_NEXT:
                    mPath.moveTo(12.5f, 12f); mPath.lineTo(4.5f, 7.2f); mPath.lineTo(4.5f, 16.8f); mPath.close();
                    mPath.moveTo(20.0f, 12f); mPath.lineTo(12.0f, 7.2f); mPath.lineTo(12.0f, 16.8f); mPath.close();
                    c.drawPath(mPath, mFill);
                    break;
                case IC_PLAY:
                    mPath.moveTo(7.5f, 5.2f); mPath.lineTo(19.2f, 12f); mPath.lineTo(7.5f, 18.8f); mPath.close();
                    c.drawPath(mPath, mFill);
                    break;
                case IC_PAUSE:
                    c.drawRoundRect(new RectF(6.5f, 5.5f, 10.2f, 18.5f), 1.2f, 1.2f, mFill);
                    c.drawRoundRect(new RectF(13.8f, 5.5f, 17.5f, 18.5f), 1.2f, 1.2f, mFill);
                    break;
                case IC_MOON:
                    mPath.moveTo(15.2f, 4.2f);
                    mPath.cubicTo(10.0f, 4.8f, 6.2f, 9.2f, 6.8f, 14.4f);
                    mPath.cubicTo(7.4f, 19.2f, 11.8f, 21.6f, 16.8f, 19.8f);
                    mPath.cubicTo(18.0f, 19.4f, 19.1f, 18.6f, 19.8f, 17.6f);
                    mPath.cubicTo(14.5f, 18.4f, 10.8f, 14.2f, 12.2f, 8.8f);
                    mPath.cubicTo(12.7f, 6.8f, 13.8f, 5.2f, 15.2f, 4.2f);
                    mPath.close();
                    c.drawPath(mPath, mFill);
                    break;
                case IC_BATTERY_SAVER:
                    mStroke.setStrokeWidth(1.6f);
                    c.drawRoundRect(new RectF(2.8f, 7.2f, 19.4f, 16.8f), 2.2f, 2.2f, mStroke);
                    c.drawRoundRect(new RectF(20.5f, 10.0f, 22.0f, 14.0f), 0.7f, 0.7f, mFill);
                    c.drawRoundRect(new RectF(4.8f, 9.2f, 13.5f, 14.8f), 1.0f, 1.0f, mFill);
                    break;
                case IC_SCREEN_MIRROR:
                    c.drawRoundRect(new RectF(3.5f, 4.8f, 15.5f, 15.2f), 2.4f, 2.4f, mFill);
                    c.drawRoundRect(new RectF(8.5f, 8.8f, 20.5f, 19.2f), 2.4f, 2.4f, mFill);
                    break;
                case IC_VOLUME:
                    mPath.moveTo(4.2f, 9.5f); mPath.lineTo(8.2f, 9.5f); mPath.lineTo(13.2f, 5.4f);
                    mPath.lineTo(13.2f, 18.6f); mPath.lineTo(8.2f, 14.5f); mPath.lineTo(4.2f, 14.5f);
                    mPath.close();
                    c.drawPath(mPath, mFill);
                    mStroke.setStrokeWidth(1.9f);
                    c.drawArc(new RectF(13.8f, 8.2f, 18.2f, 15.8f), -50f, 100f, false, mStroke);
                    break;
                case IC_SOUND_WAVE:
                    mPath.moveTo(3.5f, 9.5f); mPath.lineTo(7.4f, 9.5f); mPath.lineTo(12.2f, 5.4f);
                    mPath.lineTo(12.2f, 18.6f); mPath.lineTo(7.4f, 14.5f); mPath.lineTo(3.5f, 14.5f);
                    mPath.close();
                    c.drawPath(mPath, mFill);
                    mStroke.setStrokeWidth(1.8f);
                    c.drawArc(new RectF(13.0f, 8.5f, 16.8f, 15.5f), -50f, 100f, false, mStroke);
                    c.drawArc(new RectF(15.2f, 6.2f, 20.8f, 17.8f), -52f, 104f, false, mStroke);
                    break;
                case IC_SUN:
                    c.drawCircle(12, 12, 4.1f, mFill);
                    mStroke.setStrokeWidth(2.1f);
                    for (int i = 0; i < 8; i++) {
                        double rad = Math.toRadians(i * 45.0);
                        float x1 = 12f + (float) (Math.cos(rad) * 6.8f);
                        float y1 = 12f + (float) (Math.sin(rad) * 6.8f);
                        float x2 = 12f + (float) (Math.cos(rad) * 9.3f);
                        float y2 = 12f + (float) (Math.sin(rad) * 9.3f);
                        c.drawLine(x1, y1, x2, y2, mStroke);
                    }
                    break;
                case IC_DARK_MODE:
                    mStroke.setStrokeWidth(2.0f);
                    c.drawCircle(12, 12, 8.2f, mStroke);
                    c.drawArc(new RectF(3.8f, 3.8f, 20.2f, 20.2f), -90f, 180f, true, mFill);
                    break;
                case IC_ROTATION_LOCK:
                    mStroke.setStrokeWidth(1.9f);
                    c.drawArc(new RectF(4.2f, 4.2f, 19.8f, 19.8f), -40f, 280f, false, mStroke);
                    mPath.moveTo(16.5f, 4.5f); mPath.lineTo(19.6f, 7.6f); mPath.lineTo(15.2f, 8.5f); mPath.close();
                    c.drawPath(mPath, mFill);
                    c.drawRoundRect(new RectF(9.2f, 11.4f, 14.8f, 15.8f), 1.0f, 1.0f, mFill);
                    mStroke.setStrokeWidth(1.5f);
                    c.drawArc(new RectF(10.2f, 8.6f, 13.8f, 12.2f), 180f, 180f, false, mStroke);
                    break;
                case IC_FLASHLIGHT:
                    c.save();
                    c.rotate(45f, 12f, 12f);
                    c.drawRoundRect(new RectF(9.6f, 3.5f, 14.4f, 7.2f), 1.0f, 1.0f, mFill);
                    mPath.moveTo(9.6f, 7.8f); mPath.lineTo(14.4f, 7.8f); mPath.lineTo(13.5f, 10.2f);
                    mPath.lineTo(13.5f, 20.0f); mPath.lineTo(10.5f, 20.0f); mPath.lineTo(10.5f, 10.2f);
                    mPath.close();
                    c.drawPath(mPath, mFill);
                    c.restore();
                    break;
                case IC_LOCATION:
                    mPath.moveTo(20.0f, 4.2f); mPath.lineTo(3.8f, 11.0f); mPath.lineTo(11.3f, 12.7f);
                    mPath.lineTo(13.0f, 20.2f); mPath.close();
                    c.drawPath(mPath, mFill);
                    break;
                case IC_HOTSPOT:
                    mStroke.setStrokeWidth(2.2f);
                    c.drawRoundRect(new RectF(3.5f, 8.6f, 13.6f, 15.4f), 3.4f, 3.4f, mStroke);
                    c.drawRoundRect(new RectF(10.4f, 8.6f, 20.5f, 15.4f), 3.4f, 3.4f, mStroke);
                    break;
                case IC_NIGHT_SHIFT:
                    // Crisp crescent moon + two small sparkles (Ref f83c6a33 center button)
                    mPath.moveTo(15.6f, 15.6f);
                    mPath.cubicTo(11.4f, 16.0f, 8.2f, 12.6f, 9.2f, 8.2f);
                    mPath.cubicTo(9.5f, 7.1f, 10.1f, 6.1f, 11.0f, 5.4f);
                    mPath.cubicTo(7.1f, 5.7f, 4.4f, 9.2f, 5.0f, 13.2f);
                    mPath.cubicTo(5.6f, 17.0f, 9.2f, 19.6f, 13.1f, 18.8f);
                    mPath.cubicTo(14.5f, 18.5f, 15.7f, 17.7f, 16.6f, 16.5f);
                    mPath.cubicTo(16.2f, 16.0f, 15.9f, 15.7f, 15.6f, 15.6f);
                    mPath.close();
                    c.drawPath(mPath, mFill);
                    // Small sparkle star 1 (top-right)
                    mPath.reset();
                    mPath.moveTo(15.5f, 6.0f); mPath.lineTo(16.1f, 7.4f); mPath.lineTo(17.5f, 8.0f);
                    mPath.lineTo(16.1f, 8.6f); mPath.lineTo(15.5f, 10.0f); mPath.lineTo(14.9f, 8.6f);
                    mPath.lineTo(13.5f, 8.0f); mPath.lineTo(14.9f, 7.4f); mPath.close();
                    c.drawPath(mPath, mFill);
                    // Tiny sparkle star 2
                    mPath.reset();
                    mPath.moveTo(18.6f, 10.2f); mPath.lineTo(19.0f, 11.1f); mPath.lineTo(19.9f, 11.5f);
                    mPath.lineTo(19.0f, 11.9f); mPath.lineTo(18.6f, 12.8f); mPath.lineTo(18.2f, 11.9f);
                    mPath.lineTo(17.3f, 11.5f); mPath.lineTo(18.2f, 11.1f); mPath.close();
                    c.drawPath(mPath, mFill);
                    break;
                case IC_TRUE_TONE:
                    // Crisp 8-point Auto-Brightness star-sun with half-filled center circle (Ref f83c6a33 right button)
                    mPath.reset();
                    for (int k = 0; k < 16; k++) {
                        double ang = Math.toRadians(k * 22.5 - 90.0);
                        float rad = (k % 2 == 0) ? 9.4f : 6.7f;
                        float px = 12f + (float) (Math.cos(ang) * rad);
                        float py = 12f + (float) (Math.sin(ang) * rad);
                        if (k == 0) mPath.moveTo(px, py); else mPath.lineTo(px, py);
                    }
                    mPath.close();
                    // Cut out center circle and keep right half solid via EVEN_ODD fill
                    mPath.setFillType(Path.FillType.EVEN_ODD);
                    mPath.addCircle(12f, 12f, 4.4f, Path.Direction.CW);
                    c.drawPath(mPath, mFill);
                    mPath.setFillType(Path.FillType.WINDING);
                    mPath.reset();
                    mPath.addArc(8.2f, 8.2f, 15.8f, 15.8f, -90f, 180f);
                    mPath.close();
                    c.drawPath(mPath, mFill);
                    break;
                case IC_VPN_KEY:
                    c.save();
                    c.rotate(-45f, 12f, 12f);
                    mStroke.setStrokeWidth(2.2f);
                    c.drawCircle(7.5f, 12f, 3.3f, mStroke);
                    c.drawLine(10.8f, 12f, 20.0f, 12f, mStroke);
                    c.drawLine(16.8f, 12f, 16.8f, 15.2f, mStroke);
                    c.drawLine(19.5f, 12f, 19.5f, 14.8f, mStroke);
                    c.restore();
                    break;
                case IC_SETTINGS:
                    mStroke.setStrokeWidth(2.0f);
                    c.drawCircle(12, 12, 3.2f, mStroke);
                    c.drawCircle(12, 12, 7.2f, mStroke);
                    break;
                case IC_PERF_BOLT:
                    mPath.moveTo(13.5f, 3.0f); mPath.lineTo(6.2f, 13.0f); mPath.lineTo(11.4f, 13.0f);
                    mPath.lineTo(10.2f, 21.0f); mPath.lineTo(17.8f, 10.8f); mPath.lineTo(12.6f, 10.8f);
                    mPath.close();
                    c.drawPath(mPath, mFill);
                    break;
                case IC_SHIELD:
                    mStroke.setStrokeWidth(2.0f);
                    mPath.moveTo(12, 3.5f); mPath.lineTo(5.0f, 6.2f); mPath.lineTo(5.0f, 12.0f);
                    mPath.cubicTo(5.0f, 16.2f, 8.2f, 19.5f, 12, 20.8f);
                    mPath.cubicTo(15.8f, 19.5f, 19.0f, 16.2f, 19.0f, 12.0f);
                    mPath.lineTo(19.0f, 6.2f); mPath.close();
                    c.drawPath(mPath, mStroke);
                    mPath.reset();
                    mPath.moveTo(8.8f, 12.2f); mPath.lineTo(11.2f, 14.6f); mPath.lineTo(15.6f, 9.6f);
                    c.drawPath(mPath, mStroke);
                    break;
                case IC_HEART:
                    mPath.moveTo(12, 19.6f);
                    mPath.cubicTo(5.2f, 14.8f, 3.2f, 11.2f, 3.2f, 8.2f);
                    mPath.cubicTo(3.2f, 5.6f, 5.3f, 3.8f, 7.8f, 3.8f);
                    mPath.cubicTo(9.6f, 3.8f, 11.1f, 4.8f, 12, 6.2f);
                    mPath.cubicTo(12.9f, 4.8f, 14.4f, 3.8f, 16.2f, 3.8f);
                    mPath.cubicTo(18.7f, 3.8f, 20.8f, 5.6f, 20.8f, 8.2f);
                    mPath.cubicTo(20.8f, 11.2f, 18.8f, 14.8f, 12, 19.6f);
                    mPath.close();
                    c.drawPath(mPath, mFill);
                    break;
            }
            c.restore();
        }

        @Override public void setAlpha(int a) { mStroke.setAlpha(a); mFill.setAlpha(a); }
        @Override public void setColorFilter(ColorFilter cf) { mStroke.setColorFilter(cf); mFill.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
