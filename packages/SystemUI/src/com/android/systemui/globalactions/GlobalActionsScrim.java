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

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

/** Dims the screen behind the power menu, except below the power off slider. */
class GlobalActionsScrim extends Drawable {
    private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path mPath = new Path();
    private final RectF mHole = new RectF();

    GlobalActionsScrim() {
        mPaint.setColor(Color.BLACK);
        mPath.setFillType(Path.FillType.EVEN_ODD);
    }

    /** Leaves out a capsule, in window coordinates. An empty one dims the whole screen. */
    void setHole(float left, float top, float right, float bottom) {
        if (mHole.left == left && mHole.top == top && mHole.right == right
                && mHole.bottom == bottom) {
            return;
        }
        mHole.set(left, top, right, bottom);
        updatePath();
        invalidateSelf();
    }

    private void updatePath() {
        mPath.rewind();
        Rect bounds = getBounds();
        mPath.addRect(bounds.left, bounds.top, bounds.right, bounds.bottom, Path.Direction.CW);
        if (!mHole.isEmpty()) {
            float corner = mHole.height() / 2f;
            mPath.addRoundRect(mHole, corner, corner, Path.Direction.CW);
        }
    }

    @Override
    protected void onBoundsChange(Rect bounds) {
        updatePath();
    }

    @Override
    public void draw(Canvas canvas) {
        if (mPaint.getAlpha() != 0) canvas.drawPath(mPath, mPaint);
    }

    @Override
    public void setAlpha(int alpha) {
        if (mPaint.getAlpha() == alpha) return;
        mPaint.setAlpha(alpha);
        invalidateSelf();
    }

    @Override
    public int getAlpha() {
        return mPaint.getAlpha();
    }

    @Override
    public void setColorFilter(ColorFilter filter) {
        mPaint.setColorFilter(filter);
        invalidateSelf();
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
