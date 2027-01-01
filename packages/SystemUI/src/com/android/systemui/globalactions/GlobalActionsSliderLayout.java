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

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Rect;
import android.util.AttributeSet;
import android.view.DisplayCutout;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.ImageView;
import android.widget.TextView;

import com.android.systemui.R;
import com.android.systemui.qs.ios.IosGlassCard;

/**
 * Power menu with a slider for power off at the top, a cancel button at the bottom and a row with
 * all other actions in between.
 */
public class GlobalActionsSliderLayout extends GlobalActionsLayout {
    private static final int SLIDER_WIDTH_DP = 278;
    private static final int SLIDER_HEIGHT_DP = 78;
    private static final int SIDE_MARGIN_DP = 16;
    private static final float SLIDER_TOP = 0.14f;
    private static final float CANCEL_CENTER = 0.834f;

    private final float mDensity;
    private final Rect mInsets = new Rect();
    private final Rect mNewInsets = new Rect();
    private final int[] mLocation = new int[2];
    private View mSlider;
    private View mCancel;
    private GlobalActionsScrim mScrim;

    public GlobalActionsSliderLayout(Context context, AttributeSet attrs) {
        super(context, attrs);
        mDensity = getResources().getDisplayMetrics().density;
        // Only a large touch target for closing, the cancel button does the same.
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    private int dp(float value) {
        return Math.round(value * mDensity);
    }

    @Override
    protected void onFinishInflate() {
        super.onFinishInflate();
        mSlider = findViewById(R.id.global_actions_slider);
        mCancel = findViewById(R.id.global_actions_cancel);
        mSlider.setContentDescription(
                getContext().getString(com.android.internal.R.string.global_action_power_off));
    }

    @Override
    public void setOutsideTouchListener(OnClickListener onClickListener) {
        super.setOutsideTouchListener(onClickListener);
        mCancel.setOnClickListener(onClickListener);
    }

    /** Keeps the scrim clear below the slider. */
    void setScrim(GlobalActionsScrim scrim) {
        mScrim = scrim;
        updateScrim();
    }

    private void updateScrim() {
        if (mScrim == null) return;
        if (mSlider.getVisibility() != VISIBLE) {
            mScrim.setHole(0, 0, 0, 0);
            return;
        }
        getLocationInWindow(mLocation);
        float left = mLocation[0] + mSlider.getLeft();
        float top = mLocation[1] + mSlider.getTop();
        mScrim.setHole(left, top, left + mSlider.getWidth(), top + mSlider.getHeight());
    }

    @Override
    public void onUpdateList() {
        removeAllItems();
        ViewGroup list = getListView();
        boolean landscape = getResources().getConfiguration().orientation
                == Configuration.ORIENTATION_LANDSCAPE;
        int power = -1;
        for (int i = 0; i < mAdapter.getCount(); i++) {
            if (power < 0 && mAdapter.isPowerOff(i)) {
                power = i;
                continue;
            }
            View item = mAdapter.getView(i, null, list);
            styleItem(item, mAdapter.shouldBeSeparated(i), landscape);
            list.addView(item);
        }
        mSlider.setVisibility(power < 0 ? GONE : VISIBLE);
        if (power >= 0) {
            final int position = power;
            mSlider.setOnClickListener(v -> mAdapter.onClickItem(position));
        }
    }

    private void styleItem(View item, boolean emergency, boolean landscape) {
        View surface = item.findViewById(R.id.global_actions_glass);
        if (emergency) {
            surface.setBackgroundResource(R.drawable.ios_power_emergency);
            ImageView icon = item.findViewById(com.android.internal.R.id.icon);
            icon.setImageTintList(ColorStateList.valueOf(Color.WHITE));
        } else {
            surface.setBackground(
                    new IosGlassCard(getContext(), 30f, IosGlassCard.FILM_ON_DIM));
        }
        if (landscape) {
            TextView message = item.findViewById(com.android.internal.R.id.message);
            message.setMaxLines(1);
        }
    }

    @Override
    public WindowInsets onApplyWindowInsets(WindowInsets insets) {
        requestLayout();
        return super.onApplyWindowInsets(insets);
    }

    /** The part of the system bars and of the cutout that still overlaps this view. */
    private boolean updateInsets() {
        WindowInsets insets = getRootWindowInsets();
        if (insets == null) return false;
        mNewInsets.set(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
        DisplayCutout cutout = insets.getDisplayCutout();
        if (cutout != null) {
            mNewInsets.set(Math.max(mNewInsets.left, cutout.getSafeInsetLeft()),
                    Math.max(mNewInsets.top, cutout.getSafeInsetTop()),
                    Math.max(mNewInsets.right, cutout.getSafeInsetRight()),
                    Math.max(mNewInsets.bottom, cutout.getSafeInsetBottom()));
        }
        getLocationInWindow(mLocation);
        View root = getRootView();
        mNewInsets.set(Math.max(0, mNewInsets.left - mLocation[0]),
                Math.max(0, mNewInsets.top - mLocation[1]),
                Math.max(0, mNewInsets.right - (root.getWidth() - mLocation[0] - getWidth())),
                Math.max(0, mNewInsets.bottom - (root.getHeight() - mLocation[1] - getHeight())));
        if (mNewInsets.equals(mInsets)) return false;
        mInsets.set(mNewInsets);
        return true;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = MeasureSpec.getSize(widthMeasureSpec);
        int height = MeasureSpec.getSize(heightMeasureSpec);
        setMeasuredDimension(width, height);
        int room = Math.max(0,
                width - 2 * (Math.max(mInsets.left, mInsets.right) + dp(SIDE_MARGIN_DP)));
        int freeHeight = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
        mSlider.measure(
                MeasureSpec.makeMeasureSpec(Math.min(dp(SLIDER_WIDTH_DP), room),
                        MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(dp(SLIDER_HEIGHT_DP), MeasureSpec.EXACTLY));
        getListView().measure(MeasureSpec.makeMeasureSpec(room, MeasureSpec.EXACTLY), freeHeight);
        mCancel.measure(MeasureSpec.makeMeasureSpec(room, MeasureSpec.AT_MOST), freeHeight);
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        // The position in the window is known only now.
        if (updateInsets()) post(this::requestLayout);
        int height = getHeight();
        View list = getListView();
        int circle = mCancel.findViewById(R.id.global_actions_cancel_icon).getMeasuredHeight();
        int cancelTop = Math.min(Math.round(height * CANCEL_CENTER) - circle / 2,
                height - mInsets.bottom - mCancel.getMeasuredHeight() - dp(10));
        int top = Math.max(mInsets.top + dp(16), Math.round(height * SLIDER_TOP));
        int listHeight = list.getMeasuredHeight();
        // A low screen needs the space above the slider for the other actions.
        int missing = top + mSlider.getMeasuredHeight() + listHeight + dp(20) - cancelTop;
        if (missing > 0) top = Math.max(mInsets.top + dp(6), top - missing);
        int sliderBottom = top + mSlider.getMeasuredHeight();

        place(mSlider, top);
        place(list, sliderBottom + (cancelTop - sliderBottom - listHeight) / 2);
        place(mCancel, cancelTop);
        updateScrim();
    }

    private void place(View view, int top) {
        int left = (getWidth() - view.getMeasuredWidth()) / 2;
        view.layout(left, top, left + view.getMeasuredWidth(), top + view.getMeasuredHeight());
    }

    @Override
    protected boolean shouldReverseListItems() {
        return false;
    }

    @Override
    public float getAnimationOffsetX() {
        return 0;
    }

    @Override
    public float getAnimationOffsetY() {
        return 0;
    }
}
