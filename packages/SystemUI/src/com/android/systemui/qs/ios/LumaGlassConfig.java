package com.android.systemui.qs.ios;

import android.content.Context;

import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Turnkey iOS 26/27 Crystal Liquid Glass optical configuration.
 * Pre-calibrated out of the box (no manual user tuning required):
 * crystal-clear refractive interior (blur 2.6dp), strong curved-rim optical bend (11.5dp),
 * vivid color preservation (saturation 1.48x, maxLuma 0.88), and crisp specular glass rim (0.96).
 */
public final class LumaGlassConfig {
    public static final String KEY_TINT = "luma_glass_tint";

    // Pre-calibrated turnkey iOS 26/27 Liquid Glass defaults
    public static final float DEF_BLUR = 4.4f;
    public static final float DEF_REFRACTION = 11.5f;
    public static final float DEF_RIM_WIDTH = 13.5f;
    public static final float DEF_HIGHLIGHTS = 0.96f;
    public static final float DEF_DISPERSION = 0.36f;
    public static final float DEF_INNER_SHEEN = 0.68f;
    public static final float DEF_LUMINANCE = 0.88f;
    public static final float DEF_SATURATION = 1.48f;
    public static final float DEF_TINT = 0.085f;
    public static final float DEF_OPACITY = 1.0f;
    public static final float DEF_REFRESH = 10.0f;

    public interface Listener {
        void onGlassConfigChanged(boolean blurChanged);
    }

    private final CopyOnWriteArrayList<Listener> mListeners = new CopyOnWriteArrayList<>();
    private final int mGeneration = 1;

    public LumaGlassConfig(Context appCtx) {
    }

    public void addListener(Listener l) {
        if (l != null && !mListeners.contains(l)) mListeners.add(l);
    }

    public void removeListener(Listener l) {
        mListeners.remove(l);
    }

    public boolean isEnabled() { return true; }
    public boolean isReduceTransparency() { return false; }
    public float getBlurDp() { return DEF_BLUR; }
    public float getRefractionDp() { return DEF_REFRACTION; }
    public float getRimWidthDp() { return DEF_RIM_WIDTH; }
    public float getHighlights() { return DEF_HIGHLIGHTS; }
    public float getDispersion() { return DEF_DISPERSION; }
    public float getInnerSheen() { return DEF_INNER_SHEEN; }
    public float getLuminance() { return DEF_LUMINANCE; }
    public float getSaturation() { return DEF_SATURATION; }
    public float getTint() { return DEF_TINT; }
    public float getOpacity() { return DEF_OPACITY; }
    public boolean isLiveEnabled() { return false; }
    public float getRefreshFps() { return DEF_REFRESH; }
    public boolean isIslandEnabled() { return true; }
    public int getGeneration() { return mGeneration; }
    public boolean isSurfaceEnabled(String surface) { return true; }
}
