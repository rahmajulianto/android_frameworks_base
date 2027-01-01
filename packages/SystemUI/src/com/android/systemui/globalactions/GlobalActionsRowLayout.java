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
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

/** Centred row of equally wide items, which breaks into even rows when they do not fit. */
public class GlobalActionsRowLayout extends ViewGroup {
    private static final int MIN_ITEM_DP = 72;
    private static final int MAX_ITEM_DP = 92;
    private static final int ROW_GAP_DP = 14;

    private final int mMinItem;
    private final int mMaxItem;
    private final int mRowGap;
    private int mColumns = 1;
    private int mItemWidth;

    public GlobalActionsRowLayout(Context context, AttributeSet attrs) {
        super(context, attrs);
        float density = getResources().getDisplayMetrics().density;
        mMinItem = Math.round(MIN_ITEM_DP * density);
        mMaxItem = Math.round(MAX_ITEM_DP * density);
        mRowGap = Math.round(ROW_GAP_DP * density);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = MeasureSpec.getSize(widthMeasureSpec);
        int count = getChildCount();
        if (count == 0) {
            setMeasuredDimension(width, 0);
            return;
        }
        int fit = Math.max(1, width / mMinItem);
        int rows = (count + fit - 1) / fit;
        mColumns = (count + rows - 1) / rows;
        mItemWidth = Math.min(mMaxItem, width / mColumns);
        int itemSpec = MeasureSpec.makeMeasureSpec(mItemWidth, MeasureSpec.EXACTLY);
        int freeSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
        for (int i = 0; i < count; i++) {
            View child = getChildAt(i);
            fitLabel(child.findViewById(com.android.internal.R.id.message));
            child.measure(itemSpec, freeSpec);
        }
        int height = (rows - 1) * mRowGap;
        for (int first = 0; first < count; first += mColumns) height += rowHeight(first);
        setMeasuredDimension(width, height);
    }

    /** Shrinks a large font until the longest word is no longer broken. */
    private void fitLabel(TextView label) {
        if (label == null) return;
        float room = mItemWidth - label.getPaddingStart() - label.getPaddingEnd();
        float longest = 0;
        for (String word : label.getText().toString().split(" ")) {
            longest = Math.max(longest, label.getPaint().measureText(word));
        }
        if (longest > room) {
            label.setTextSize(TypedValue.COMPLEX_UNIT_PX,
                    label.getTextSize() * room / longest * 0.98f);
        }
    }

    private int rowHeight(int first) {
        int height = 0;
        int end = Math.min(getChildCount(), first + mColumns);
        for (int i = first; i < end; i++) {
            height = Math.max(height, getChildAt(i).getMeasuredHeight());
        }
        return height;
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        boolean rtl = getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
        int count = getChildCount();
        int top = 0;
        for (int first = 0; first < count; first += mColumns) {
            int inRow = Math.min(mColumns, count - first);
            int start = (getWidth() - inRow * mItemWidth) / 2;
            for (int i = 0; i < inRow; i++) {
                View child = getChildAt(first + i);
                int left = start + (rtl ? inRow - 1 - i : i) * mItemWidth;
                child.layout(left, top, left + mItemWidth, top + child.getMeasuredHeight());
            }
            top += rowHeight(first) + mRowGap;
        }
    }
}
