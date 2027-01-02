package com.android.systemui.qs.ios;

import android.app.KeyguardManager;
import android.app.WallpaperManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.LinearGradient;
import android.graphics.Shader;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.PowerManager;
import android.os.Process;
import android.os.UserHandle;
import android.provider.Settings;
import android.renderscript.Allocation;
import android.renderscript.Element;
import android.renderscript.RenderScript;
import android.renderscript.ScriptIntrinsicBlur;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Display;
import android.view.SurfaceControl;
import android.view.WindowManager;

import com.android.keyguard.KeyguardUpdateMonitor;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.WeakHashMap;

public final class IosLiquidGlassEngine implements LumaGlassConfig.Listener {
    private static final String TAG = "IosLiquidGlassEngine";
    private static final float SCALE_LIVE = 0.25f;
    private static final float SCALE_WALLPAPER_GLASS = 0.25f;
    private static final String SETTING_GLASS_TINT = "ios_liquid_glass_tint";

    private static volatile IosLiquidGlassEngine sInstance;

    private final Context mAppCtx;
    private final WindowManager mWm;
    private final PowerManager mPm;
    private final KeyguardManager mKm;
    private final LumaGlassConfig mConfig;
    private final GlasmioGpuRenderer mGpu = new GlasmioGpuRenderer();
    private final Handler mMainHandler = new Handler(Looper.getMainLooper());
    private final Handler mWorkerHandler;
    private final Object mRsLock = new Object();

    private RenderScript mRs;
    private ScriptIntrinsicBlur mBlurScript;

    private volatile Bitmap mLiveRaw;
    private volatile Bitmap mLiveBackdropBlur;
    private volatile Bitmap mLiveGlassBlur;
    private volatile BitmapShader mLiveGlassShader;
    private volatile boolean mLiveBackdropLight = false;
    private volatile int mLiveGen = 0;
    private volatile int mScreenW = 1080;
    private volatile int mScreenH = 2340;
    private volatile float mDensity = 2.75f;
    private volatile int mSession;
    private volatile boolean mLiveCaptureActive = false;
    private volatile boolean mLiveTickScheduled = false;
    private volatile float mGlassTintLevel = 0.5f;
    private Runnable mReady;
    private final WeakHashMap<IosLiquidGlassDrawable, Boolean> mCards = new WeakHashMap<>();
    private boolean mUnlocked, mOverApp;

    private final Rect mDst = new Rect();
    private final Paint mBackdrop = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint mWash = new Paint();

    private static volatile int sWallpaperX, sWallpaperY;
    private volatile int mCropX, mCropY, mCropWidth, mCropHeight;
    private volatile Bitmap mWallpaperFull;
    private volatile Bitmap mWallpaperSmallRaw;
    private volatile Bitmap mWallpaperGlassBlur;
    private volatile Bitmap mWallpaperClockBlur;
    private volatile BitmapShader mWallpaperGlassShader;
    private volatile BitmapShader mWallpaperClockShader;
    private volatile boolean mWallpaperBackdropLight = false;
    private volatile boolean mWallpaperClockLight = false;
    private volatile int mWallpaperGen = 0;
    private boolean mWallpaperReceiverRegistered = false;

    // Notification Center backdrop. The panel wallpaper is the lock wallpaper when one is set,
    // otherwise the system wallpaper, and stays null for a live wallpaper.
    private static final int LUM_W = 18;
    private static final int LUM_H = 39;
    /** sRGB opacity of the dark veil the pulled sheet puts over the running app. */
    static final float SHEET_VEIL = 0.18f;
    /** The glass shader takes up to a quarter off bright pixels. */
    private static final float SHEET_GAIN = 0.12f;
    private static final float[] SRGB_TO_LINEAR = new float[256];
    private static final float[] LINEAR_TO_SRGB = new float[256];
    static {
        for (int i = 0; i < 256; i++) {
            float c = i / 255f;
            SRGB_TO_LINEAR[i] = c <= 0.04045f ? c / 12.92f
                    : (float) Math.pow((c + 0.055f) / 1.055f, 2.4);
            LINEAR_TO_SRGB[i] = c <= 0.0031308f ? c * 12.92f
                    : (float) (1.055 * Math.pow(c, 1.0 / 2.4) - 0.055);
        }
    }
    private volatile Bitmap mWallpaperSharp;
    private volatile float[] mWallLum;
    private volatile float[] mAppLum;
    private volatile boolean mHomeWallpaperLight = false;
    private volatile boolean mWallpaperStale = false;
    private volatile boolean mWallpaperIsLock = false;
    private volatile boolean mLiveWallpaper = false;
    // Home wallpaper behind heads-up cards, only while the lock screen has its own. Main thread,
    // except that the blur worker reads the raw copy.
    private boolean mHomeDiffers;
    private volatile Bitmap mHomeSmallRaw;
    private Bitmap mHomeGlassBlur;
    private Bitmap mHomeSharp;
    private Bitmap mHomeFull;
    private float[] mHomeLum;
    private volatile int mWallpaperUser = UserHandle.USER_NULL;
    private volatile int mSystemWallpaperId = -1;
    private volatile int mLockWallpaperId = -1;
    private final ArrayList<WeakReference<IosLiquidGlassDrawable>> mPanelCards = new ArrayList<>();
    private long mCaptureStarted;
    private boolean mCurtainActive;
    private float mCurtainWallpaper;
    private boolean mCurtainHeaderLight;
    private boolean mCurtainStatusLight;

    private final Runnable mLiveRefreshTick = new Runnable() {
        @Override
        public void run() {
            mLiveTickScheduled = false;
            if (!mLiveCaptureActive || !mConfig.isEnabled() || !mConfig.isLiveEnabled()
                    || mConfig.isReduceTransparency()) {
                return;
            }
            if (mPm != null && !mPm.isInteractive()) return;
            if (mKm != null && mKm.isKeyguardLocked()) return;
            final int id = mSession;
            mWorkerHandler.post(() -> {
                if (id == mSession && mLiveCaptureActive) {
                    capture(id, true);
                }
            });
            scheduleLiveRefresh();
        }
    };

    public static IosLiquidGlassEngine get(Context ctx) {
        if (sInstance == null) {
            synchronized (IosLiquidGlassEngine.class) {
                if (sInstance == null) {
                    sInstance = new IosLiquidGlassEngine(ctx.getApplicationContext());
                }
            }
        }
        return sInstance;
    }

