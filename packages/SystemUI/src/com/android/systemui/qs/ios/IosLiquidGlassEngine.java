package com.android.systemui.qs.ios;

import android.app.KeyguardManager;
import android.app.WallpaperManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Shader;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.PowerManager;
import android.os.Process;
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

import java.lang.ref.WeakReference;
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
    private boolean mUnlocked;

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
                boolean isLight = sampleMeanLuminance(glass, 0.25f, 0.85f) > 0.56f;
                mMainHandler.post(() -> {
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
    }

    void trackCard(IosLiquidGlassDrawable card) {
        synchronized (mCards) {
            mCards.put(card, Boolean.TRUE);
        }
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
        return live ? mLiveBackdropLight : mWallpaperClockLight;
    }

    public boolean useLightGlassStyle(boolean live) {
        return !isSystemDarkMode() && isBackdropLight(live);
    }

    private void refreshCards() {
        synchronized (mCards) {
            for (IosLiquidGlassDrawable card : mCards.keySet()) {
                if (card != null) card.refreshSource();
            }
        }
    }

    boolean useAppBackground() { return mUnlocked; }

    public boolean isNativeLiveBlurEnabled() {
        return com.android.systemui.statusbar.NotificationShadeDepthController
                .get(mAppCtx).isNativeBlurActive()
                && mConfig.isEnabled() && !mConfig.isReduceTransparency();
    }

    public void drawBackdrop(Canvas canvas, int width, int height, float fraction) {
        drawBackdrop(canvas, width, height, fraction, 0f);
    }

    public void drawBackdrop(Canvas canvas, int width, int height, float fraction, float extraDim) {
        float p = Math.max(0f, Math.min(1f, fraction));
        float amount = 1f - (1f - p) * (1f - p);
        // When native SurfaceFlinger real-time cross-window blur is enabled at runtime,
        // keep the window surface translucent so live apps/videos blur dynamically underneath.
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
            boolean lightStyle = useLightGlassStyle(true);
            if (lightStyle) {
                float a = Math.max(0.10f, Math.min(0.42f, 0.20f + frostBias + extraDim * 0.14f));
                mWash.setColor(Color.argb(Math.round(255f * a * amount), 224, 230, 240));
            } else {
                float a = Math.max(0.08f, Math.min(0.46f, 0.18f + frostBias + extraDim * 0.22f));
                mWash.setColor(Color.argb(Math.round(255f * a * amount), 10, 12, 18));
            }
            canvas.drawRect(0, 0, width, height, mWash);
            return;
        }
        float frostBias = (mConfig.getTint() - LumaGlassConfig.DEF_TINT) * 0.45f;
        boolean lightStyle = useLightGlassStyle(true);
        if (lightStyle && sampled) {
            float baseAlpha = Math.max(0.14f, Math.min(0.52f, 0.24f + frostBias + extraDim * 0.18f));
            mWash.setColor(Color.argb(Math.round(255f * baseAlpha * amount), 220, 226, 236));
        } else {
            float baseAlpha = sampled
                    ? Math.max(0.08f, Math.min(0.48f, 0.14f + frostBias + extraDim * 0.26f))
                    : Math.min(0.80f, 0.58f + extraDim * 0.18f);
            mWash.setColor(Color.argb(Math.round(255f * baseAlpha * amount), 8, 10, 15));
        }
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
        mLiveTickScheduled = false;
        mMainHandler.removeCallbacks(mLiveRefreshTick);
        mReady = null;
        mLiveBackdropBlur = mLiveGlassBlur = null;
        mLiveGlassShader = null;
        mLiveGen++;
        refreshCards();
    }

    public void onReady(Runnable ready) { mReady = ready; }

    public static void setWallpaperOffsets(int x, int y) { sWallpaperX = x; sWallpaperY = y; }

    private boolean wallpaperReady() {
        return mWallpaperFull != null && mWallpaperGlassBlur != null
                && mCropX == sWallpaperX && mCropY == sWallpaperY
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
            mAppCtx.registerReceiver(new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    invalidateWallpaper();
                    ensureWallpaperAsync(null);
                }
            }, f);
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
        setUnlocked(true);
        refreshTintSetting();
        if (isNativeLiveBlurEnabled()) {
            mLiveCaptureActive = true;
            mLiveBackdropBlur = null;
            mLiveGlassBlur = null;
            mLiveGlassShader = null;
            return;
        }
        endCapture();
        mLiveCaptureActive = true;
        final int id = mSession;
        if (android.app.ActivityManager.isLowRamDeviceStatic()
                || !android.animation.ValueAnimator.areAnimatorsEnabled()) return;
        mWorkerHandler.post(() -> {
            if (id == mSession) capture(id, false);
        });
        scheduleLiveRefresh();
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

    public void invalidateWallpaper() {
        mWallpaperFull = null;
        mWallpaperSmallRaw = null;
        mWallpaperGlassBlur = null;
        mWallpaperClockBlur = null;
        mWallpaperGlassShader = null;
        mWallpaperClockShader = null;
        mWallpaperGen++;
    }

    public void ensureWallpaperAsync(Runnable onReady) {
        updateDisplayMetrics();
        if (wallpaperReady()) {
            if (onReady != null) mMainHandler.post(onReady);
            return;
        }
        mWorkerHandler.post(() -> {
            ensureWallpaperSync();
            if (onReady != null) mMainHandler.post(onReady);
        });
    }

    public void ensureWallpaperSync() {
        updateDisplayMetrics();
        if (wallpaperReady()) return;
        try {
            WallpaperManager wm = WallpaperManager.getInstance(mAppCtx);
            int width = mScreenW, height = mScreenH;
            int ox = sWallpaperX, oy = sWallpaperY;
            Bitmap source = wm.getBitmap(false);
            if (source == null || source.isRecycled()) return;
            int bw = source.getWidth(), bh = source.getHeight();
            float scale = Math.min(1f, Math.min((float) bw / width, (float) bh / height));
            int vw = Math.max(1, Math.round(width * scale));
            int vh = Math.max(1, Math.round(height * scale));
            int left = Math.max(0, Math.min(bw - vw, -ox));
            int top = Math.max(0, Math.min(bh - vh, -oy));
            int fw = Math.min(width, 640);
            int fh = Math.max(1, Math.round((float) fw * height / width));
            Bitmap full = Bitmap.createBitmap(fw, fh, Bitmap.Config.ARGB_8888);
            new Canvas(full).drawBitmap(source, new Rect(left, top, left + vw, top + vh),
                    new Rect(0, 0, fw, fh), new Paint(Paint.FILTER_BITMAP_FLAG));

            int sw = Math.max(96, Math.round(mScreenW * SCALE_WALLPAPER_GLASS));
            int sh = Math.max(96, Math.round(mScreenH * SCALE_WALLPAPER_GLASS));
            Bitmap small = Bitmap.createScaledBitmap(full, sw, sh, true);

            Bitmap glass = blurBackdropWorker(small, mConfig.getBlurDp(), SCALE_WALLPAPER_GLASS, false);
            Bitmap clockGlass;
            synchronized (mRsLock) {
                clockGlass = blurWithSaturationLocked(small, 13.5f, 1.22f, 1.05f);
            }

            mCropX = ox;
            mCropY = oy;
            mCropWidth = width;
            mCropHeight = height;
            mWallpaperFull = full;
            mWallpaperSmallRaw = small;
            if (glass != null) {
                mWallpaperGlassBlur = glass;
                mWallpaperGlassShader = new BitmapShader(glass, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
                mWallpaperBackdropLight = sampleMeanLuminance(glass, 0.25f, 0.85f) > 0.56f;
            }
            if (clockGlass != null) {
                mWallpaperClockBlur = clockGlass;
                mWallpaperClockShader = new BitmapShader(clockGlass, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
                mWallpaperClockLight = sampleMeanLuminance(clockGlass, 0.08f, 0.52f) > 0.54f;
            }
            mWallpaperGen++;
            mMainHandler.post(this::refreshCards);
        } catch (Throwable t) {
            Log.w(TAG, "Wallpaper capture failed: " + t.getMessage());
        }
    }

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
