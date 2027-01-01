package com.android.systemui.qs.ios;

import android.app.ActivityManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.ContentObserver;
import android.os.Handler;
import android.os.Looper;
import android.os.UserHandle;
import android.provider.Settings;

import java.util.Arrays;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Optical configuration of the Liquid Glass surfaces, read from per-user {@link Settings.System}
 * keys. Every key is optional: a key that was never written yields the calibrated default, so the
 * look needs no setup. Changes and user switches are pushed to the listeners on the main thread.
 */
public final class LumaGlassConfig {
    public static final String KEY_TINT = "luma_glass_tint";
    public static final String KEY_ISLAND = "luma_island_enabled";
    public static final String KEY_SURFACE_CONTROLS = "luma_glass_controls";
    public static final String KEY_SURFACE_NOTIFICATIONS = "luma_glass_notifications";

    public static final float DEF_BLUR = 7f;
    public static final float DEF_REFRACTION = 7f;
    public static final float DEF_RIM_WIDTH = 10f;
    public static final float DEF_HIGHLIGHTS = 0.65f;
    public static final float DEF_DISPERSION = 0.3f;
    public static final float DEF_INNER_SHEEN = 0.5f;
    public static final float DEF_LUMINANCE = 0.75f;
    public static final float DEF_SATURATION = 1.25f;
    public static final float DEF_TINT = 0.18f;
    public static final float DEF_OPACITY = 1.0f;
    public static final float DEF_REFRESH = 10.0f;

    /**
     * Control Center stores its tint slider in KEY_TINT as position * 0.45. This factor makes the
     * middle of the slider equal to DEF_TINT, so an untouched and a centred slider look the same.
     */
    private static final float TINT_SCALE = 0.8f;

    private static final int BLUR = 0;
    private static final int REFRACTION = 1;
    private static final int RIM_WIDTH = 2;
    private static final int HIGHLIGHTS = 3;
    private static final int DISPERSION = 4;
    private static final int INNER_SHEEN = 5;
    private static final int LUMINANCE = 6;
    private static final int SATURATION = 7;
    private static final int TINT = 8;
    private static final int OPACITY = 9;
    private static final int REFRESH = 10;
    private static final int ENABLED = 11;
    private static final int REDUCE_TRANSPARENCY = 12;
    private static final int LIVE = 13;
    private static final int ISLAND = 14;
    private static final int CONTROLS = 15;
    private static final int NOTIFICATIONS = 16;

    private static final String[] KEYS = {
            "luma_glass_blur", "luma_glass_refraction", "luma_glass_rim_width",
            "luma_glass_highlights", "luma_glass_dispersion", "luma_glass_inner_sheen",
            "luma_glass_luminance", "luma_glass_saturation", KEY_TINT, "luma_glass_opacity",
            "luma_glass_refresh", "luma_glass_enabled", "luma_glass_reduce_transparency",
            "luma_glass_live", KEY_ISLAND, KEY_SURFACE_CONTROLS, KEY_SURFACE_NOTIFICATIONS};
    private static final float[] DEFAULTS = {DEF_BLUR, DEF_REFRACTION, DEF_RIM_WIDTH,
            DEF_HIGHLIGHTS, DEF_DISPERSION, DEF_INNER_SHEEN, DEF_LUMINANCE, DEF_SATURATION,
            DEF_TINT, DEF_OPACITY, DEF_REFRESH, 1f, 0f, 0f, 1f, 1f, 1f};
    private static final float[] MINIMUM = {0f, 0f, 0f, 0f, 0f, 0f, 0.2f, 0f, 0f, 0.2f, 1f,
            0f, 0f, 0f, 0f, 0f, 0f};
    private static final float[] MAXIMUM = {25f, 24f, 24f, 1f, 1f, 1f, 1f, 2f, 0.45f, 1f, 60f,
            1f, 1f, 1f, 1f, 1f, 1f};

    public interface Listener {
        void onGlassConfigChanged(boolean blurChanged);
    }