    private IosLiquidGlassEngine(Context appCtx) {
        mAppCtx = appCtx;
        mWm = (WindowManager) appCtx.getSystemService(Context.WINDOW_SERVICE);
        mPm = (PowerManager) appCtx.getSystemService(Context.POWER_SERVICE);
        mKm = (KeyguardManager) appCtx.getSystemService(Context.KEYGUARD_SERVICE);
        mConfig = new LumaGlassConfig(appCtx);
        mConfig.addListener(this);
        HandlerThread ht = new HandlerThread("IosGlassBlurWorker", Process.THREAD_PRIORITY_DISPLAY);
        ht.start();
        mWorkerHandler = new Handler(ht.getLooper());
        updateDisplayMetrics();
        refreshTintSetting();
        registerWallpaperObserver();
    }

    public LumaGlassConfig getConfig() { return mConfig; }

    @Override
    public void onGlassConfigChanged(boolean blurChanged) {
        refreshTintSetting();
        if (blurChanged) {
            final int id = mSession;
            mWorkerHandler.post(() -> reblurCachedBackdrops(id));
        } else {
            mMainHandler.post(this::refreshCards);
        }
    }

    private void reblurCachedBackdrops(int sessionId) {
        float blurDp = mConfig.getBlurDp();
        Bitmap rawLive = mLiveRaw;
        if (sessionId == mSession && rawLive != null && !rawLive.isRecycled()) {
            Bitmap softBackdrop = blurBackdropWorker(rawLive, Math.max(15.0f, blurDp), SCALE_LIVE, true);
            Bitmap blurred = blurBackdropWorker(rawLive, blurDp, SCALE_LIVE, true);
            if (blurred != null && sessionId == mSession) {
                final Bitmap panelBg = softBackdrop != null ? softBackdrop : blurred;
                boolean isLight = sampleMeanLuminance(blurred, 0.12f, 0.85f) > 0.56f;
                mMainHandler.post(() -> {
                    if (sessionId != mSession) return;
                    mLiveBackdropBlur = panelBg;
                    mLiveGlassBlur = blurred;
                    mLiveBackdropLight = isLight;
                    mLiveGlassShader = new BitmapShader(blurred, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
                    ++mLiveGen;
                    refreshCards();
                });
            }
        }
        Bitmap rawWall = mWallpaperSmallRaw;
        if (rawWall != null && !rawWall.isRecycled()) {
            Bitmap glass = blurBackdropWorker(rawWall, blurDp, SCALE_WALLPAPER_GLASS, false);
            if (glass != null) {
                boolean isLight = sampleMeanLuminance(glass, 0.25f, 0.85f) > 0.30f;
                mMainHandler.post(() -> {
                    if (mWallpaperSmallRaw != rawWall) return;
                    mWallpaperGlassBlur = glass;
                    mWallpaperGlassShader = new BitmapShader(glass, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
                    mWallpaperBackdropLight = isLight;
                    ++mWallpaperGen;
                    refreshCards();
                });
            }
        } else {
            mMainHandler.post(this::refreshCards);
        }
        Bitmap rawHome = mHomeSmallRaw;
        if (rawHome != null) {
            Bitmap glass = blurHome(rawHome);
            mMainHandler.post(() -> {
                if (mHomeSmallRaw != rawHome) return;
                mHomeGlassBlur = glass;
                refreshCards();
            });
        }
    }

    /** Not on the GPU: its only wallpaper texture belongs to the lock wallpaper. Worker thread. */
    private Bitmap blurHome(Bitmap raw) {
        synchronized (mRsLock) {
            return blurWithSaturationLocked(raw, mConfig.getBlurDp() * mDensity
                    * SCALE_WALLPAPER_GLASS, mConfig.getSaturation(), 1.0f);
        }
    }

    void trackCard(IosLiquidGlassDrawable card, boolean panel) {
        synchronized (mCards) {
            mCards.put(card, Boolean.TRUE);
            if (!panel) return;
            for (int i = mPanelCards.size() - 1; i >= 0; i--) {
                if (mPanelCards.get(i).get() == null) mPanelCards.remove(i);
            }
            mPanelCards.add(new WeakReference<>(card));
        }
    }

    private float mCurtainVeil;

    /**
     * Called by the Notification Center curtain for every pull step.
     *
     * @param wallpaper how much of the static wallpaper covers the app, 0..1
     */
    void setCurtainState(boolean active, float wallpaper) {
        float nextWall = active ? wallpaper : 0f;
        if (mCurtainActive == active && Math.abs(mCurtainWallpaper - nextWall) < 0.001f) {
            return;
        }
        mCurtainActive = active;
        mCurtainWallpaper = nextWall;
        // Only invalidate when curtain state or wallpaper blend weight actually changes.
        synchronized (mCards) {
            for (int i = 0; i < mPanelCards.size(); i++) {
                IosLiquidGlassDrawable card = mPanelCards.get(i).get();
                if (card != null) card.invalidateShownHost();
            }
        }
    }

    void setCurtainInk(boolean headerLight, boolean statusLight) {
        mCurtainHeaderLight = headerLight;
        mCurtainStatusLight = statusLight;
    }

    public boolean isCurtainActive() { return mCurtainActive && mUnlocked; }

    /** A tap on the status bar also starts a capture, so an old one does not count. */
    public boolean isCaptureActive() {
        return mLiveCaptureActive
                && android.os.SystemClock.uptimeMillis() - mCaptureStarted < 5000L;
    }

    /** Share of the wallpaper in what is visible behind notification surfaces. */
    float getWallpaperWeight() {
        if (!mUnlocked) return 1f;
        if (mCurtainActive) return getPanelWallpaperFull() == null ? 0f : mCurtainWallpaper;
        // A live home wallpaper below a still lock wallpaper cannot be sampled.
        return mOverApp || mWallpaperFull == null || mHomeDiffers && mHomeGlassBlur == null
                ? 0f : 1f;
    }

    /** True on an unlocked phone whose lock screen has its own wallpaper. */
    boolean usesHomeSample() {
        return mUnlocked && mHomeDiffers && mHomeGlassBlur != null;
    }

    /** The Notification Center shows the home wallpaper, whatever the lock screen uses. */
    public Bitmap getPanelWallpaperSharp() { return mHomeDiffers ? mHomeSharp : mWallpaperSharp; }
    public Bitmap getPanelWallpaperFull() { return mHomeDiffers ? mHomeFull : mWallpaperFull; }
    public boolean isPanelWallpaperShared() { return !mHomeDiffers; }

    Bitmap getHomeGlassBlur() { return mHomeGlassBlur; }

    /**
     * Linear luminance {min, max, mean} behind a screen rectangle, mixed from the app and the
     * wallpaper as they are blended right now. Main thread only, allocates nothing.
     *
     * @return false when part of the backdrop is only a guess from the status bar flag
     */
    boolean sampleBackdrop(float left, float top, float right, float bottom, float[] out) {
        float weight = getWallpaperWeight();
        float[] wall = usesHomeSample() ? mHomeLum : mWallLum;
        float[] app = mAppLum;
        float guess = mLiveBackdropLight ? 0.80f : 0.03f;
        int x0 = cell(left, mScreenW, LUM_W), x1 = cell(right - 1f, mScreenW, LUM_W);
        int y0 = cell(top, mScreenH, LUM_H), y1 = cell(bottom - 1f, mScreenH, LUM_H);
        float min = 1f, max = 0f, sum = 0f;
        int count = 0;
        for (int y = y0; y <= y1; y++) {
            for (int x = x0; x <= x1; x++) {
                int i = y * LUM_W + x;
                float w = wall != null ? wall[i] : guess;
                float a = app != null ? app[i] : guess;
                if (mCurtainActive) a = behindSheet(a);
                float v = a + (w - a) * weight;
                if (v < min) min = v;
                if (v > max) max = v;
                sum += v;
                count++;
            }
        }
        out[0] = min;
        out[1] = max;
        out[2] = count > 0 ? sum / count : guess;
        return (weight > 0.99f || app != null) && (weight < 0.01f || wall != null);
    }

    private static float srgbToLinearFast(float v) {
        if (v <= 0f) return 0f;
        if (v >= 1f) return 1f;
        return SRGB_TO_LINEAR[(int) (v * 255f + 0.5f)];
    }

    /** How a linear app luminance looks through the sheet: glass gain, then its veils. */
    private float behindSheet(float linear) {
        if (!isSystemDarkMode()) {
            float seen = linearToSrgb(linear) * (1f - SHEET_GAIN * linear);
            return srgbToLinearFast(seen + (1f - seen) * mCurtainVeil);
        }
        float keep = (1f - SHEET_GAIN * linear) * (1f - sheetVeil()) * (1f - mCurtainVeil);
        return linear * srgbToLinearFast(keep);
    }

    /** Only the dark theme dims the app behind the sheet. */
    float sheetVeil() { return isSystemDarkMode() ? SHEET_VEIL : 0f; }

    /** Extra veil the sheet puts over a bright app, 0..1. */
    void setCurtainVeil(float veil) { mCurtainVeil = veil; }

    private static int cell(float pos, int size, int cells) {
        return Math.max(0, Math.min(cells - 1, (int) (pos * cells / Math.max(1, size))));
    }

    /**
     * Picks dark ink when it stays more readable than white on the worst part of the backdrop.
     * The margin keeps the choice from flickering while the panel moves.
     */
    static boolean prefersDarkInk(float[] lum, boolean current) {
        float white = 1.05f / (lum[1] + 0.05f);
        float dark = (lum[0] + 0.05f) / 0.0616f;
        return dark > white * (current ? 0.8f : 1.25f);
    }

    static float linearToSrgb(float v) {
        if (v <= 0f) return 0f;
        if (v >= 1f) return 1f;
        return LINEAR_TO_SRGB[(int) (v * 255f + 0.5f)];
    }

    /** Average luminance per grid cell. Worker thread. */
    private static float[] luminanceGrid(Bitmap bmp) {
        if (bmp == null || bmp.isRecycled()) return null;
        int w = bmp.getWidth(), h = bmp.getHeight();
        if (w < LUM_W || h < LUM_H) return null;
        int[] px = new int[w * h];
        bmp.getPixels(px, 0, w, 0, 0, w, h);
        float[] sum = new float[LUM_W * LUM_H];
        int[] count = new int[LUM_W * LUM_H];
        for (int y = 0; y < h; y++) {
            int row = (y * LUM_H / h) * LUM_W;
            for (int x = 0; x < w; x++) {
                int c = px[y * w + x];
                int i = row + x * LUM_W / w;
                sum[i] += 0.2126f * SRGB_TO_LINEAR[(c >> 16) & 0xff]
                        + 0.7152f * SRGB_TO_LINEAR[(c >> 8) & 0xff]
                        + 0.0722f * SRGB_TO_LINEAR[c & 0xff];
                count[i]++;
            }
        }
        for (int i = 0; i < sum.length; i++) sum[i] /= Math.max(1, count[i]);
        return sum;
    }

    public void setUnlocked(boolean unlocked) {
        if (mUnlocked == unlocked) return;
        mUnlocked = unlocked;
        endCapture();
    }

    public void refreshTintSetting() {
        try {
            float v = Settings.System.getFloat(mAppCtx.getContentResolver(), SETTING_GLASS_TINT, 0.5f);
            mGlassTintLevel = Math.max(0f, Math.min(1f, v));
        } catch (Throwable ignored) {
            mGlassTintLevel = 0.5f;
        }
    }

    public float getGlassTintLevel() { return mGlassTintLevel; }

    public boolean isSystemDarkMode() {
        int ui = mAppCtx.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return ui == Configuration.UI_MODE_NIGHT_YES;
    }

    public boolean isBackdropLight(boolean live) {
        return live ? mLiveBackdropLight : mWallpaperBackdropLight;
    }

    public boolean isClockBackdropLight(boolean live) {
        if (mCurtainActive && mUnlocked) return isFastTranslucentMode() ? false : mCurtainStatusLight;
        return live ? mLiveBackdropLight : mWallpaperClockLight;
    }

    public boolean useLightGlassStyle(boolean live) {
        // Control Center keeps white ink on both themes; drawBackdrop() dims a bright app instead.
        if (live) return false;
        // The panel header asks with false; fast translucent NC shares the same smoked dark sheet.
        if (mCurtainActive && mUnlocked) return isFastTranslucentMode() ? false : mCurtainHeaderLight;
        return isBackdropLight(useAppBackground());
    }

    /** sRGB brightness of the app behind Control Center, 0..1. */
    float appBrightness() {
        float[] app = mAppLum;
        if (app == null) return mLiveBackdropLight ? 0.9f : 0.15f;
        float sum = 0f;
        for (float v : app) sum += v;
        return linearToSrgb(sum / app.length);
    }

    private LinearGradient mVeilGradient;
    private int mVeilKey = -1;

    /** Dark veil that is strongest at the top, as in the reference, and grows with brightness. */
    private void drawVeil(Canvas canvas, int width, int height, float amount, float extra) {
        float bright = Math.max(0f, Math.min(1f, (appBrightness() - 0.25f) / 0.55f));
        boolean dark = isSystemDarkMode();
        float strong = dark ? 0.15f + 0.37f * bright : 0.08f + 0.14f * bright;
        float weak = dark ? 0.15f + 0.19f * bright : 0.06f + 0.03f * bright;
        int top = Math.round(255f * Math.max(0.05f, Math.min(0.80f, strong + extra)));
        int bottom = Math.round(255f * Math.max(0.05f, Math.min(0.75f, weak + extra)));
        int key = ((height * 31 + top) * 257) + bottom;
        if (mVeilGradient == null || key != mVeilKey) {
            mVeilKey = key;
            mVeilGradient = new LinearGradient(0f, 0f, 0f, height, Color.argb(top, 16, 17, 24),
                    Color.argb(bottom, 16, 17, 24), Shader.TileMode.CLAMP);
        }
        mWash.setShader(mVeilGradient);
        mWash.setAlpha(Math.round(255f * amount));
        canvas.drawRect(0, 0, width, height, mWash);
        mWash.setShader(null);
        mWash.setAlpha(255);
    }

    private void refreshCards() {
        synchronized (mCards) {
            for (IosLiquidGlassDrawable card : mCards.keySet()) {
                if (card != null) card.refreshSource();
            }
        }
    }

    public boolean useAppBackground() { return getWallpaperWeight() < 0.5f; }

    public boolean isNativeLiveBlurEnabled() {
        return com.android.systemui.statusbar.NotificationShadeDepthController
                .get(mAppCtx).isNativeBlurActive()
                && mConfig.isEnabled() && !mConfig.isReduceTransparency();
    }

    /** True when system-level GPU blur is disabled (pure lightweight translucent glass). */
    public boolean isFastTranslucentMode() {
        return !com.android.systemui.statusbar.NotificationShadeDepthController
                .get(mAppCtx).isNativeBlurActive();
    }

    public void drawBackdrop(Canvas canvas, int width, int height, float fraction) {
        drawBackdrop(canvas, width, height, fraction, 0f);
    }

    public void drawBackdropRoundRect(Canvas canvas, float left, float top, float right, float bottom,
            float cornerRadius, int width, int height, float fraction) {
        if (isFastTranslucentMode()) {
            float p = Math.max(0f, Math.min(1f, fraction));
            float amount = 1f - (1f - p) * (1f - p);
            boolean dark = isSystemDarkMode();
            int topA = Math.round(255f * (dark ? 0.80f : 0.68f));
            int botA = Math.round(255f * (dark ? 0.72f : 0.60f));
            int r = dark ? 14 : 22, g = dark ? 16 : 25, b = dark ? 24 : 36;
            int key = (((height * 31 + topA) * 257) + botA) ^ (dark ? 0x1000000 : 0x2000000);
            if (mVeilGradient == null || key != mVeilKey) {
                mVeilKey = key;
                mVeilGradient = new LinearGradient(0f, 0f, 0f, height,
                        Color.argb(topA, r, g, b), Color.argb(botA, r, g, b),
                        Shader.TileMode.CLAMP);
            }
            mWash.setShader(mVeilGradient);
            mWash.setAlpha(Math.round(255f * amount));
            if (cornerRadius > 0.5f) {
                canvas.drawRoundRect(left, top, right, bottom, cornerRadius, cornerRadius, mWash);
            } else {
                canvas.drawRect(left, Math.max(0f, top), right, bottom, mWash);
            }
            mWash.setShader(null);
            mWash.setAlpha(255);
            return;
        }
        if (isNativeLiveBlurEnabled()) {
            float p = Math.max(0f, Math.min(1f, fraction));
            float amount = 1f - (1f - p) * (1f - p);
            float frostBias = (mConfig.getTint() - LumaGlassConfig.DEF_TINT) * 0.38f;
            float bright = Math.max(0f, Math.min(1f, (appBrightness() - 0.25f) / 0.55f));
            boolean dark = isSystemDarkMode();
            float strong = dark ? 0.15f + 0.37f * bright : 0.08f + 0.14f * bright;
            float weak = dark ? 0.15f + 0.19f * bright : 0.06f + 0.03f * bright;
            int topA = Math.round(255f * Math.max(0.05f, Math.min(0.80f, strong + frostBias)));
            int botA = Math.round(255f * Math.max(0.05f, Math.min(0.75f, weak + frostBias)));
            int key = ((height * 31 + topA) * 257) + botA;
            if (mVeilGradient == null || key != mVeilKey) {
                mVeilKey = key;
                mVeilGradient = new LinearGradient(0f, 0f, 0f, height, Color.argb(topA, 16, 17, 24),
                        Color.argb(botA, 16, 17, 24), Shader.TileMode.CLAMP);
            }
            mWash.setShader(mVeilGradient);
            mWash.setAlpha(Math.round(255f * amount));
            canvas.drawRoundRect(left, top, right, bottom, cornerRadius, cornerRadius, mWash);
            mWash.setShader(null);
            mWash.setAlpha(255);
            return;
        }
        int save = canvas.save();
        canvas.clipRect(left, Math.max(0f, top), right, bottom);
        drawBackdrop(canvas, width, height, fraction, 0f);
        canvas.restoreToCount(save);
    }

    public void drawBackdropPath(Canvas canvas, android.graphics.Path path, int width, int height, float fraction) {
        if (isNativeLiveBlurEnabled()) {
            float p = Math.max(0f, Math.min(1f, fraction));
            float amount = 1f - (1f - p) * (1f - p);
            float frostBias = (mConfig.getTint() - LumaGlassConfig.DEF_TINT) * 0.38f;
            float bright = Math.max(0f, Math.min(1f, (appBrightness() - 0.25f) / 0.55f));
            boolean dark = isSystemDarkMode();
            float strong = dark ? 0.15f + 0.37f * bright : 0.08f + 0.14f * bright;
            float weak = dark ? 0.15f + 0.19f * bright : 0.06f + 0.03f * bright;
            int top = Math.round(255f * Math.max(0.05f, Math.min(0.80f, strong + frostBias)));
            int bottom = Math.round(255f * Math.max(0.05f, Math.min(0.75f, weak + frostBias)));
            int key = ((height * 31 + top) * 257) + bottom;
            if (mVeilGradient == null || key != mVeilKey) {
                mVeilKey = key;
                mVeilGradient = new LinearGradient(0f, 0f, 0f, height, Color.argb(top, 16, 17, 24),
                        Color.argb(bottom, 16, 17, 24), Shader.TileMode.CLAMP);
            }
            mWash.setShader(mVeilGradient);
            mWash.setAlpha(Math.round(255f * amount));
            canvas.drawPath(path, mWash);
            mWash.setShader(null);
            mWash.setAlpha(255);
            return;
        }
        int save = canvas.save();
        canvas.clipPath(path);
        drawBackdrop(canvas, width, height, fraction, 0f);
        canvas.restoreToCount(save);
    }

    public void drawBackdrop(Canvas canvas, int width, int height, float fraction, float extraDim) {
        float p = Math.max(0f, Math.min(1f, fraction));
        float amount = 1f - (1f - p) * (1f - p);
        // When native SurfaceFlinger real-time cross-window blur is enabled at runtime,
        // keep the window surface translucent so live apps/videos blur dynamically underneath.
        if (isFastTranslucentMode()) {
            boolean dark = isSystemDarkMode();
            int topA = Math.round(255f * Math.min(0.86f, (dark ? 0.80f : 0.68f) + extraDim * 0.14f));
            int botA = Math.round(255f * Math.min(0.80f, (dark ? 0.72f : 0.60f) + extraDim * 0.14f));
            int r = dark ? 14 : 22, g = dark ? 16 : 25, b = dark ? 24 : 36;
            int key = (((height * 31 + topA) * 257) + botA) ^ (dark ? 0x1000000 : 0x2000000);
            if (mVeilGradient == null || key != mVeilKey) {
                mVeilKey = key;
                mVeilGradient = new LinearGradient(0f, 0f, 0f, height,
                        Color.argb(topA, r, g, b), Color.argb(botA, r, g, b),
                        Shader.TileMode.CLAMP);
            }
            mWash.setShader(mVeilGradient);
            mWash.setAlpha(Math.round(255f * amount));
            canvas.drawRect(0, 0, width, height, mWash);
            mWash.setShader(null);
            mWash.setAlpha(255);
            return;
        }
        boolean nativeLiveBlur = isNativeLiveBlurEnabled();
        Bitmap bg = mLiveBackdropBlur;
        boolean sampled = !nativeLiveBlur && bg != null && !bg.isRecycled()
                && mConfig.isEnabled() && !mConfig.isReduceTransparency();
        if (sampled) {
            mDst.set(0, 0, width, height);
            mBackdrop.setAlpha(Math.round(248f * amount));
            canvas.drawBitmap(bg, null, mDst, mBackdrop);
        }
        if (nativeLiveBlur) {
            float frostBias = (mConfig.getTint() - LumaGlassConfig.DEF_TINT) * 0.38f;
            drawVeil(canvas, width, height, amount, frostBias + extraDim * 0.18f);
            return;
        }
        float frostBias = (mConfig.getTint() - LumaGlassConfig.DEF_TINT) * 0.45f;
        if (sampled) {
            drawVeil(canvas, width, height, amount, frostBias + extraDim * 0.26f);
            return;
        }
        float solid = Math.min(0.80f, 0.58f + extraDim * 0.18f);
        mWash.setColor(Color.argb(Math.round(255f * solid * amount), 8, 10, 15));
        canvas.drawRect(0, 0, width, height, mWash);
    }

    private void scheduleLiveRefresh() {
        // On Android 10 (API 29), SurfaceControl.screenshot() cannot exclude SystemUI's own
        // layer; recapturing while Control Center is open creates a self-capture feedback halo.
        // We capture one clean pre-open snapshot per session and re-blur it on GPU whenever
        // optical settings change.
    }

    public void endCapture() {
        ++mSession;
        mLiveCaptureActive = false;
        mOverApp = false;
        mLiveTickScheduled = false;
        mMainHandler.removeCallbacks(mLiveRefreshTick);
        mReady = null;
        mLiveBackdropBlur = mLiveGlassBlur = null;
        mLiveGlassShader = null;
        mAppLum = null;
        mLiveGen++;
        refreshCards();
    }

    public void onReady(Runnable ready) { mReady = ready; }

    public static void setWallpaperOffsets(int x, int y) { sWallpaperX = x; sWallpaperY = y; }

    private boolean wallpaperReady() {
        if (mWallpaperStale || mWallpaperUser != KeyguardUpdateMonitor.getCurrentUser()) {
            return false;
        }
        if (mLiveWallpaper) return true;
        return mWallpaperFull != null && mWallpaperGlassBlur != null
                && (mWallpaperIsLock || mCropX == sWallpaperX && mCropY == sWallpaperY)
                && mCropWidth == mScreenW && mCropHeight == mScreenH;
    }

    public void updateDisplayMetrics() {
        if (mWm == null) return;
        DisplayMetrics dm = new DisplayMetrics();
        Display d = mWm.getDefaultDisplay();
        if (d != null) {
            d.getRealMetrics(dm);
            if (dm.widthPixels > 0 && dm.heightPixels > 0) {
                mScreenW = dm.widthPixels;
                mScreenH = dm.heightPixels;
                if (dm.density > 0.5f) mDensity = dm.density;
            }
        }
    }

    private void registerWallpaperObserver() {
        if (mWallpaperReceiverRegistered) return;
        try {
            IntentFilter f = new IntentFilter(Intent.ACTION_WALLPAPER_CHANGED);
            mAppCtx.registerReceiverAsUser(new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    invalidateWallpaper();
                    ensureWallpaperAsync(null);
                }
            }, UserHandle.ALL, f, null, null);
            mWallpaperReceiverRegistered = true;
        } catch (Throwable ignored) {}
    }

