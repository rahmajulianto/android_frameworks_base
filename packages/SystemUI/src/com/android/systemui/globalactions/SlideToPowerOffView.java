/*
 * Copyright (C) 2020 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.systemui.globalactions;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.util.MathUtils;
import android.util.TypedValue;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.animation.LinearInterpolator;
import android.widget.Button;

import com.android.systemui.Interpolators;
import com.android.systemui.R;
import com.android.systemui.qs.ios.IosGlassCard;

/**
 * Glass capsule with a knob that clicks once it is dragged to the other end. A plain tap does
 * nothing; accessibility services and keyboards use the click action.
 */
public class SlideToPowerOffView extends View {
    private static final float KNOB_INSET_DP = 5f;
    private static final float GRAB_SLOP_DP = 12f;
    private static final float TEXT_MARGIN_DP = 12f;
    private static final float TEXT_SP = 20f;
    private static final float SHIMMER_DP = 96f;
    private static final float CORNER_DP = 39f;
    private static final float END = 0.98f;
    private static final int INK = 0xFF06101C;
    private static final int RED = 0xFFEB1416;
    private static final long SHIMMER_MS = 2600;
    private static final long SPRING_BACK_MS = 380;

    private final float mDensity;
    private final Paint mKnobPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mSymbolPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF mArc = new RectF();
    private final Matrix mShimmerMatrix = new Matrix();
    private final Shader mShimmer;
    private final ValueAnimator mShimmerAnimator = ValueAnimator.ofFloat(0f, 1f);
    private final String mText;

    private ValueAnimator mSpringBack;
    private float mTextWidth;
    private float mProgress;
    private float mGrabOffset;
    private int mPointerId = MotionEvent.INVALID_POINTER_ID;
    private boolean mDone;

    public SlideToPowerOffView(Context context, AttributeSet attrs) {
        super(context, attrs);
        mDensity = getResources().getDisplayMetrics().density;
        mText = context.getString(R.string.power_menu_slide_to_power_off);
        mKnobPaint.setColor(Color.WHITE);
        mSymbolPaint.setColor(RED);
        mSymbolPaint.setStyle(Paint.Style.STROKE);
        mSymbolPaint.setStrokeCap(Paint.Cap.ROUND);
        mSymbolPaint.setStrokeWidth(2.7f * mDensity);
        mTextPaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        mShimmer = new LinearGradient(0, 0, SHIMMER_DP * mDensity, 0,
                new int[] {INK, Color.WHITE, INK}, null, Shader.TileMode.CLAMP);
        mTextPaint.setShader(mShimmer);
        mShimmerAnimator.setDuration(SHIMMER_MS);
        mShimmerAnimator.setInterpolator(new LinearInterpolator());
        mShimmerAnimator.setRepeatCount(ValueAnimator.INFINITE);
        mShimmerAnimator.addUpdateListener(animation -> invalidate());
        setBackground(new IosGlassCard(context, CORNER_DP, IosGlassCard.FILM_BRIGHT));
        setFocusable(true);
    }

    private boolean isRtl() {
        return getLayoutDirection() == LAYOUT_DIRECTION_RTL;
    }

    private float knobRadius() {
        return getHeight() / 2f - KNOB_INSET_DP * mDensity;
    }

    private float travel() {
        return Math.max(1, getWidth() - getHeight());
    }

    private float knobX() {
        float x = getHeight() / 2f + mProgress * travel();
        return isRtl() ? getWidth() - x : x;
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        float size = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, TEXT_SP,
                getResources().getDisplayMetrics());
        mTextPaint.setTextSize(size);
        mTextWidth = mTextPaint.measureText(mText);
        float room = w - h - 2 * TEXT_MARGIN_DP * mDensity;
        if (room > 0 && mTextWidth > room) {
            mTextPaint.setTextSize(size * room / mTextWidth);
            mTextWidth = mTextPaint.measureText(mText);
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float knobX = knobX();
        float centerY = getHeight() / 2f;
        drawText(canvas, knobX, centerY);

        canvas.drawCircle(knobX, centerY, knobRadius(), mKnobPaint);
        float radius = 9.9f * mDensity;
        float symbolY = centerY - 1.6f * mDensity;
        mArc.set(knobX - radius, symbolY - radius, knobX + radius, symbolY + radius);
        canvas.drawArc(mArc, -41f, 262f, false, mSymbolPaint);
        canvas.drawLine(knobX, symbolY - 10.4f * mDensity, knobX, symbolY, mSymbolPaint);
    }

