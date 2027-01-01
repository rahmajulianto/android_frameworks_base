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

import android.content.Context;
import android.util.MathUtils;
import android.view.View;
import android.view.ViewRootImpl;

/**
 * Centralized SystemUI shade and Control Center depth controller.
 * Synchronizes native SurfaceFlinger real-time cross-window background blur
 * with shade/Control Center gesture expansion and guarantees clean reset on close.
 */
public final class NotificationShadeDepthController {
    private static volatile NotificationShadeDepthController sInstance;

    private final BlurUtils mBlurUtils;
    private float mShadeFraction = 0f;
    private float mControlCenterFraction = 0f;

    private NotificationShadeDepthController(Context context) {
        mBlurUtils = new BlurUtils(context.getApplicationContext());
    }

    public static NotificationShadeDepthController get(Context context) {
        NotificationShadeDepthController inst = sInstance;
        if (inst == null) {
            synchronized (NotificationShadeDepthController.class) {
                inst = sInstance;
                if (inst == null) {
                    inst = new NotificationShadeDepthController(context);
                    sInstance = inst;
                }
            }
        }
        return inst;
    }

    public boolean isNativeBlurActive() {
        return mBlurUtils.supportsBlursOnWindows();
    }

    public void setShadeExpansion(View anchorView, float fraction) {
        mShadeFraction = MathUtils.constrain(fraction, 0f, 1f);
        syncBlur(anchorView);
    }

    public void setControlCenterExpansion(View anchorView, float fraction) {
        mControlCenterFraction = MathUtils.constrain(fraction, 0f, 1f);
        syncBlur(anchorView);
    }

    private View mRegionOwner;
    private float[][] mRegions;

    public void setGlassRegions(View owner, java.util.List<float[]> bounds) {
        setGlassRegions(owner, bounds, true);
    }

    public void setGlassRegions(View owner, java.util.List<float[]> bounds, boolean requestRedraw) {
        float[][] regions = bounds == null || bounds.isEmpty() || !isNativeBlurActive()
                ? null : bounds.toArray(new float[bounds.size()][]);
        if (regions == null && owner != mRegionOwner) return;
        if (owner == mRegionOwner && java.util.Arrays.deepEquals(regions, mRegions)) return;
        if (owner.getViewRootImpl() == null) return;
        mBlurUtils.applyBlurRegions(owner.getViewRootImpl(), regions, requestRedraw);
        mRegionOwner = regions == null ? null : owner;
        mRegions = regions;
    }

    public void clearBlur(View anchorView) {
        mRegions = null;
        mRegionOwner = null;
        mShadeFraction = 0f;
        mControlCenterFraction = 0f;
        ViewRootImpl vri = anchorView != null ? anchorView.getViewRootImpl() : null;
        mBlurUtils.clearBlur(vri);
    }

    private void syncBlur(View anchorView) {
        if (anchorView == null) {
            return;
        }
        ViewRootImpl vri = anchorView.getViewRootImpl();
        if (vri == null) {
            return;
        }
        float combined = Math.max(mShadeFraction, mControlCenterFraction);
        if (combined <= 0.005f || !mBlurUtils.supportsBlursOnWindows()) {
            mBlurUtils.applyBlur(vri, 0);
            return;
        }
        // Smooth ease-out curve synchronized with finger gesture progress
        float eased = 1f - (1f - combined) * (1f - combined);
        float density = anchorView.getResources().getDisplayMetrics().density;
        int radiusPx = Math.max(mBlurUtils.blurRadiusOfRatio(eased),
                Math.round(density * Math.max(38f * mShadeFraction, 42f * mControlCenterFraction)));
        mBlurUtils.applyBlur(vri, radiusPx);
    }
}