    private void ensureRsLocked() {
        if (mRs == null) {
            mRs = RenderScript.create(mAppCtx);
            mBlurScript = ScriptIntrinsicBlur.create(mRs, Element.U8_4(mRs));
        }
    }

    private static float sampleMeanLuminance(Bitmap bmp, float yStart, float yEnd) {
        if (bmp == null || bmp.isRecycled()) return 0.15f;
        int w = bmp.getWidth(), h = bmp.getHeight();
        if (w <= 0 || h <= 0) return 0.15f;
        float sum = 0f;
        int count = 0;
        for (int r = 0; r < 4; r++) {
            float yf = yStart + (yEnd - yStart) * ((r + 0.5f) / 4f);
            int y = Math.max(0, Math.min(h - 1, Math.round(yf * h)));
            for (int c = 0; c < 5; c++) {
                float xf = 0.12f + 0.76f * (c / 4f);
                int x = Math.max(0, Math.min(w - 1, Math.round(xf * w)));
                sum += Color.luminance(bmp.getPixel(x, y));
                count++;
            }
        }
        return count > 0 ? sum / count : 0.15f;
    }

    private Bitmap blurBackdropWorker(Bitmap src, float blurDp, float captureScale, boolean live) {
        if (src == null || src.isRecycled()) return null;
        Bitmap gpuOut = mGpu.uploadAndBlurBackdrop(src, blurDp, mDensity, captureScale, live);
        if (gpuOut != null) return gpuOut;

        synchronized (mRsLock) {
            float rsRadius = Math.max(1f, Math.min(25f, blurDp * mDensity * captureScale));
            return blurWithSaturationLocked(src, rsRadius, mConfig.getSaturation(), 1.0f);
        }
    }

