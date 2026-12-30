/*
 * Copyright (C) 2019 The Android Open Source Project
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

package com.android.systemui.statusbar.phone;

import android.animation.ArgbEvaluator;
import android.annotation.ColorInt;
import android.content.ContentResolver;
import android.content.Context;
import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.RectF;
import android.graphics.LinearGradient;
import android.graphics.drawable.Drawable;
import android.provider.Settings;
import android.util.AttributeSet;
import android.view.ContextThemeWrapper;
import android.view.View;

import com.android.settingslib.Utils;
import com.android.systemui.R;

public class NavigationHandle extends View implements ButtonInterface {
    private float mDarkIntensity = -1;

    private final Paint mPaint = new Paint();
    private @ColorInt final int mLightColor;
    private @ColorInt final int mDarkColor;
    private final int mRadius;
    private final int mBottom;
    private final int mBaseWidth;

    private Resources mRes;
    private ContentResolver mResolver;

    public NavigationHandle(Context context) {
        this(context, null);
    }

    public NavigationHandle(Context context, AttributeSet attr) {
        super(context, attr);
        mRes = context.getResources();
        mResolver = context.getContentResolver();
        mRadius = mRes.getDimensionPixelSize(R.dimen.navigation_handle_radius);
        mBottom = mRes.getDimensionPixelSize(R.dimen.navigation_handle_bottom);
        mBaseWidth = mRes.getDimensionPixelSize(R.dimen.navigation_home_handle_width);

        final int dualToneDarkTheme = Utils.getThemeAttr(context, R.attr.darkIconTheme);
        final int dualToneLightTheme = Utils.getThemeAttr(context, R.attr.lightIconTheme);
        Context lightContext = new ContextThemeWrapper(context, dualToneLightTheme);
        Context darkContext = new ContextThemeWrapper(context, dualToneDarkTheme);
        mLightColor = Utils.getColorAttrDefaultColor(lightContext, R.attr.homeHandleColor);
        mDarkColor = Utils.getColorAttrDefaultColor(darkContext, R.attr.homeHandleColor);
        mPaint.setAntiAlias(true);
        setFocusable(false);
    }

    private final RectF mPillRect = new RectF();
    private final Paint mCandyPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mSheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mRimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int mCachedPillW = -1;
    private int mCachedPillH = -1;
    private int mCachedPillY = -1;

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);

        final int navHeight = getHeight();
        final int height = mRadius * 2;
        final int width = getWidth();
        if (width <= 0 || height <= 0) return;
        final int y = (navHeight - mBottom - height);

        if (width != mCachedPillW || height != mCachedPillH || y != mCachedPillY) {
            mCachedPillW = width;
            mCachedPillH = height;
            mCachedPillY = y;
            mPillRect.set(0f, y, width, y + height);
            final float period = Math.max(26f, height * 4.2f);
            final int[] colors = new int[] {
                0xFFD62828, 0xFFD62828,
                0xFFF5C542, 0xFFFFFFFF, 0xFFFFFFFF,
                0xFF1E7A44, 0xFF1E7A44,
                0xFFF5C542, 0xFFFFFFFF, 0xFFD62828
            };
            final float[] stops = new float[] {
                0.00f, 0.28f,
                0.31f, 0.34f, 0.54f,
                0.57f, 0.78f,
                0.81f, 0.85f, 1.00f
            };
            mCandyPaint.setShader(new LinearGradient(
                    0f, y + height, period * 0.72f, y - period * 0.28f,
                    colors, stops, Shader.TileMode.REPEAT));
            mSheenPaint.setShader(new LinearGradient(
                    0f, y, 0f, y + height,
                    0x55FFFFFF, 0x22000000, Shader.TileMode.CLAMP));
            mRimPaint.setStyle(Paint.Style.STROKE);
            mRimPaint.setStrokeWidth(1.5f);
        }

        canvas.drawRoundRect(mPillRect, mRadius, mRadius, mCandyPaint);
        canvas.drawRoundRect(mPillRect, mRadius, mRadius, mSheenPaint);
        mRimPaint.setColor(mDarkIntensity > 0.5f ? 0x997F1D1D : 0xCCF5C542);
        canvas.drawRoundRect(mPillRect, mRadius, mRadius, mRimPaint);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        setMeasuredDimension(getCustomWidth() + getPaddingLeft() + getPaddingRight(),
                getDefaultSize(getSuggestedMinimumHeight(), heightMeasureSpec));
    }

    @Override
    public void setImageDrawable(Drawable drawable) {
    }

    @Override
    public void abortCurrentGesture() {
    }

    @Override
    public void setVertical(boolean vertical) {
    }

    @Override
    public void setDarkIntensity(float intensity) {
        if (mDarkIntensity != intensity) {
            mPaint.setColor((int) ArgbEvaluator.getInstance().evaluate(intensity, mLightColor,
                    mDarkColor));
            mDarkIntensity = intensity;
            invalidate();
        }
    }

    @Override
    public void setDelayTouchFeedback(boolean shouldDelay) {
    }

    private int getCustomWidth() {
        int userSelection = Settings.System.getInt(mResolver,
                Settings.System.NAVIGATION_HANDLE_WIDTH, 1);
        if (userSelection == 1) {
            return mBaseWidth;
        } else if (userSelection == 2) {
            return (int) (1.33 * mBaseWidth);
        } else if (userSelection == 3) {
            return 2 * mBaseWidth;
        } else {
            return 0;
        }
    }
}
