/*
 * Copyright (C) 2018 The Android Open Source Project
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

package com.android.systemui.statusbar;

import static com.android.systemui.plugins.DarkIconDispatcher.getTint;
import static com.android.systemui.statusbar.StatusBarIconView.STATE_DOT;
import static com.android.systemui.statusbar.StatusBarIconView.STATE_HIDDEN;
import static com.android.systemui.statusbar.StatusBarIconView.STATE_ICON;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;

import com.android.systemui.R;
import com.android.systemui.plugins.DarkIconDispatcher.DarkReceiver;
import com.android.systemui.statusbar.phone.StatusBarSignalPolicy.WifiIconState;

public class StatusBarWifiView extends FrameLayout implements DarkReceiver,
        StatusIconDisplayable {
    private static final String TAG = "StatusBarWifiView";

    private StatusBarIconView mDotView;
    private LinearLayout mWifiGroup;
    private ImageView mWifiIcon;
    private ImageView mIn;
    private ImageView mOut;
    private View mInoutContainer;
    private View mSignalSpacer;
    private View mAirplaneSpacer;
    private WifiIconState mState;
    private String mSlot;
    private int mVisibleState = -1;
    private IosWifiDrawable mIosWifiDrawable;

    private static final class IosWifiDrawable extends Drawable {
        private static final int XMAS_PINE = 0xFF1E7A44;
        private static final int XMAS_PINE_BRIGHT = 0xFF228B4E;
        private static final int XMAS_RED = 0xFFDC2626;
        private static final int XMAS_GOLD = 0xFFF6C945;
        private static final int XMAS_SNOW = 0xFFFFFFFF;
        private static final float[] ARC_FACTORS = new float[] { 0.28f, 0.47f, 0.66f };
        private static final int[] ARC_COLORS = new int[] { XMAS_PINE_BRIGHT, XMAS_RED, XMAS_PINE };

        private final Paint mArcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mRimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mDotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF mArcRect = new RectF();
        private final Path mStarPath = new Path();
        private final Path mLeafPath = new Path();
        private final int mSize;
        private int mColor = Color.WHITE;
        private int mLevel = 4;

        IosWifiDrawable(Context context) {
            mSize = context.getResources().getDimensionPixelSize(R.dimen.status_bar_icon_size);
            mArcPaint.setStyle(Paint.Style.STROKE);
            mArcPaint.setStrokeCap(Paint.Cap.ROUND);
            mRimPaint.setStyle(Paint.Style.STROKE);
            mRimPaint.setStrokeCap(Paint.Cap.ROUND);
            mDotPaint.setStyle(Paint.Style.FILL);
        }

        void setWifiLevel(int level) {
            if (mLevel != level) {
                mLevel = level;
                invalidateSelf();
            }
        }

        void setIconColor(int color) {
            if (mColor != color) {
                mColor = color;
                invalidateSelf();
            }
        }

        @Override
        public int getIntrinsicWidth() {
            return mSize;
        }

        @Override
        public int getIntrinsicHeight() {
            return mSize;
        }

        @Override
        public void draw(Canvas canvas) {
            final float w = getBounds().width();
            final float h = getBounds().height();
            if (w <= 0f || h <= 0f) return;

            final float cx = w * 0.48f;
            final float cy = h * 0.80f;
            final float strokeW = h * 0.125f;
            final int rawAlpha = Color.alpha(mColor);
            final int fullAlpha = rawAlpha > 0 ? Math.max(rawAlpha, 245) : 0;
            final int dimAlpha = Math.round(fullAlpha * 0.28f);
            final boolean isDarkBar = (Color.red(mColor) + Color.green(mColor) + Color.blue(mColor)) < 384;
            final int haloColor = isDarkBar ? 0x4D000000 : 0x55FFFFFF;

            // 3 concentric Christmas Pine / Crimson / Snow-dusted Wi-Fi arcs
            for (int i = 0; i < 3; i++) {
                float r = h * ARC_FACTORS[i];
                mArcRect.set(cx - r, cy - r, cx + r, cy + r);
                if (mLevel >= (i + 2)) {
                    mRimPaint.setStrokeWidth(strokeW + h * 0.045f);
                    mRimPaint.setColor(haloColor);
                    mRimPaint.setAlpha(Math.round(fullAlpha * 0.42f));
                    canvas.drawArc(mArcRect, -132f, 84f, false, mRimPaint);

                    mArcPaint.setStrokeWidth(strokeW);
                    mArcPaint.setColor(ARC_COLORS[i]);
                    mArcPaint.setAlpha(fullAlpha);
                    canvas.drawArc(mArcRect, -132f, 84f, false, mArcPaint);

                    // Crisp snow-white frost highlight along the crest of the outer arc
                    if (i == 2) {
                        mArcPaint.setStrokeWidth(strokeW * 0.36f);
                        mArcPaint.setColor(XMAS_SNOW);
                        mArcPaint.setAlpha(Math.round(fullAlpha * 0.88f));
                        canvas.drawArc(mArcRect, -118f, 44f, false, mArcPaint);
                    }
                } else {
                    mArcPaint.setStrokeWidth(strokeW);
                    mArcPaint.setColor(mColor);
                    mArcPaint.setAlpha(dimAlpha);
                    canvas.drawArc(mArcRect, -132f, 84f, false, mArcPaint);
                }
            }

            // Starlight Gold 4-point Bethlehem Star base emitter (level >= 1)
            final float sr = h * 0.145f;
            final float ir = sr * 0.38f;
            mStarPath.reset();
            mStarPath.moveTo(cx, cy - sr);
            mStarPath.lineTo(cx + ir, cy - ir);
            mStarPath.lineTo(cx + sr, cy);
            mStarPath.lineTo(cx + ir, cy + ir);
            mStarPath.lineTo(cx, cy + sr);
            mStarPath.lineTo(cx - ir, cy + ir);
            mStarPath.lineTo(cx - sr, cy);
            mStarPath.lineTo(cx - ir, cy - ir);
            mStarPath.close();

            if (mLevel >= 1) {
                mRimPaint.setStrokeWidth(Math.max(1.0f, h * 0.045f));
                mRimPaint.setColor(0xFFB45309);
                mRimPaint.setAlpha(fullAlpha);
                canvas.drawPath(mStarPath, mRimPaint);
                mDotPaint.setColor(XMAS_GOLD);
                mDotPaint.setAlpha(fullAlpha);
                canvas.drawPath(mStarPath, mDotPaint);
            } else {
                mDotPaint.setColor(mColor);
                mDotPaint.setAlpha(dimAlpha);
                canvas.drawPath(mStarPath, mDotPaint);
            }

            // Signature twin holly leaves + glossy crimson berry perched on right tip of outer arc
            if (mLevel >= 2) {
                final float rOut = h * ARC_FACTORS[2];
                final float hx = cx + rOut * 0.68f;
                final float hy = cy - rOut * 0.68f;
                final float lr = h * 0.12f;

                mLeafPath.reset();
                mLeafPath.moveTo(hx, hy);
                mLeafPath.quadTo(hx - lr * 1.1f, hy - lr * 1.25f, hx + lr * 0.25f, hy - lr * 1.35f);
                mLeafPath.quadTo(hx + lr * 0.65f, hy - lr * 0.55f, hx, hy);
                mLeafPath.moveTo(hx, hy);
                mLeafPath.quadTo(hx + lr * 1.35f, hy - lr * 0.75f, hx + lr * 1.45f, hy + lr * 0.35f);
                mLeafPath.quadTo(hx + lr * 0.55f, hy + lr * 0.55f, hx, hy);
                mLeafPath.close();

                mDotPaint.setColor(XMAS_PINE_BRIGHT);
                mDotPaint.setAlpha(fullAlpha);
                canvas.drawPath(mLeafPath, mDotPaint);

                final float br = Math.max(1.6f, h * 0.088f);
                mDotPaint.setColor(XMAS_RED);
                mDotPaint.setAlpha(fullAlpha);
                canvas.drawCircle(hx, hy, br, mDotPaint);

                mDotPaint.setColor(XMAS_SNOW);
                mDotPaint.setAlpha(Math.round(fullAlpha * 0.90f));
                canvas.drawCircle(hx - br * 0.32f, hy - br * 0.32f, br * 0.30f, mDotPaint);
            }
        }

        @Override
        public void setAlpha(int alpha) {
            mArcPaint.setAlpha(alpha);
            mDotPaint.setAlpha(alpha);
            invalidateSelf();
        }

        @Override
        public void setColorFilter(ColorFilter colorFilter) {
            mArcPaint.setColorFilter(colorFilter);
            mDotPaint.setColorFilter(colorFilter);
            invalidateSelf();
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    private static int resIdToWifiLevel(int resId) {
        if (resId == com.android.internal.R.drawable.ic_wifi_signal_0) return 0;
        if (resId == com.android.internal.R.drawable.ic_wifi_signal_1) return 1;
        if (resId == com.android.internal.R.drawable.ic_wifi_signal_2) return 2;
        if (resId == com.android.internal.R.drawable.ic_wifi_signal_3) return 3;
        if (resId == com.android.internal.R.drawable.ic_wifi_signal_4) return 4;
        return 4;
    }

    public static StatusBarWifiView fromContext(Context context, String slot) {
        LayoutInflater inflater = LayoutInflater.from(context);
        StatusBarWifiView v = (StatusBarWifiView) inflater.inflate(R.layout.status_bar_wifi_group, null);
        v.setSlot(slot);
        v.init();
        v.setVisibleState(STATE_ICON);
        return v;
    }

    public StatusBarWifiView(Context context) {
        super(context);
    }

    public StatusBarWifiView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public StatusBarWifiView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public StatusBarWifiView(Context context, AttributeSet attrs, int defStyleAttr,
            int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
    }

    public void setSlot(String slot) {
        mSlot = slot;
    }

    @Override
    public void setStaticDrawableColor(int color) {
        ColorStateList list = ColorStateList.valueOf(color);
        if (mIosWifiDrawable != null) {
            mIosWifiDrawable.setIconColor(color);
        }
        mIn.setImageTintList(list);
        mOut.setImageTintList(list);
        mDotView.setDecorColor(color);
    }

    @Override
    public void setDecorColor(int color) {
        mDotView.setDecorColor(color);
    }

    @Override
    public String getSlot() {
        return mSlot;
    }

    @Override
    public boolean isIconVisible() {
        return mState != null && mState.visible;
    }

    @Override
    public void setVisibleState(int state, boolean animate) {
        if (state == mVisibleState) {
            return;
        }
        mVisibleState = state;

        switch (state) {
            case STATE_ICON:
                mWifiGroup.setVisibility(View.VISIBLE);
                mDotView.setVisibility(View.GONE);
                break;
            case STATE_DOT:
                mWifiGroup.setVisibility(View.GONE);
                mDotView.setVisibility(View.VISIBLE);
                break;
            case STATE_HIDDEN:
            default:
                mWifiGroup.setVisibility(View.GONE);
                mDotView.setVisibility(View.GONE);
                break;
        }
    }

    @Override
    public int getVisibleState() {
        return mVisibleState;
    }

    @Override
    public void getDrawingRect(Rect outRect) {
        super.getDrawingRect(outRect);
        float translationX = getTranslationX();
        float translationY = getTranslationY();
        outRect.left += translationX;
        outRect.right += translationX;
        outRect.top += translationY;
        outRect.bottom += translationY;
    }

    private void init() {
        mWifiGroup = findViewById(R.id.wifi_group);
        mWifiIcon = findViewById(R.id.wifi_signal);
        mIn = findViewById(R.id.wifi_in);
        mOut = findViewById(R.id.wifi_out);
        mSignalSpacer = findViewById(R.id.wifi_signal_spacer);
        mAirplaneSpacer = findViewById(R.id.wifi_airplane_spacer);
        mInoutContainer = findViewById(R.id.inout_container);
        mIosWifiDrawable = new IosWifiDrawable(mContext);
        mWifiIcon.setImageTintList(null);
        mWifiIcon.setImageDrawable(mIosWifiDrawable);

        initDotView();
    }

    private void initDotView() {
        mDotView = new StatusBarIconView(mContext, mSlot, null);
        mDotView.setVisibleState(STATE_DOT);

        int width = mContext.getResources().getDimensionPixelSize(R.dimen.status_bar_icon_size);
        LayoutParams lp = new LayoutParams(width, width);
        lp.gravity = Gravity.CENTER_VERTICAL | Gravity.START;
        addView(mDotView, lp);
    }

    public void applyWifiState(WifiIconState state) {
        boolean requestLayout = false;

        if (state == null) {
            requestLayout = getVisibility() != View.GONE;
            setVisibility(View.GONE);
            mState = null;
        } else if (mState == null) {
            requestLayout = true;
            mState = state.copy();
            initViewState();
        } else if (!mState.equals(state)) {
            requestLayout = updateState(state.copy());
        }

        if (requestLayout) {
            requestLayout();
        }
    }

    private boolean updateState(WifiIconState state) {
        setContentDescription(state.contentDescription);
        if (mState.resId != state.resId && state.resId >= 0 && mIosWifiDrawable != null) {
            mIosWifiDrawable.setWifiLevel(resIdToWifiLevel(state.resId));
        }

        mIn.setVisibility(state.activityIn ? View.VISIBLE : View.GONE);
        mOut.setVisibility(state.activityOut ? View.VISIBLE : View.GONE);
        mInoutContainer.setVisibility(
                (state.activityIn || state.activityOut) ? View.VISIBLE : View.GONE);
        mAirplaneSpacer.setVisibility(state.airplaneSpacerVisible ? View.VISIBLE : View.GONE);
        mSignalSpacer.setVisibility(state.signalSpacerVisible ? View.VISIBLE : View.GONE);

        boolean needsLayout = state.activityIn != mState.activityIn
                || state.activityOut != mState.activityOut;

        if (mState.visible != state.visible) {
            needsLayout |= true;
            setVisibility(state.visible ? View.VISIBLE : View.GONE);
        }

        mState = state;
        return needsLayout;
    }

    private void initViewState() {
        setContentDescription(mState.contentDescription);
        if (mState.resId >= 0 && mIosWifiDrawable != null) {
            mIosWifiDrawable.setWifiLevel(resIdToWifiLevel(mState.resId));
        }

        mIn.setVisibility(mState.activityIn ? View.VISIBLE : View.GONE);
        mOut.setVisibility(mState.activityOut ? View.VISIBLE : View.GONE);
        mInoutContainer.setVisibility(
                (mState.activityIn || mState.activityOut) ? View.VISIBLE : View.GONE);
        mAirplaneSpacer.setVisibility(mState.airplaneSpacerVisible ? View.VISIBLE : View.GONE);
        mSignalSpacer.setVisibility(mState.signalSpacerVisible ? View.VISIBLE : View.GONE);
        setVisibility(mState.visible ? View.VISIBLE : View.GONE);
    }

    @Override
    public void onDarkChanged(Rect area, float darkIntensity, int tint) {
        int areaTint = getTint(area, this, tint);
        ColorStateList color = ColorStateList.valueOf(areaTint);
        if (mIosWifiDrawable != null) {
            mIosWifiDrawable.setIconColor(areaTint);
        }
        mIn.setImageTintList(color);
        mOut.setImageTintList(color);
        mDotView.setDecorColor(areaTint);
        mDotView.setIconColor(areaTint, false);
    }

    @Override
    public String toString() {
        return "StatusBarWifiView(slot=" + mSlot + " state=" + mState + ")";
    }
}