    private void drawText(Canvas canvas, float knobX, float centerY) {
        float visible = 1f - 1.8f * mProgress;
        if (visible <= 0f) return;
        boolean rtl = isRtl();
        float rest = getHeight() - KNOB_INSET_DP * mDensity;
        float left = (getWidth() + (rtl ? -rest : rest) - mTextWidth) / 2f;
        float band = SHIMMER_DP * mDensity;
        // The light pauses for a moment before it runs again.
        float run = Math.min(1f, mShimmerAnimator.getAnimatedFraction() / 0.8f);
        if (!mShimmerAnimator.isRunning()) run = 1f;
        if (rtl) run = 1f - run;
        mShimmerMatrix.setTranslate(left - band + run * (mTextWidth + band), 0);
        mShimmer.setLocalMatrix(mShimmerMatrix);
        mTextPaint.setAlpha(Math.round(255 * visible));
        canvas.save();
        // The text disappears under the knob.
        canvas.clipRect(rtl ? 0 : knobX, 0, rtl ? knobX : getWidth(), getHeight());
        canvas.drawText(mText, left,
                centerY - (mTextPaint.ascent() + mTextPaint.descent()) / 2f, mTextPaint);
        canvas.restore();
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                float offset = event.getX() - knobX();
                if (!mDone && Math.abs(offset) <= knobRadius() + GRAB_SLOP_DP * mDensity) {
                    if (mSpringBack != null) mSpringBack.cancel();
                    mPointerId = event.getPointerId(0);
                    mGrabOffset = event.getX() - knobX();
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
                break;
            case MotionEvent.ACTION_MOVE:
                int index = event.findPointerIndex(mPointerId);
                if (mPointerId == MotionEvent.INVALID_POINTER_ID || index < 0) break;
                float x = event.getX(index) - mGrabOffset;
                if (isRtl()) x = getWidth() - x;
                setProgress((x - getHeight() / 2f) / travel());
                if (mProgress >= END) {
                    mPointerId = MotionEvent.INVALID_POINTER_ID;
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    performClick();
                }
                break;
            case MotionEvent.ACTION_POINTER_UP:
                if (event.getPointerId(event.getActionIndex()) == mPointerId) springBack();
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (mPointerId != MotionEvent.INVALID_POINTER_ID) springBack();
                break;
        }
        return true;
    }

    @Override
    public boolean performClick() {
        if (mDone) return true;
        mDone = true;
        setProgress(1f);
        return super.performClick();
    }

    private void setProgress(float progress) {
        mProgress = MathUtils.constrain(progress, 0f, 1f);
        invalidate();
    }

    private void springBack() {
        mPointerId = MotionEvent.INVALID_POINTER_ID;
        final float from = mProgress;
        if (from == 0f) return;
        mSpringBack = ValueAnimator.ofFloat(0f, 1f);
        mSpringBack.setDuration(SPRING_BACK_MS);
        mSpringBack.setInterpolator(Interpolators.LINEAR_OUT_SLOW_IN);
        mSpringBack.addUpdateListener(
                animation -> setProgress(from * (1f - animation.getAnimatedFraction())));
        mSpringBack.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                mSpringBack = null;
            }
        });
        mSpringBack.start();
    }

    @Override
    public void onVisibilityAggregated(boolean isVisible) {
        super.onVisibilityAggregated(isVisible);
        // Without system animations the text just stays dark.
        if (isVisible && ValueAnimator.areAnimatorsEnabled()) {
            if (!mShimmerAnimator.isStarted()) mShimmerAnimator.start();
        } else {
            mShimmerAnimator.cancel();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        mShimmerAnimator.cancel();
        if (mSpringBack != null) mSpringBack.cancel();
    }

    @Override
    public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setClassName(Button.class.getName());
    }
}