    private Bitmap blurWithSaturationLocked(Bitmap src, float radius, float sat, float lumScale) {
        if (src == null || src.isRecycled()) return null;
        ensureRsLocked();
        int w = src.getWidth(), h = src.getHeight();
        Bitmap work = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(work);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        if (Math.abs(sat - 1f) > 0.01f || Math.abs(lumScale - 1f) > 0.01f) {
            ColorMatrix cm = new ColorMatrix();
            cm.setSaturation(sat);
            if (Math.abs(lumScale - 1f) > 0.01f) {
                ColorMatrix lum = new ColorMatrix(new float[]{
                        lumScale, 0, 0, 0, 4f,
                        0, lumScale, 0, 0, 4f,
                        0, 0, lumScale, 0, 4f,
                        0, 0, 0, 1f, 0
                });
                cm.postConcat(lum);
            }
            p.setColorFilter(new ColorMatrixColorFilter(cm));
        }
        c.drawBitmap(src, 0, 0, p);

        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Allocation inAlloc = Allocation.createFromBitmap(mRs, work);
        Allocation outAlloc = Allocation.createFromBitmap(mRs, out);
        mBlurScript.setRadius(Math.max(1f, Math.min(25f, radius)));
        mBlurScript.setInput(inAlloc);
        mBlurScript.forEach(outAlloc);
        outAlloc.copyTo(out);
        inAlloc.destroy();
        outAlloc.destroy();
        work.recycle();
        return out;
    }

