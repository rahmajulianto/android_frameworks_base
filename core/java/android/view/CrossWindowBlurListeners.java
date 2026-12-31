/*
 * Copyright (C) 2021 The Android Open Source Project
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

package android.view;

import android.annotation.NonNull;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemProperties;
import android.util.ArrayMap;

import java.util.concurrent.Executor;
import java.util.function.Consumer;

/**
 * Android 10 backport of AOSP CrossWindowBlurListeners.
 * Reports whether native SurfaceFlinger cross-window background blur is supported
 * and currently enabled at runtime, and dispatches state transitions to listeners.
 *
 * @hide
 */
public final class CrossWindowBlurListeners {

    public static final boolean CROSS_WINDOW_BLUR_SUPPORTED =
            SystemProperties.getBoolean("ro.surface_flinger.supports_background_blur", false);

    private static final Object sLock = new Object();
    private static volatile CrossWindowBlurListeners sInstance;

    private final ArrayMap<Consumer<Boolean>, Executor> mListeners = new ArrayMap<>();
    private final Handler mMainHandler = new Handler(Looper.getMainLooper());
    private boolean mCrossWindowBlurEnabled;

    private CrossWindowBlurListeners() {
        mCrossWindowBlurEnabled = computeEnabledLocked();
    }

    @NonNull
    public static CrossWindowBlurListeners getInstance() {
        CrossWindowBlurListeners instance = sInstance;
        if (instance == null) {
            synchronized (sLock) {
                instance = sInstance;
                if (instance == null) {
                    instance = new CrossWindowBlurListeners();
                    sInstance = instance;
                }
            }
        }
        return instance;
    }

    public boolean isCrossWindowBlurEnabled() {
        synchronized (sLock) {
            final boolean current = computeEnabledLocked();
            if (current != mCrossWindowBlurEnabled) {
                mCrossWindowBlurEnabled = current;
                notifyListenersLocked(current);
            }
            return mCrossWindowBlurEnabled;
        }
    }

    public void addListener(@NonNull Executor executor, @NonNull Consumer<Boolean> listener) {
        if (listener == null || executor == null) {
            return;
        }
        final boolean enabled;
        synchronized (sLock) {
            mCrossWindowBlurEnabled = computeEnabledLocked();
            mListeners.put(listener, executor);
            enabled = mCrossWindowBlurEnabled;
        }
        executor.execute(() -> listener.accept(enabled));
    }

    public void removeListener(@NonNull Consumer<Boolean> listener) {
        if (listener == null) {
            return;
        }
        synchronized (sLock) {
            mListeners.remove(listener);
        }
    }

    public void refreshState() {
        synchronized (sLock) {
            final boolean current = computeEnabledLocked();
            if (current != mCrossWindowBlurEnabled) {
                mCrossWindowBlurEnabled = current;
                notifyListenersLocked(current);
            }
        }
    }

    private boolean computeEnabledLocked() {
        if (!CROSS_WINDOW_BLUR_SUPPORTED) {
            return false;
        }
        final String dbg = SystemProperties.get("debug.glass.enabled", "");
        final boolean enabled = !dbg.isEmpty()
                ? !"0".equals(dbg)
                : SystemProperties.getInt("persist.sys.glass.enabled", 1) != 0;
        return enabled && !SystemProperties.getBoolean("persist.sys.sf.disable_blurs", false);
    }

    private void notifyListenersLocked(boolean enabled) {
        for (int i = 0; i < mListeners.size(); i++) {
            final Consumer<Boolean> listener = mListeners.keyAt(i);
            final Executor executor = mListeners.valueAt(i);
            if (executor != null && listener != null) {
                executor.execute(() -> listener.accept(enabled));
            } else if (listener != null) {
                mMainHandler.post(() -> listener.accept(enabled));
            }
        }
    }
}
