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

package com.android.systemui.statusbar;

import android.app.ActivityManager;
import android.content.Context;
import android.content.res.Resources;
import android.util.MathUtils;
import android.view.CrossWindowBlurListeners;
import android.view.SurfaceControl;
import android.view.View;
import android.view.ViewRootImpl;

/**
 * Centralized SystemUI native cross-window blur helper (backported from AOSP 11-17).
 * Reads XML-configured defaults from framework-res and drives SurfaceFlinger's
 * KawaseBlurDualFilterV2 pipeline through a reused SurfaceControl.Transaction.
 */
public class BlurUtils {
    private final int mMinBlurRadius;
    private final int mMaxBlurRadius;
    private final int mDefaultBlurRadius;
    private final SurfaceControl.Transaction mTransaction = new SurfaceControl.Transaction();
    private volatile int mRegionRequest;
    private int mLastAppliedBlur = 0;

    public BlurUtils(Context context) {
        Resources res = context.getResources();
        int minR = 0;
        int maxR = 150;
        int defR = 36;
        try {
            minR = res.getInteger(com.android.internal.R.integer.glass_blur_min_radius);
            maxR = res.getInteger(com.android.internal.R.integer.glass_blur_max_radius);
            defR = res.getInteger(com.android.internal.R.integer.glass_blur_radius);
        } catch (Throwable ignored) {}
        mMinBlurRadius = Math.max(0, minR);
        mMaxBlurRadius = Math.max(1, maxR);
        mDefaultBlurRadius = Math.max(mMinBlurRadius, Math.min(mMaxBlurRadius, defR));
    }

    public int getMinBlurRadius() {
        return mMinBlurRadius;
    }

    public int getMaxBlurRadius() {
        return mMaxBlurRadius;
    }

    public int getDefaultBlurRadius() {
        return mDefaultBlurRadius;
    }

    public int blurRadiusOfRatio(float ratio) {
        if (ratio <= 0.001f) {
            return 0;
        }
        return Math.round(MathUtils.lerp(mMinBlurRadius, mDefaultBlurRadius,
                MathUtils.constrain(ratio, 0f, 1f)));
    }

    public boolean supportsBlursOnWindows() {
        return CrossWindowBlurListeners.CROSS_WINDOW_BLUR_SUPPORTED
                && ActivityManager.isHighEndGfx()
                && CrossWindowBlurListeners.getInstance().isCrossWindowBlurEnabled();
    }

    public void applyBlur(ViewRootImpl viewRootImpl, int radiusPx) {
        if (viewRootImpl == null) {
            return;
        }
        SurfaceControl sc = viewRootImpl.getSurfaceControl();
        if (sc == null || !sc.isValid()) {
            return;
        }
        final int effective = supportsBlursOnWindows() ? Math.max(0, Math.min(mMaxBlurRadius, radiusPx)) : 0;
        if (effective == mLastAppliedBlur) {
            return;
        }
        if (effective > 0 && mLastAppliedBlur > 0
                && effective < mDefaultBlurRadius
                && Math.abs(effective - mLastAppliedBlur) < 2) {
            return;
        }
        mLastAppliedBlur = effective;
        try {
            mTransaction.setBackgroundBlurRadius(sc, effective);
            mTransaction.apply();
        } catch (Throwable ignored) {}
    }

    public static float[] region(View view, float cornerPx) {
        int[] pos = new int[2];
        view.getLocationInWindow(pos);
        float radius = Math.round(18f * view.getResources().getDisplayMetrics().density);
        return new float[] {radius, view.getAlpha(), pos[0], pos[1],
                pos[0] + view.getWidth(), pos[1] + view.getHeight(),
                cornerPx, cornerPx, cornerPx, cornerPx};
    }

    public void applyBlurRegions(ViewRootImpl viewRootImpl, float[][] regions) {
        if (viewRootImpl == null) {
            return;
        }
        SurfaceControl sc = viewRootImpl.getSurfaceControl();
        if (sc == null || !sc.isValid()) {
            return;
        }
        float[][] effective = supportsBlursOnWindows() ? regions : null;
        final int request = ++mRegionRequest;
        if (effective != null && viewRootImpl.getView() != null
                && viewRootImpl.getView().isHardwareAccelerated()) {
            // Apply together with the frame that draws the same edge, or the blur runs ahead.
            viewRootImpl.registerRtFrameCallback(frame -> {
                if (request != mRegionRequest || !sc.isValid()) return;
                SurfaceControl.Transaction t = new SurfaceControl.Transaction();
                t.setBlurRegions(sc, effective);
                if (viewRootImpl.mSurface.isValid()) {
                    t.deferTransactionUntilSurface(sc, viewRootImpl.mSurface, frame);
                }
                t.apply();
                t.close();
            });
            viewRootImpl.getView().invalidate();
            return;
        }
        try {
            mTransaction.setBlurRegions(sc, effective);
            mTransaction.apply();
        } catch (Throwable ignored) {}
    }

    public void clearBlur(ViewRootImpl viewRootImpl) {
        if (viewRootImpl == null) {
            mLastAppliedBlur = 0;
            return;
        }
        SurfaceControl sc = viewRootImpl.getSurfaceControl();
        if (sc == null || !sc.isValid()) {
            mLastAppliedBlur = 0;
            return;
        }
        mLastAppliedBlur = 0;
        try {
            mTransaction.setBackgroundBlurRadius(sc, 0);
            mRegionRequest++;
            mTransaction.setBlurRegions(sc, null);
            mTransaction.apply();
        } catch (Throwable ignored) {}
    }
}