    private final Context mContext;
    private final CopyOnWriteArrayList<Listener> mListeners = new CopyOnWriteArrayList<>();
    // Replaced as a whole, never written in place: the blur and GPU threads read it as well.
    private volatile float[] mValues;
    private volatile int mGeneration = 1;

    public LumaGlassConfig(Context appCtx) {
        mContext = appCtx;
        mValues = read();
        Handler main = new Handler(Looper.getMainLooper());
        ContentObserver observer = new ContentObserver(main) {
            @Override
            public void onChange(boolean selfChange, android.net.Uri uri) {
                // A slider writes one key per step, so only that key is read again.
                int changed = uri == null ? -1
                        : Arrays.asList(KEYS).indexOf(uri.getLastPathSegment());
                if (changed < 0) {
                    reload();
                    return;
                }
                float[] next = mValues.clone();
                next[changed] = read(changed, ActivityManager.getCurrentUser());
                publish(next);
            }
        };
        for (String key : KEYS) {
            appCtx.getContentResolver().registerContentObserver(
                    Settings.System.getUriFor(key), false, observer, UserHandle.USER_ALL);
        }
        appCtx.registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                reload();
            }
        }, new IntentFilter(Intent.ACTION_USER_SWITCHED), null, main);
    }

    private float[] read() {
        int user = ActivityManager.getCurrentUser();
        float[] values = new float[KEYS.length];
        for (int i = 0; i < KEYS.length; i++) values[i] = read(i, user);
        return values;
    }

    private float read(int i, int user) {
        // Only these have a control in the ROM. Values that an older build left for the others
        // are ignored, so that the glass keeps its tuned look.
        if (i != TINT && i != ISLAND && i != CONTROLS && i != NOTIFICATIONS) return DEFAULTS[i];
        float v = Settings.System.getFloatForUser(
                mContext.getContentResolver(), KEYS[i], Float.NaN, user);
        if (i == TINT) v *= TINT_SCALE;
        return Float.isNaN(v) ? DEFAULTS[i] : Math.max(MINIMUM[i], Math.min(MAXIMUM[i], v));
    }

    private void reload() {
        publish(read());
    }

    private void publish(float[] next) {
        float[] old = mValues;
        if (Arrays.equals(old, next)) return;
        mValues = next;
        mGeneration++;
        boolean blurChanged = old[BLUR] != next[BLUR] || old[SATURATION] != next[SATURATION];
        for (Listener l : mListeners) l.onGlassConfigChanged(blurChanged);
    }

    public void addListener(Listener l) {
        if (l != null && !mListeners.contains(l)) mListeners.add(l);
    }

    public void removeListener(Listener l) {
        mListeners.remove(l);
    }

    private boolean on(int index) { return mValues[index] >= 0.5f; }

    public boolean isEnabled() { return on(ENABLED); }
    public boolean isReduceTransparency() { return on(REDUCE_TRANSPARENCY); }
    public float getBlurDp() { return mValues[BLUR]; }
    public float getRefractionDp() { return mValues[REFRACTION]; }
    public float getRimWidthDp() { return mValues[RIM_WIDTH]; }
    public float getHighlights() { return mValues[HIGHLIGHTS]; }
    public float getDispersion() { return mValues[DISPERSION]; }
    public float getInnerSheen() { return mValues[INNER_SHEEN]; }
    public float getLuminance() { return mValues[LUMINANCE]; }
    public float getSaturation() { return mValues[SATURATION]; }
    public float getTint() { return mValues[TINT]; }
    public float getOpacity() { return mValues[OPACITY]; }
    public boolean isLiveEnabled() { return on(LIVE); }
    public float getRefreshFps() { return mValues[REFRESH]; }
    public boolean isIslandEnabled() { return on(ISLAND); }
    public int getGeneration() { return mGeneration; }

    public boolean isSurfaceEnabled(String surface) {
        if ("controls".equals(surface)) return on(CONTROLS);
        if ("notifications".equals(surface)) return on(NOTIFICATIONS);
        return true;
    }
}