    void requestGlasmioTile(IosLiquidGlassDrawable card, boolean live,
            int locX, int locY, int w, int h, float radiusPx, boolean dark,
            float frostOverride, float bendOverride,
            int expectedBackdropGen, int expectedConfigGen, Bitmap reuse) {
        if (isFastTranslucentMode()) { card.clearPendingBake(); return; }
        final WeakReference<IosLiquidGlassDrawable> ref = new WeakReference<>(card);
        final int sw = mScreenW;
        final int sh = mScreenH;
        final float dens = mDensity;
        mWorkerHandler.post(() -> {
            IosLiquidGlassDrawable target = ref.get();
            if (target == null) return;
            int curGen = live ? mLiveGen : mWallpaperGen;
            if (curGen != expectedBackdropGen || mConfig.getGeneration() != expectedConfigGen) {
                target.clearPendingBake();
                return;
            }
            Bitmap rendered = mGpu.renderGlassCard(live, sw, sh, locX, locY, w, h,
                    radiusPx, dens, dark, mConfig, frostOverride, bendOverride, reuse);
            mMainHandler.post(() -> {
                IosLiquidGlassDrawable t = ref.get();
                if (t != null) {
                    t.onGlasmioTileReady(rendered, expectedBackdropGen, expectedConfigGen,
                            locX, locY, w, h, dark);
                }
            });
        });
    }

    public void beginCapture() {
        mUnlocked = true;
        if (isFastTranslucentMode()) {
            ++mSession;
            mLiveTickScheduled = false;
            mMainHandler.removeCallbacks(mLiveRefreshTick);
            mCaptureStarted = android.os.SystemClock.uptimeMillis();
            mOverApp = true;
            mLiveCaptureActive = true;
            mLiveBackdropBlur = null;
            mLiveGlassBlur = null;
            mLiveGlassShader = null;
            mAppLum = null;
            mLiveBackdropLight = com.android.systemui.Dependency
                    .get(com.android.systemui.statusbar.phone.LightBarController.class)
                    .hasLightStatusBar();
            return;
        }
        final boolean nativeLive = isNativeLiveBlurEnabled();
        if (!nativeLive) {
            endCapture();
        } else {
            ++mSession;
            mLiveTickScheduled = false;
            mMainHandler.removeCallbacks(mLiveRefreshTick);
        }
        mCaptureStarted = android.os.SystemClock.uptimeMillis();
        // Fast non-blocking UI-thread seed; move all Binder IPCs (ATM/Wallpaper/Settings) off main thread.
        mOverApp = true;
        mLiveBackdropLight = com.android.systemui.Dependency
                .get(com.android.systemui.statusbar.phone.LightBarController.class)
                .hasLightStatusBar();
        if (nativeLive) {
            mLiveCaptureActive = true;
            mLiveBackdropBlur = null;
            mLiveGlassBlur = null;
            mLiveGlassShader = null;
            final int session = mSession;
            mWorkerHandler.post(() -> {
                if (session != mSession) return;
                refreshTintSetting();
                boolean overApp = true;
                try {
                    android.app.ActivityManager.RunningTaskInfo top =
                            com.android.systemui.shared.system.ActivityManagerWrapper.getInstance().getRunningTask();
                    overApp = top == null || top.configuration.windowConfiguration.getActivityType()
                            != android.app.WindowConfiguration.ACTIVITY_TYPE_HOME
                            || WallpaperManager.getInstance(mAppCtx).getWallpaperInfo() != null;
                } catch (Throwable ignored) {}
                mOverApp = overApp;
                if (!overApp) mLiveBackdropLight = mHomeWallpaperLight;
                if (session == mSession) measureApp(session);
            });
            return;
        }
        refreshTintSetting();
        mLiveCaptureActive = true;
        final int id = mSession;
        if (android.app.ActivityManager.isLowRamDeviceStatic()
                || !android.animation.ValueAnimator.areAnimatorsEnabled()) return;
        mWorkerHandler.post(() -> {
            if (id == mSession) capture(id, false);
        });
        scheduleLiveRefresh();
    }

    /**
     * Reads how bright the app is before the panel covers it. Only a tiny brightness grid is
     * kept; protected content is left unknown.
     */
    private void measureApp(int id) {
        Bitmap hw = null;
        Bitmap copy = null;
        try {
            int rot = mWm != null && mWm.getDefaultDisplay() != null
                    ? mWm.getDefaultDisplay().getRotation() : 0;
            // Same rotation mapping as SurfaceControl.screenshot().
            if (rot == android.view.Surface.ROTATION_90) rot = android.view.Surface.ROTATION_270;
            else if (rot == android.view.Surface.ROTATION_270) rot = android.view.Surface.ROTATION_90;
            SurfaceControl.ScreenshotGraphicBuffer shot = SurfaceControl.screenshotToBuffer(
                    SurfaceControl.getInternalDisplayToken(), new Rect(),
                    LUM_W * 4, LUM_H * 4, false, rot);
            if (shot == null || shot.containsSecureLayers()) return;
            hw = Bitmap.wrapHardwareBuffer(shot.getGraphicBuffer(), shot.getColorSpace());
            if (hw == null) return;
            copy = hw.copy(Bitmap.Config.ARGB_8888, false);
            final float[] lum = luminanceGrid(copy);
            if (lum == null) return;
            mMainHandler.post(() -> {
                if (id != mSession) return;
                mAppLum = lum;
                if (mReady != null) mReady.run();
            });
        } catch (Throwable t) {
            Log.w(TAG, "App brightness unavailable: " + t.getMessage());
        } finally {
            if (copy != null) copy.recycle();
            if (hw != null) hw.recycle();
        }
    }

    private void capture(int id, boolean isRefresh) {
        updateDisplayMetrics();
        int sw = Math.max(96, Math.round(mScreenW * SCALE_LIVE));
        int sh = Math.max(96, Math.round(mScreenH * SCALE_LIVE));
        int rot = (mWm != null && mWm.getDefaultDisplay() != null)
                ? mWm.getDefaultDisplay().getRotation() : 0;

        Bitmap raw = null;
        try {
            raw = SurfaceControl.screenshot(new Rect(), sw, sh, false, rot);
        } catch (Throwable t) {
            if (!isRefresh) Log.w(TAG, "SurfaceControl.screenshot unavailable: " + t.getMessage());
        }
        if (raw == null) return;

        Bitmap soft = null;
        try {
            soft = raw.copy(Bitmap.Config.ARGB_8888, false);
        } catch (Throwable t) {
            if (!isRefresh) Log.w(TAG, "screenshot copy failed: " + t.getMessage());
        } finally {
            raw.recycle();
        }
        if (soft == null) return;

        try {
            float blurDp = mConfig.getBlurDp();
            Bitmap softBackdrop = blurBackdropWorker(soft, Math.max(15.0f, blurDp), SCALE_LIVE, true);
            Bitmap blurred = blurBackdropWorker(soft, blurDp, SCALE_LIVE, true);
            if (id != mSession || blurred == null) {
                soft.recycle();
                return;
            }
            final Bitmap panelBg = softBackdrop != null ? softBackdrop : blurred;
            boolean isLight = sampleMeanLuminance(blurred, 0.12f, 0.85f) > 0.56f;
            final float[] lum = luminanceGrid(soft);
            Bitmap oldRaw = mLiveRaw;
            mLiveRaw = soft;
            if (oldRaw != null && oldRaw != soft && !oldRaw.isRecycled()) {
                oldRaw.recycle();
            }
            mMainHandler.post(() -> {
                if (id != mSession) return;
                mLiveBackdropBlur = panelBg;
                mLiveGlassBlur = blurred;
                mLiveBackdropLight = isLight;
                mAppLum = lum;
                mLiveGlassShader = new BitmapShader(blurred, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
                ++mLiveGen;
                refreshCards();
                if (!isRefresh && mReady != null) mReady.run();
            });
        } catch (Throwable t) {
            Log.w(TAG, "Live backdrop blur failed: " + t.getMessage());
            soft.recycle();
        }
    }

    /** Marks the wallpaper for reloading. The old one stays visible until the new one is ready. */
    public void invalidateWallpaper() { mWallpaperStale = true; }

    public void ensureWallpaperAsync(Runnable onReady) {
        updateDisplayMetrics();
        mWorkerHandler.post(() -> {
            ensureWallpaperSync();
            if (onReady != null) mMainHandler.post(onReady);
        });
    }

    private Bitmap loadLockWallpaper(WallpaperManager wm, int user) {
        ParcelFileDescriptor fd = null;
        try {
            fd = wm.getWallpaperFile(WallpaperManager.FLAG_LOCK, user);
            return fd == null ? null : BitmapFactory.decodeFileDescriptor(fd.getFileDescriptor());
        } catch (Throwable t) {
            Log.w(TAG, "Lock wallpaper unavailable: " + t.getMessage());
            return null;
        } finally {
            if (fd != null) try { fd.close(); } catch (java.io.IOException ignored) {}
        }
    }

    /** Visible part of the home wallpaper, following the launcher offsets. */
    private static Rect homeCrop(Bitmap source, int width, int height, int ox, int oy) {
        int bw = source.getWidth(), bh = source.getHeight();
        float scale = Math.min(1f, Math.min((float) bw / width, (float) bh / height));
        int vw = Math.max(1, Math.round(width * scale));
        int vh = Math.max(1, Math.round(height * scale));
        int left = Math.max(0, Math.min(bw - vw, -ox));
        int top = Math.max(0, Math.min(bh - vh, -oy));
        return new Rect(left, top, left + vw, top + vh);
    }

    /** Same crop as LockscreenWallpaper.WallpaperDrawable: left aligned, centred vertically. */
    private static Rect lockCrop(Bitmap source, int width, int height) {
        int bw = source.getWidth(), bh = source.getHeight();
        float scale = Math.max(1f, bw * height > width * bh
                ? (float) height / bh : (float) width / bw);
        int vw = Math.max(1, Math.min(bw, Math.round(width / scale)));
        int vh = Math.max(1, Math.min(bh, Math.round(height / scale)));
        int top = (bh - vh) / 2;
        return new Rect(0, top, vw, top + vh);
    }

    private static Bitmap crop(Bitmap source, Rect src, int width, int height) {
        Bitmap out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        Bitmap readable = source.getConfig() == Bitmap.Config.HARDWARE
                ? source.copy(Bitmap.Config.ARGB_8888, false) : source;
        new Canvas(out).drawBitmap(readable, src, new Rect(0, 0, width, height),
                new Paint(Paint.FILTER_BITMAP_FLAG));
        if (readable != source) readable.recycle();
        return out;
    }

    /** A live wallpaper has no bitmap, so only its published main colour can guide contrast. */
    private void publishLiveWallpaper(WallpaperManager wm, int user, int systemId, int lockId) {
        float lum = 0.05f;
        try {
            android.app.WallpaperColors colors =
                    wm.getWallpaperColors(WallpaperManager.FLAG_SYSTEM, user);
            if (colors != null) lum = colors.getPrimaryColor().luminance();
        } catch (Throwable ignored) {}
        final float mean = lum;
        final float[] grid = new float[LUM_W * LUM_H];
        java.util.Arrays.fill(grid, mean);
        mWallpaperUser = user;
        mSystemWallpaperId = systemId;
        mLockWallpaperId = lockId;
        mLiveWallpaper = true;
        mWallpaperIsLock = false;
        mWallpaperStale = false;
        mMainHandler.post(() -> {
            mWallpaperFull = mWallpaperSharp = mWallpaperSmallRaw = null;
            mWallpaperGlassBlur = mWallpaperClockBlur = null;
            mWallpaperGlassShader = mWallpaperClockShader = null;
            mWallLum = grid;
            mHomeDiffers = false;
            mHomeSmallRaw = mHomeGlassBlur = mHomeSharp = mHomeFull = null;
            mHomeLum = null;
            mWallpaperBackdropLight = mHomeWallpaperLight = mean > 0.30f;
            mWallpaperClockLight = mean > 0.24f;
            mWallpaperGen++;
            refreshCards();
        });
    }

    private void ensureWallpaperSync() {
        updateDisplayMetrics();
        try {
            WallpaperManager wm = WallpaperManager.getInstance(mAppCtx);
            int user = KeyguardUpdateMonitor.getCurrentUser();
            int systemId = wm.getWallpaperIdForUser(WallpaperManager.FLAG_SYSTEM, user);
            int lockId = wm.getWallpaperIdForUser(WallpaperManager.FLAG_LOCK, user);
            if (wallpaperReady() && systemId == mSystemWallpaperId && lockId == mLockWallpaperId) {
                return;
            }
            // A change that lands while this loads marks the wallpaper stale again.
            mWallpaperStale = false;
            int width = mScreenW, height = mScreenH;
            int ox = sWallpaperX, oy = sWallpaperY;
            boolean liveHome = wm.getWallpaperInfo(user) != null;
            Bitmap lock = loadLockWallpaper(wm, user);
            if (lock == null && liveHome) {
                publishLiveWallpaper(wm, user, systemId, lockId);
                return;
            }
            // For a live wallpaper this would return an unrelated still image.
            Bitmap home = liveHome ? null : wm.getBitmapAsUser(user, false);
            if (home != null && home.isRecycled()) home = null;
            boolean isLock = lock != null;
            Bitmap source = isLock ? lock : home;
            if (source == null) {
                mWallpaperStale = true;
                return;
            }
            Rect src = isLock ? lockCrop(source, width, height)
                    : homeCrop(source, width, height, ox, oy);
            Bitmap screen = crop(source, src, width, height);
            int fw = Math.min(width, 640);
            int fh = Math.max(1, Math.round((float) fw * height / width));
            Bitmap full = crop(source, src, fw, fh);

            int sw = Math.max(96, Math.round(width * SCALE_WALLPAPER_GLASS));
            int sh = Math.max(96, Math.round(height * SCALE_WALLPAPER_GLASS));
            Bitmap small = Bitmap.createScaledBitmap(full, sw, sh, true);
            Boolean homeLight = null;
            final Bitmap homeSmall = isLock && home != null
                    ? crop(home, homeCrop(home, width, height, ox, oy), sw, sh) : null;
            Bitmap homeScreen = homeSmall == null ? null
                    : crop(home, homeCrop(home, width, height, ox, oy), width, height);
            final Bitmap homeFull = homeScreen == null ? null
                    : Bitmap.createScaledBitmap(homeScreen, fw, fh, true);
            Bitmap homeUploaded = null;
            try {
                if (homeScreen != null) {
                    homeUploaded = homeScreen.copy(Bitmap.Config.HARDWARE, false);
                }
            } catch (Throwable ignored) {}
            final Bitmap homeSharp = homeUploaded != null ? homeUploaded : homeScreen;
            final Bitmap homeGlass = homeSmall == null ? null : blurHome(homeSmall);
            final float[] homeLum = luminanceGrid(homeSmall);
            if (homeSmall != null) {
                homeLight = sampleMeanLuminance(homeSmall, 0.25f, 0.85f) > 0.30f;
            }
            if (isLock) lock.recycle();

            // Upload here so the first frame of the panel does not have to.
            Bitmap uploaded = null;
            try {
                uploaded = screen.copy(Bitmap.Config.HARDWARE, false);
            } catch (Throwable ignored) {}
            final Bitmap sharp = uploaded != null ? uploaded : screen;
            if (uploaded != null) screen.recycle();

            float[] lum = luminanceGrid(small);
            Bitmap glass = blurBackdropWorker(small, mConfig.getBlurDp(), SCALE_WALLPAPER_GLASS, false);
            Bitmap clockGlass;
            synchronized (mRsLock) {
                clockGlass = blurWithSaturationLocked(small, 13.5f, 1.22f, 1.05f);
            }
            boolean glassLight = glass != null && sampleMeanLuminance(glass, 0.25f, 0.85f) > 0.30f;
            boolean clockLight = clockGlass != null
                    && sampleMeanLuminance(clockGlass, 0.12f, 0.27f) > 0.24f;
            boolean homeIsLight = homeLight != null ? homeLight : glassLight;

            mCropX = ox;
            mCropY = oy;
            mCropWidth = width;
            mCropHeight = height;
            mWallpaperUser = user;
            mSystemWallpaperId = systemId;
            mLockWallpaperId = lockId;
            mWallpaperIsLock = isLock;
            mLiveWallpaper = false;
            // Swap everything in one main-thread step so a frame never mixes two wallpapers.
            mMainHandler.post(() -> {
                mWallpaperFull = full;
                mWallpaperSharp = sharp;
                mWallpaperSmallRaw = small;
                mWallLum = lum;
                mHomeWallpaperLight = homeIsLight;
                mHomeDiffers = isLock;
                mHomeSmallRaw = homeSmall;
                mHomeSharp = homeSharp;
                mHomeFull = homeFull;
                mHomeGlassBlur = homeGlass;
                mHomeLum = homeLum;
                if (glass != null) {
                    mWallpaperGlassBlur = glass;
                    mWallpaperGlassShader = new BitmapShader(glass, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
                    mWallpaperBackdropLight = glassLight;
                }
                if (clockGlass != null) {
                    mWallpaperClockBlur = clockGlass;
                    mWallpaperClockShader = new BitmapShader(clockGlass, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
                    mWallpaperClockLight = clockLight;
                }
                mWallpaperGen++;
                refreshCards();
            });
        } catch (Throwable t) {
            mWallpaperStale = true;
            Log.w(TAG, "Wallpaper capture failed: " + t.getMessage());
        }
    }

    /** Screen-sized wallpaper for the Notification Center, normally a hardware bitmap. */
    public Bitmap getWallpaperSharp() { return mWallpaperSharp; }
    public Bitmap getLiveBackdropBlur() { return mLiveBackdropBlur; }
    public Bitmap getLiveGlassBlur() { return mLiveGlassBlur; }
    public BitmapShader getLiveGlassShader() { return mLiveGlassShader; }
    public Bitmap getWallpaperFull() { return mWallpaperFull; }
    public Bitmap getWallpaperGlassBlur() { return mWallpaperGlassBlur; }
    public BitmapShader getWallpaperGlassShader() { return mWallpaperGlassShader; }
    public Bitmap getWallpaperClockBlur() { return mWallpaperClockBlur; }
    public BitmapShader getWallpaperClockShader() { return mWallpaperClockShader; }
    public int getScreenWidth() { return mScreenW; }
    public int getScreenHeight() { return mScreenH; }
    public int getLiveGen() { return mLiveGen; }
    public int getWallpaperGen() { return mWallpaperGen; }
}
