package com.android.systemui.qs.ios;

import android.app.NotificationManager;
import android.bluetooth.BluetoothAdapter;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.AlarmClock;
import android.provider.MediaStore;
import android.provider.Settings;
import android.telephony.PhoneStateListener;
import android.telephony.ServiceState;
import android.telephony.SignalStrength;
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;
import android.telephony.TelephonyManager;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.DisplayCutout;
import android.view.Gravity;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import com.android.systemui.statusbar.NotificationShadeDepthController;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.android.systemui.Dependency;
import com.android.systemui.R;
import com.android.systemui.SysUiServiceProvider;
import com.android.systemui.globalactions.GlobalActionsImpl;
import com.android.systemui.plugins.ActivityStarter;
import com.android.systemui.screenrecord.RecordingController;
import com.android.systemui.screenrecord.ScreenRecordDialog;
import com.android.systemui.statusbar.CommandQueue;
import com.android.systemui.statusbar.IosBatteryDrawable;
import com.android.systemui.statusbar.phone.SystemUIDialog;

import java.util.ArrayList;
import com.android.systemui.statusbar.policy.HotspotController;
import java.util.List;

/** Native, per-user Control Center. */
public class IosControlCenterView extends FrameLayout implements IosControlCenterOverlays.Host {

    private static final int GLASS_TINT_BOX    = 0x22FFFFFF;
    private static final int GLASS_TINT_CIRCLE = 0x25FFFFFF;
    private static final int GLASS_TINT_MEDIA  = 0x24FFFFFF;
    private static final int INNER_CIRCLE_OFF  = 0x30FFFFFF;
    private static final int COLOR_IOS_BLUE    = 0xFF0A84FF;
    private static final int COLOR_IOS_GREEN   = 0xFF30D158;
    private static final int COLOR_IOS_ORANGE  = 0xFFFF9F0A;
    private static final int COLOR_IOS_INDIGO  = 0xFF5E5CE6;
    private static final int COLOR_IOS_RED     = 0xFFFF3B30;
    private static final int COLOR_IOS_WHITE   = 0xF6FFFFFF;

    private final Context mCtx;
    private final float mDensity;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final IosLiquidGlassEngine mGlassEngine;
    private final Typeface mSfMedium;
    private final Typeface mSfRegular;

    private final WifiManager mWifiMgr;
    private final AudioManager mAudioMgr;
    private final TelephonyManager mTelMgr;
    private final SubscriptionManager mSubMgr;
    private final NotificationManager mNotifMgr;
    private final PowerManager mPowerMgr;
    private final CameraManager mCamMgr;
    private final MediaSessionManager mMediaMgr;
    private final IosControlCenterOverlays mOverlays;

    private String mTorchCameraId;
    private boolean mTorchOn = false;
    private int mBatteryLevel = 100;
    private boolean mBatteryCharging = false;
    private int mSignalLevel = 0;
    private boolean mReceiverRegistered = false;
    private boolean mRecordingActive = false;
    private float mBackdropBlurAlpha;
    private int mBuiltOrientation = Configuration.ORIENTATION_UNDEFINED;

    // Header widgets
    private ImageView mSim1SignalIv, mHeaderWifiIv;
    private TextView mSim1CarrierTv;
    private TextView mBatteryPctTv;
    private ImageView mStatusBatteryIv;
    private IosBatteryDrawable mHeaderBatteryDrawable;

    // Grid controls (Portrait + Landscape shared references; unused in one orientation remain null)
    private GlassCircleBtn mBtnAirplane, mBtnCell, mBtnWifi, mBtnBt, mBtnHotspot;
    private GlassCircleBtn mBtnRotate, mBtnMirror;
    private GlassCircleBtn mLocation, mAuto;
    private GlassCircleBtn extraWifi;
    private final ImageView[] mSoundModes = new ImageView[3];
    private View mSoundThumb;
    private GlassCircleBtn mBtnFlash, mBtnCamera;
    private GlassCircleBtn mBtnRecord;
    private GlassCircleBtn mBtnDarkMode, mBtnBatSaver;
    private GlassCircleBtn mExtraAirplane;

    // DisplayCutout + system bar safe insets (portrait & landscape)
    private int mInsetLeft = 0, mInsetTop = 0, mInsetRight = 0, mInsetBottom = 0;

    // Media card widgets
    private TextView mMediaTitleTv, mMediaSubtitleTv;
    private ImageView mMediaPlayIv, mMediaPrevIv, mMediaNextIv, mMediaArtIv, mMediaOutIv;
    private View mMediaArtWrap, mMediaOutBtn;
    private boolean mMediaLandscapeStyle;
    private ImageView mLandPlusIv, mLandPowerIv;

    // Focus / DND pill widgets
    private IosLiquidGlassDrawable mFocusPillBg;
    private GradientDrawable mFocusInnerBadgeBg;
    private ImageView mFocusGlyphIv;
    private TextView mFocusLabelTv, mFocusSubTv;

    // Vertical sliders
    private IosVerticalSlider mBrightSlider, mVolSlider;

    private final List<View> mGlassViews = new ArrayList<>();
    private boolean mReachedOpen;
    private LinearLayout mModules;
    private static final int STATE_MS = 160;

    private final android.database.ContentObserver mSettingsObserver =
            new android.database.ContentObserver(mHandler) {
                @Override public void onChange(boolean self) {
                    if (isShown()) refreshAllStates();
                }
            };

    private MediaController mSession;
    private boolean mWasPlaying;
    private final MediaController.Callback mPlayback = new MediaController.Callback() {
        @Override public void onPlaybackStateChanged(PlaybackState state) { refreshMediaState(); }
        @Override public void onMetadataChanged(MediaMetadata data) { refreshMediaState(); }
        @Override public void onSessionDestroyed() { refreshMediaState(); }
    };
    private final MediaSessionManager.OnActiveSessionsChangedListener mSessions =
            list -> refreshMediaState();

    private final PhoneStateListener mSignalListener = new PhoneStateListener() {
        @Override public void onSignalStrengthsChanged(SignalStrength s) {
            if (s != null) {
                mSignalLevel = Math.max(0, Math.min(4, s.getLevel()));
                if (isShown()) refreshHeaderStatus();
            }
        }
    };

    private final CameraManager.TorchCallback mTorchCb = new CameraManager.TorchCallback() {
        @Override public void onTorchModeChanged(String cameraId, boolean enabled) {
            if (mTorchCameraId == null || mTorchCameraId.equals(cameraId)) {
                mTorchOn = enabled;
                mHandler.post(() -> updateFlashlightUi());
            }
        }
    };

    private final RecordingController.RecordingStateListener mRecListener =
            new RecordingController.RecordingStateListener() {
                @Override public void onCountdown(long ms) { mRecordingActive = true; mHandler.post(() -> updateRecordUi()); }
                @Override public void onCountdownEnd() {
                    RecordingController rc = Dependency.get(RecordingController.class);
                    mRecordingActive = rc != null && rc.isRecording();
                    mHandler.post(() -> updateRecordUi());
                }
                @Override public void onRecordingStart() { mRecordingActive = true; mHandler.post(() -> updateRecordUi()); }
                @Override public void onRecordingEnd() { mRecordingActive = false; mHandler.post(() -> updateRecordUi()); }
            };

    private final BroadcastReceiver mReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (intent == null) return;
            if (Intent.ACTION_USER_SWITCHED.equals(intent.getAction())) {
                editing = false;
                page = 0;
                loadGrid();
                buildUi();
            }
            if (Intent.ACTION_BATTERY_CHANGED.equals(intent.getAction())) {
                int lvl = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, 100);
                int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                int status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
                mBatteryLevel = scale > 0 ? Math.round(lvl * 100f / scale) : lvl;
                mBatteryCharging = (status == BatteryManager.BATTERY_STATUS_CHARGING
                        || status == BatteryManager.BATTERY_STATUS_FULL);
            }
            if (getVisibility() == VISIBLE) refreshAllStates();
        }
    };

    public IosControlCenterView(Context ctx) {
        super(ctx);
        mCtx = ctx;
        mDensity = ctx.getResources().getDisplayMetrics().density;
        mGlassEngine = IosLiquidGlassEngine.get(ctx);
        mSfMedium = loadSfFont("/system/fonts/SFProText-Medium.ttf",
                Typeface.create("sans-serif-medium", Typeface.NORMAL));
        mSfRegular = loadSfFont("/system/fonts/SFProText-Regular.ttf",
                Typeface.create("sans-serif", Typeface.NORMAL));

        mWifiMgr = (WifiManager) ctx.getSystemService(Context.WIFI_SERVICE);
        mAudioMgr = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
        mTelMgr = (TelephonyManager) ctx.getSystemService(Context.TELEPHONY_SERVICE);
        mSubMgr = (SubscriptionManager) ctx.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE);
        mNotifMgr = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        mPowerMgr = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
        mCamMgr = (CameraManager) ctx.getSystemService(Context.CAMERA_SERVICE);
        mMediaMgr = (MediaSessionManager) ctx.getSystemService(Context.MEDIA_SESSION_SERVICE);
        mOverlays = new IosControlCenterOverlays(ctx, this);

        findTorchCamera();
        setWillNotDraw(false);
        buildUi();
    }

    private static Typeface loadSfFont(String path, Typeface fallback) {
        try {
            java.io.File f = new java.io.File(path);
            if (f.exists()) return Typeface.createFromFile(f);
        } catch (Throwable ignored) {}
        return fallback;
    }

    private void findTorchCamera() {
        if (mCamMgr == null) return;
        try {
            for (String id : mCamMgr.getCameraIdList()) {
                CameraCharacteristics cc = mCamMgr.getCameraCharacteristics(id);
                Boolean flash = cc.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                Integer lens = cc.get(CameraCharacteristics.LENS_FACING);
                if (Boolean.TRUE.equals(flash) && lens != null
                        && lens == CameraCharacteristics.LENS_FACING_BACK) {
                    mTorchCameraId = id;
                    break;
                }
            }
        } catch (Throwable ignored) {}
    }

    private static boolean isIndonesian() {
        String lang = java.util.Locale.getDefault().getLanguage();
        return "in".equals(lang) || "id".equals(lang);
    }

    private boolean isLandscape() {
        return mCtx.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
    }

    @Override
    protected void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (newConfig.orientation != mBuiltOrientation) {
            mOverlays.reset();
            buildUi();
            refreshAllStates();
        }
    }

    private boolean builtLight;
    public void prepareForOpen() {
        int curOri = mCtx.getResources().getConfiguration().orientation;
        if (curOri != mBuiltOrientation || !currentKey().equals(layoutKey)
                || editing || page != 0 || builtLight != isLightUi()) {
            editing = false;
            page = 0;
            loadGrid();
            buildUi();
        }
        mReachedOpen = false;
        mLastSentBottom = -1f;
        mLastSentOpen = false;
        boolean skipCapture = mGlassEngine.isNativeLiveBlurEnabled() || mGlassEngine.isFastTranslucentMode();
        if (!skipCapture) {
            mGlassEngine.onReady(() -> { refreshAllStates(); invalidateGlassHierarchy(); });
            invalidateGlassHierarchy();
        } else {
            mGlassEngine.onReady(null);
        }
        mPendingOpenRefresh = true;
        mHandler.removeCallbacks(mDeferredOpenRefresh);
    }

    private final float[] mSheetRegion = new float[10];
    private final float[][] mGlassPoolA = new float[32][10];
    private final float[][] mGlassPoolB = new float[32][10];
    private boolean mUsePoolB;
    private final ArrayList<float[]> mReusableRegions = new ArrayList<>(32);
    private final int[] mTmpGlassPos = new int[2];
    private final android.graphics.Rect mTmpGlassSeen = new android.graphics.Rect();
    private float mLastSentBottom = -1f;
    private boolean mLastSentOpen;
    private int mLastGlyphInk = Integer.MIN_VALUE;
    private boolean mPendingOpenRefresh;
    private final Runnable mDeferredOpenRefresh = this::runDeferredOpenRefresh;

    private void runDeferredOpenRefresh() {
        mPendingOpenRefresh = false;
        if (getVisibility() != VISIBLE || mBackdropBlurAlpha <= 0f) return;
        refreshAllStates();
        if (mMediaMgr != null) {
            try { mMediaMgr.addOnActiveSessionsChangedListener(mSessions, null, mHandler); }
            catch (SecurityException ignored) {}
        }
    }
    private final android.graphics.Path mSheetPath = new android.graphics.Path();
    private final android.graphics.Paint mSheetEdge =
            new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);

    /** Control Center is one sheet of glass that follows the finger, like Notification Center. */
    private void updateGlassRegions() {
        updateGlassRegions(false);
    }

    private void updateGlassRegions(boolean fromDraw) {
        if (!isAttachedToWindow()) return;
        boolean glass = mBackdropBlurAlpha > 0f && getVisibility() == VISIBLE && getHeight() > 0
                && mGlassEngine.isNativeLiveBlurEnabled();
        if (!glass) {
            if (mLastSentBottom >= 0f || mLastSentOpen) {
                mLastSentBottom = -1f;
                mLastSentOpen = false;
                NotificationShadeDepthController.get(mCtx).setGlassRegions(this, null, !fromDraw);
            }
            return;
        }
        IosNotificationCurtainView.sheetRegion(mSheetRegion, this, mBackdropBlurAlpha);
        boolean open = mBackdropBlurAlpha >= 0.995f;
        if (!open && !mLastSentOpen && mLastSentBottom >= 0f
                && Math.abs(mSheetRegion[5] - mLastSentBottom) < 1.5f) {
            return;
        }
        mLastSentBottom = mSheetRegion[5];
        mLastSentOpen = open;
        float[][] pool = mUsePoolB ? mGlassPoolB : mGlassPoolA;
        mUsePoolB = !mUsePoolB;
        System.arraycopy(mSheetRegion, 0, pool[0], 0, 10);
        mReusableRegions.clear();
        mReusableRegions.add(pool[0]);
        if (open) {
            if (mOverlays.getVisibility() == VISIBLE) mOverlays.addGlass(mReusableRegions, mSheetRegion[0]);
            else addControlGlass(mReusableRegions, pool);
        }
        NotificationShadeDepthController.get(mCtx).setGlassRegions(this, mReusableRegions, !fromDraw);
    }

    /** Each control is a lens of its own on the sheet; small buttons inside a box are not. */
    private void addControlGlass(List<float[]> regions, float[][] pool) {
        int[] pos = mTmpGlassPos;
        android.graphics.Rect seen = mTmpGlassSeen;
        int slot = 1;
        for (View v : mGlassViews) {
            if (slot >= 18 || regions.size() >= 18) return;
            int w = v.getWidth(), h = v.getHeight();
            if (Math.min(w, h) < cell * 0.9f || !v.isShown()) continue;
            v.getLocationInWindow(pos);
            float sx = v.getScaleX(), sy = v.getScaleY();
            for (View p = v; p.getParent() instanceof View && p != this; p = (View) p.getParent()) {
                if (p == v) continue;
                sx *= p.getScaleX();
                sy *= p.getScaleY();
            }
            if (mBackdropBlurAlpha >= 1f && (!v.getGlobalVisibleRect(seen)
                    || seen.height() < Math.floor(h * Math.min(1f, sy)) - 2)) continue;
            float r = v.getBackground() instanceof IosLiquidGlassDrawable
                    ? ((IosLiquidGlassDrawable) v.getBackground()).cornerRadius(w, h)
                    : Math.min(w, h) / 2f;
            r = Math.min(r, Math.min(w, h) / 2f) * Math.min(sx, sy);
            float[] dst = pool[slot++];
            dst[0] = mSheetRegion[0];
            dst[1] = 1f;
            dst[2] = pos[0];
            dst[3] = pos[1];
            dst[4] = pos[0] + w * sx;
            dst[5] = pos[1] + h * sy;
            dst[6] = r;
            dst[7] = r;
            dst[8] = r;
            dst[9] = r;
            regions.add(dst);
        }
    }

    @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        updateGlassRegions();
    }

    public void finishReveal() {
        mPendingOpenRefresh = false;
        mHandler.removeCallbacks(mDeferredOpenRefresh);
        setModulesDragLayer(false);
        mBackdropBlurAlpha = 0f;
        mLastSentBottom = -1f;
        mLastSentOpen = false;
        // The last step before closing is not exactly zero and would leave a faint blur behind.
        NotificationShadeDepthController.get(mCtx).setControlCenterExpansion(this, 0f);
        updateGlassRegions();
        mOverlays.reset();
        removeCallbacks(tick);
        mGlassEngine.onReady(null);
        for (View v : mGlassViews) {
            if (v.getBackground() instanceof IosLiquidGlassDrawable) {
                ((IosLiquidGlassDrawable) v.getBackground()).releaseSample();
            } else if (v instanceof IosVerticalSlider) {
                ((IosVerticalSlider) v).releaseSample();
            }
        }
        if (mSession != null) mSession.unregisterCallback(mPlayback);
        mSession = null;
        if (mMediaMgr != null) mMediaMgr.removeOnActiveSessionsChangedListener(mSessions);
    }

    private boolean mModulesHwLayer;

    private void setModulesDragLayer(boolean active) {
        if (mModules == null || mModulesHwLayer == active) return;
        mModulesHwLayer = active;
        mModules.setLayerType(active ? LAYER_TYPE_HARDWARE : LAYER_TYPE_NONE, null);
    }

    public void setReveal(float fraction) {
        float p = Math.max(0f, Math.min(1f, fraction));
        if (p >= 1f) mReachedOpen = true;
        mBackdropBlurAlpha = p;
        boolean dragging = p > 0.001f && p < 0.995f;
        // Skip per-drag 1080x2340 FBO layer alloc/teardown in fast translucent mode;
        // pure GPU drawRoundRect tiles avoid the frame-1 texture upload stutter.
        setModulesDragLayer(dragging && !mGlassEngine.isFastTranslucentMode());
        if (p >= 0.995f && mPendingOpenRefresh) {
            mPendingOpenRefresh = false;
            mHandler.removeCallbacks(mDeferredOpenRefresh);
            mHandler.post(mDeferredOpenRefresh);
        }
        if (mModules != null) mModules.setTranslationY((p - 1f) * getHeight());
        invalidate();
    }

    public void invalidateGlassHierarchy() {
        invalidate();
        for (View v : mGlassViews) v.invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        float p = mBackdropBlurAlpha;
        if (p <= 0f) return;
        updateGlassRegions(true);
        if (mGlassEngine.isFastTranslucentMode() || p >= 0.999f) {
            // Authentic iOS Control Center: full-screen smoked glass fades smoothly with drag progress,
            // avoiding a rounded curtain edge slicing across the underlying app.
            mGlassEngine.drawBackdrop(canvas, w, h, p >= 0.999f ? 1f : p);
            return;
        }
        float bottom = mSheetRegion[5];
        float cornerR = mSheetRegion[8];
        if (bottom <= 0f) return;
        float rrectTop = cornerR > 0f ? -cornerR : 0f;
        mGlassEngine.drawBackdropRoundRect(canvas, 0f, rrectTop, w, bottom, cornerR, w, h, 1f);
        mSheetEdge.setStyle(android.graphics.Paint.Style.STROKE);
        mSheetEdge.setStrokeWidth(Math.max(1f, 0.7f * mDensity));
        mSheetEdge.setColor(0x22FFFFFF);
        canvas.drawRoundRect(0f, rrectTop, w, bottom, cornerR, cornerR, mSheetEdge);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (!mReceiverRegistered) {
            IntentFilter f = new IntentFilter();
            f.addAction(Intent.ACTION_BATTERY_CHANGED);
            f.addAction(WifiManager.WIFI_STATE_CHANGED_ACTION);
            f.addAction(WifiManager.RSSI_CHANGED_ACTION);
            f.addAction(WifiManager.WIFI_AP_STATE_CHANGED_ACTION);
            f.addAction(Intent.ACTION_USER_SWITCHED);
            f.addAction("android.intent.action.SIM_STATE_CHANGED");
            f.addAction(WifiManager.NETWORK_STATE_CHANGED_ACTION);
            f.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
            f.addAction(Intent.ACTION_AIRPLANE_MODE_CHANGED);
            f.addAction(AudioManager.RINGER_MODE_CHANGED_ACTION);
            f.addAction(android.location.LocationManager.MODE_CHANGED_ACTION);
            f.addAction(AudioManager.VOLUME_CHANGED_ACTION);
            f.addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED);
            f.addAction(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED);
            Intent sticky = mCtx.registerReceiver(mReceiver, f);
            if (sticky != null) mReceiver.onReceive(mCtx, sticky);
            if (mTelMgr != null) {
                try { mTelMgr.listen(mSignalListener, PhoneStateListener.LISTEN_SIGNAL_STRENGTHS); }
                catch (Throwable ignored) {}
            }
            if (mCamMgr != null) {
                try { mCamMgr.registerTorchCallback(mTorchCb, mHandler); } catch (Throwable ignored) {}
            }
            try {
                RecordingController rc = Dependency.get(RecordingController.class);
                if (rc != null) {
                    mRecordingActive = rc.isRecording();
                    rc.addCallback(mRecListener);
                }
            } catch (Throwable ignored) {}
            for (String key : new String[]{Settings.System.ACCELEROMETER_ROTATION,
                    Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS}) {
                mCtx.getContentResolver().registerContentObserver(
                        Settings.System.getUriFor(key), false, mSettingsObserver);
            }
            mCtx.getContentResolver().registerContentObserver(
                    Settings.Global.getUriFor("mobile_data"), false, mSettingsObserver);
            mReceiverRegistered = true;
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        finishReveal();
        removeCallbacks(mFitGallery);
        if (routeDialog != null) routeDialog.dismiss();
        NotificationShadeDepthController.get(mCtx).clearBlur(this);
        super.onDetachedFromWindow();
        if (mReceiverRegistered) {
            try { mCtx.unregisterReceiver(mReceiver); } catch (Throwable ignored) {}
            if (mTelMgr != null) {
                try { mTelMgr.listen(mSignalListener, PhoneStateListener.LISTEN_NONE); } catch (Throwable ignored) {}
            }
            if (mCamMgr != null) {
                try { mCamMgr.unregisterTorchCallback(mTorchCb); } catch (Throwable ignored) {}
            }
            try {
                RecordingController rc = Dependency.get(RecordingController.class);
                if (rc != null) rc.removeCallback(mRecListener);
            } catch (Throwable ignored) {}
            mCtx.getContentResolver().unregisterContentObserver(mSettingsObserver);
            mReceiverRegistered = false;
        }
    }

    private void resetWidgetRefs() {
        mGlassViews.clear();
        mLocation = mAuto = null;
        extraWifi = null;
        removeCallbacks(tick);
        java.util.Arrays.fill(minis, null);
        java.util.Arrays.fill(networkBadges, null);
        java.util.Arrays.fill(networkStates, null);
        secondSignal = moon = null;
        secondCarrier = firstBadge = secondBadge = null;
        timeline = mediaVolume = null;
        playbackStatus = null;
        seeking = adjustingVolume = false;
        mSoundThumb = null;
        java.util.Arrays.fill(mSoundModes, null);
        mSim1SignalIv = mHeaderWifiIv = null;
        mSim1CarrierTv = null;
        mBatteryPctTv = null; mStatusBatteryIv = null; mHeaderBatteryDrawable = null;
        mBtnAirplane = mBtnCell = mBtnWifi = mBtnBt = mBtnHotspot = null;
        mBtnRotate = mBtnMirror = null;
        mBtnFlash = mBtnCamera = null;
        mBtnRecord = null;
        mBtnDarkMode = mBtnBatSaver = null;
        mExtraAirplane = null;
        mMediaTitleTv = mMediaSubtitleTv = null;
        mMediaPlayIv = mMediaPrevIv = mMediaNextIv = mMediaArtIv = mMediaOutIv = null;
        mMediaArtWrap = mMediaOutBtn = null;
        mMediaLandscapeStyle = false;
        mLandPlusIv = mLandPowerIv = null;
        mFocusPillBg = null; mFocusInnerBadgeBg = null; mFocusGlyphIv = null;
        mFocusLabelTv = mFocusSubTv = null;
        mBrightSlider = mVolSlider = null;
    }

    private void syncCutoutFallback() {
        try {
            WindowManager wm = (WindowManager) mCtx.getSystemService(Context.WINDOW_SERVICE);
            if (wm != null && wm.getDefaultDisplay() != null) {
                DisplayCutout c = wm.getDefaultDisplay().getCutout();
                if (c != null) {
                    mInsetLeft = Math.max(mInsetLeft, c.getSafeInsetLeft());
                    mInsetTop = Math.max(mInsetTop, c.getSafeInsetTop());
                    mInsetRight = Math.max(mInsetRight, c.getSafeInsetRight());
                    mInsetBottom = Math.max(mInsetBottom, c.getSafeInsetBottom());
                }
            }
        } catch (Throwable ignored) {}
    }

    @Override
    public WindowInsets onApplyWindowInsets(WindowInsets insets) {
        if (insets != null) {
            int l = insets.getSystemWindowInsetLeft();
            int t = insets.getSystemWindowInsetTop();
            int r = insets.getSystemWindowInsetRight();
            int b = insets.getSystemWindowInsetBottom();
            DisplayCutout c = insets.getDisplayCutout();
            if (c != null) {
                l = Math.max(l, c.getSafeInsetLeft());
                t = Math.max(t, c.getSafeInsetTop());
                r = Math.max(r, c.getSafeInsetRight());
                b = Math.max(b, c.getSafeInsetBottom());
            }
            if (l != mInsetLeft || t != mInsetTop || r != mInsetRight || b != mInsetBottom) {
                mInsetLeft = l;
                mInsetTop = t;
                mInsetRight = r;
                mInsetBottom = b;
                buildUi();
                refreshAllStates();
            }
        }
        return super.onApplyWindowInsets(insets);
    }

    private void buildUi() {
        builtLight = isLightUi();
        mOverlays.reset();
        removeAllViews();
        resetWidgetRefs();
        syncCutoutFallback();
        setClickable(true);
        setFocusable(true);
        setClipChildren(false);
        setClipToPadding(false);

        mBuiltOrientation = mCtx.getResources().getConfiguration().orientation;
        buildControls();
        addView(mOverlays, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
    }

    private static final String[] LABELS = {"Connectivity", "Now Playing", "Rotation lock",
            "Screen mirroring", "Brightness", "Volume", "Focus", "Flashlight", "Wi-Fi QR",
            "Screen recording", "Camera", "Timer", "Calculator", "Location", "Dark mode",
            "Battery saver", "Adaptive brightness", "Sound modes", "Mobile data", "Airplane mode",
            "Bluetooth", "Hotspot", "Wi-Fi", "Audio output", "Settings", "Accessibility",
            "Do Not Disturb schedules", "Glass appearance"};
    private static final int WIDE = 32;
    private int[] slots;
    private int columns, rows, cell, step, page;
    private boolean editing;
    private String layoutKey;
    private FrameLayout grid;
    private float downY, downX;
    private boolean paging;
    private ImageView secondSignal, moon;
    private TextView secondCarrier, firstBadge, secondBadge;
    private final View[] minis = new View[4];
    private final ImageView[] networkBadges = new ImageView[7];
    private final TextView[] networkStates = new TextView[7];
    private android.widget.SeekBar timeline, mediaVolume;
    private TextView elapsed, remaining;
    private boolean seeking, adjustingVolume;
    private View playbackStatus;
    private final Runnable tick = this::updateTimeline;

    /** Sizes a control can take, in cells. The first is the normal one; saved grids use 0 and 1. */
    private static final int[][] SIZE_TOGGLE = {{1, 1}, {2, 1}};
    private static final int[][] SIZE_SLIDER = {{1, 2}, {2, 1}, {4, 1}};
    private static final int[][] SIZE_MEDIA = {{2, 2}, {4, 2}, {4, 4}};
    private static final int[][] SIZE_NETWORK = {{2, 2}, {4, 1}};
    private static final int[][] SIZE_PILL = {{2, 1}};

    private static int[][] sizes(int id) {
        switch (id) {
            case 0: return SIZE_NETWORK;
            case 1: return SIZE_MEDIA;
            case 4:
            case 5: return SIZE_SLIDER;
            case 6:
            case 17: return SIZE_PILL;
            default: return SIZE_TOGGLE;
        }
    }

    private static int[] span(int id, int slot) {
        int[][] all = sizes(id);
        return all[Math.min(all.length - 1, slot / WIDE)];
    }

    private int spanX(int id, int slot) { return span(id, slot)[0]; }

    private int spanY(int id, int slot) { return span(id, slot)[1]; }

    private boolean resizable(int id) { return sizes(id).length > 1; }

    private int[] defaults() {
        int[] result = new int[LABELS.length];
        java.util.Arrays.fill(result, -1);
        int[] positions = columns == 4 ? new int[]{0, 2, 8, 9, 10, 11, 12, 16, 17, 18}
                : new int[]{0, 2, 16, 17, 4, 5, 6, 14, 15, 18};
        System.arraycopy(positions, 0, result, 0, positions.length);
        return result;
    }

    private int slotMask(int id, int value) {
        int row = ((1 << spanX(id, value)) - 1) << (value % WIDE), mask = 0;
        for (int i = 0; i < spanY(id, value); i++) mask |= row << (i * columns);
        return mask;
    }

    private boolean fits(int id, int value) {
        int pos = value % WIDE;
        return pos % columns + spanX(id, value) <= columns
                && pos / columns + spanY(id, value) <= rows;
    }

    /**
     * Puts one control at a slot and lets the others flow around it: they stay where they are as
     * long as they can and otherwise take the nearest free place. Null if there is no room.
     */
    private int[] arrange(int[] from, int id, int value) {
        if (!fits(id, value)) return null;
        int[] result = from.clone();
        result[id] = value;
        int used = slotMask(id, value);
        List<Integer> waiting = new ArrayList<>();
        for (int i = 0; i < from.length; i++) {
            if (i == id || from[i] < 0) continue;
            int mask = slotMask(i, from[i]);
            if ((used & mask) != 0) waiting.add(i);
            else used |= mask;
        }
        // Large controls first, they have the fewest places to go.
        waiting.sort((a, b) -> spanX(b, from[b]) * spanY(b, from[b])
                - spanX(a, from[a]) * spanY(a, from[a]));
        for (int i : waiting) {
            int flag = from[i] / WIDE * WIDE, old = from[i] % WIDE;
            int best = -1, distance = Integer.MAX_VALUE;
            for (int p = 0; p < columns * rows; p++) {
                if (!fits(i, p + flag) || (used & slotMask(i, p + flag)) != 0) continue;
                int d = Math.abs(p % columns - old % columns)
                        + 2 * Math.abs(p / columns - old / columns);
                if (d < distance) {
                    distance = d;
                    best = p;
                }
            }
            if (best < 0) return null;
            result[i] = best + flag;
            used |= slotMask(i, result[i]);
        }
        return result;
    }

    private boolean valid(int[] layout) {
        int used = 0;
        for (int i = 0; i < layout.length; i++) {
            int value = layout[i];
            if (value == -1) continue;
            if (value < 0 || value >= WIDE * sizes(i).length) return false;
            if (!fits(i, value)) return false;
            int mask = slotMask(i, value);
            if ((used & mask) != 0) return false;
            used |= mask;
        }
        return true;
    }

    private String currentKey() {
        return "grid2." + android.app.ActivityManager.getCurrentUser() + "." + columns;
    }

    private void loadGrid() {
        layoutKey = currentKey();
        slots = defaults();
        String value = mCtx.getSharedPreferences("control_center", Context.MODE_PRIVATE)
                .getString(layoutKey, "");
        if (value.isEmpty()) return;
        String[] parts = value.split(",");
        if (parts.length > slots.length) return;
        int[] candidate = new int[slots.length];
        java.util.Arrays.fill(candidate, -1);
        try {
            for (int i = 0; i < parts.length; i++) candidate[i] = Integer.parseInt(parts[i]);
            if (valid(candidate)) slots = candidate;
        } catch (NumberFormatException invalid) {
            android.util.Log.w("ControlCenter", "Invalid saved grid");
        }
    }

    private boolean canEdit() {
        return !mCtx.getSystemService(android.app.KeyguardManager.class).isDeviceLocked()
                && currentKey().equals(layoutKey);
    }

    private void edit() {
        if (!canEdit()) {
            android.widget.Toast.makeText(mCtx, "Unlock to edit controls", 0).show();
            return;
        }
        editing = true;
        page = 0;
        redraw();
    }

    private void finishEdit(boolean save) {
        if (save && canEdit() && valid(slots)) {
            StringBuilder value = new StringBuilder();
            for (int p : slots) value.append(p).append(',');
            mCtx.getSharedPreferences("control_center", Context.MODE_PRIVATE)
                    .edit().putString(layoutKey, value.toString()).apply();
        }
        editing = false;
        loadGrid();
        redraw();
    }

    private void redraw() {
        buildUi();
        refreshAllStates();
    }

    private void addControl(int id) {
        for (int p = 0; p < columns * rows; p++) {
            int[] candidate = slots.clone();
            candidate[id] = p;
            if (fits(id, p) && valid(candidate)) {
                slots = candidate;
                redraw();
                return;
            }
        }
        android.widget.Toast.makeText(mCtx, isIndonesian() ? "Hapus atau kecilkan kontrol lain dulu"
                : "Remove or shrink another control first", 0).show();
    }

    /** Next size of a control, for a tap on its handle and for accessibility services. */
    private void nextSize(int id) {
        int count = sizes(id).length, size = slots[id] / WIDE;
        for (int i = 1; i < count; i++) if (setSize(id, (size + i) % count)) return;
    }

    private boolean setSize(int id, int size) {
        int pos = slots[id] % WIDE;
        int[] span = sizes(id)[size];
        // A control that grows past the edge moves inwards.
        int x = Math.min(pos % columns, columns - span[0]), y = Math.min(pos / columns, rows - span[1]);
        if (x < 0 || y < 0) return false;
        int[] candidate = arrange(slots, id, y * columns + x + size * WIDE);
        if (candidate == null) return false;
        slots = candidate;
        fillTile(id);
        settleTiles(-1);
        return true;
    }

    private final android.util.SparseArray<FrameLayout> mTiles = new android.util.SparseArray<>();

    /** Size of a control on the grid in pixels. */
    private int extent(int cells) { return cells * step - (step - cell); }

    /** Springs every control to its slot, except the one under the finger. */
    private void settleTiles(int held) {
        for (int i = 0; i < mTiles.size(); i++) {
            int id = mTiles.keyAt(i);
            if (id == held || slots[id] < 0) continue;
            FrameLayout tile = mTiles.valueAt(i);
            LayoutParams lp = (LayoutParams) tile.getLayoutParams();
            int pos = slots[id] % WIDE;
            spring(tile, androidx.dynamicanimation.animation.DynamicAnimation.TRANSLATION_X,
                    pos % columns * step - lp.leftMargin);
            spring(tile, androidx.dynamicanimation.animation.DynamicAnimation.TRANSLATION_Y,
                    pos / columns * step - lp.topMargin);
        }
    }

    private void spring(View tile,
            androidx.dynamicanimation.animation.DynamicAnimation.ViewProperty property, float to) {
        int key = property == androidx.dynamicanimation.animation.DynamicAnimation.TRANSLATION_X
                ? R.id.ios_cc_spring_x : R.id.ios_cc_spring_y;
        androidx.dynamicanimation.animation.SpringAnimation motion =
                (androidx.dynamicanimation.animation.SpringAnimation) tile.getTag(key);
        if (motion == null) {
            motion = new androidx.dynamicanimation.animation.SpringAnimation(tile, property);
            motion.setSpring(new androidx.dynamicanimation.animation.SpringForce(to)
                    .setDampingRatio(0.72f).setStiffness(320f));
            motion.addUpdateListener((a, value, velocity) -> updateGlassRegions());
            tile.setTag(key, motion);
        }
        motion.animateToFinalPosition(to);
    }

    private static void stopSprings(View tile) {
        for (int key : new int[] {R.id.ios_cc_spring_x, R.id.ios_cc_spring_y}) {
            Object motion = tile.getTag(key);
            if (motion != null) {
                ((androidx.dynamicanimation.animation.SpringAnimation) motion).cancel();
            }
        }
    }

    /** Builds the control for the size of its slot. */
    private View sizedControl(int id) {
        int slot = slots[id], w = extent(spanX(id, slot)), h = extent(spanY(id, slot));
        View item = control(id, w, h);
        if (slot >= WIDE && item instanceof GlassCircleBtn) {
            GlassCircleBtn button = (GlassCircleBtn) item;
            LayoutParams icon = (LayoutParams) button.mIcon.getLayoutParams();
            icon.gravity = Gravity.LEFT | Gravity.CENTER_VERTICAL;
            icon.leftMargin = cell / 6;
            TextView t = label(LABELS[id], 13);
            t.setPadding(cell * 3 / 4, 0, dp(10), 0);
            t.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            t.setClickable(false);
            button.addView(t, new LayoutParams(-1, -1));
            button.caption = t;
        }
        return item;
    }

    /** Gives the tile its control again after a change of size; the handles stay in place. */
    private void fillTile(int id) {
        FrameLayout tile = mTiles.get(id);
        if (tile == null) return;
        View old = tile.getChildAt(0);
        mGlassViews.remove(old);
        if (old instanceof ViewGroup) dropGlass((ViewGroup) old);
        tile.removeViewAt(0);
        View item = sizedControl(id);
        item.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        tile.addView(item, 0, new LayoutParams(-1, -1));
        ViewGroup.LayoutParams lp = tile.getLayoutParams();
        lp.width = extent(spanX(id, slots[id]));
        lp.height = extent(spanY(id, slots[id]));
        tile.setLayoutParams(lp);
        refreshAllStates();
    }

    private void dropGlass(ViewGroup group) {
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            mGlassViews.remove(child);
            if (child instanceof ViewGroup) dropGlass((ViewGroup) child);
        }
    }

    /** Keeps white text readable on the bright glass of the light theme. */
    private static void softShadow(TextView t) { t.setShadowLayer(1.5f, 0f, 0.5f, 0x38000000); }

    private TextView label(String text, float size) {
        TextView t = new TextView(mCtx);
        softShadow(t);
        t.setTypeface(mSfMedium);
        t.setTextSize(size);
        t.setTextColor(isLightUi() ? 0xf01c1c1e : Color.WHITE);
        t.setSingleLine();
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setGravity(Gravity.CENTER);
        t.setText(text);
        return t;
    }

    private TextView command(String title, Runnable click) {
        TextView t = label(title, 15);
        t.setFocusable(true);
        t.setOnClickListener(v -> click.run());
        return t;
    }

    private static GradientDrawable rounded(int color, float radius) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(radius);
        return bg;
    }

    private void put(FrameLayout parent, View child, int x, int y, int w, int h) {
        LayoutParams lp = new LayoutParams(w, h, Gravity.LEFT | Gravity.TOP);
        lp.leftMargin = x;
        lp.topMargin = y;
        parent.addView(child, lp);
    }

    private static final int HOLD_MS = 130;

    private void addEditor(FrameLayout tile, int id) {
        tile.setClipChildren(false);
        tile.getChildAt(0).setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        View cover = new View(mCtx);
        cover.setContentDescription("Move " + LABELS[id]);
        cover.setFocusable(true);
        cover.setOnClickListener(v -> {
            int pos = slots[id] % WIDE, flag = slots[id] - pos;
            for (int p = 1; p < rows * columns; p++) {
                int[] candidate = arrange(slots, id, (pos + p) % (rows * columns) + flag);
                if (candidate == null) continue;
                slots = candidate;
                settleTiles(-1);
                fitGallery();
                return;
            }
        });
        cover.setOnTouchListener(new OnTouchListener() {
            float x, y, startX, startY;
            long since;
            int target;
            int[] before;
            boolean dragging, scrolling;
            // The list takes over as soon as the finger moves, so the hold has to claim it first.
            final Runnable hold = () -> {
                if (scrolling || dragging) return;
                dragging = true;
                begin(tile);
            };
            @Override public boolean onTouch(View v, MotionEvent e) {
                float dx = e.getRawX() - x, dy = e.getRawY() - y;
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        x = e.getRawX();
                        y = e.getRawY();
                        since = e.getEventTime();
                        dragging = scrolling = false;
                        IosControlCenterView.this.removeCallbacks(mFitGallery);
                        v.postDelayed(hold, HOLD_MS);
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        if (!dragging && !scrolling && Math.hypot(dx, dy) > dp(7)) {
                            // A quick swipe scrolls the list, a short hold picks the control up.
                            v.removeCallbacks(hold);
                            scrolling = e.getEventTime() - since < HOLD_MS
                                    && Math.abs(dy) > Math.abs(dx);
                            dragging = !scrolling;
                            if (dragging) begin(tile);
                        }
                        if (dragging) drag(dx, dy);
                        return true;
                    case MotionEvent.ACTION_CANCEL:
                    case MotionEvent.ACTION_UP:
                        v.removeCallbacks(hold);
                        if (dragging) {
                            dragging = false;
                            tile.setTranslationZ(0);
                            tile.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(160).start();
                            settleTiles(-1);
                        }
                        fitGallery();
                        return true;
                }
                return true;
            }

            private void begin(View v) {
                v.getParent().requestDisallowInterceptTouchEvent(true);
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                stopSprings(tile);
                startX = tile.getTranslationX();
                startY = tile.getTranslationY();
                before = slots.clone();
                target = slots[id];
                tile.setTranslationZ(dp(12));
                tile.animate().scaleX(1.05f).scaleY(1.05f).alpha(0.92f).setDuration(120).start();
            }

            private void drag(float dx, float dy) {
                tile.setTranslationX(startX + dx);
                tile.setTranslationY(startY + dy);
                LayoutParams lp = (LayoutParams) tile.getLayoutParams();
                int cx = Math.round((lp.leftMargin + startX + dx) / step);
                int cy = Math.round((lp.topMargin + startY + dy) / step);
                cx = Math.max(0, Math.min(columns - spanX(id, before[id]), cx));
                cy = Math.max(0, Math.min(rows - spanY(id, before[id]), cy));
                int next = cy * columns + cx + before[id] / WIDE * WIDE;
                if (next != target) {
                    // Always from the grid at the start, so that passing by leaves no trace.
                    int[] candidate = arrange(before, id, next);
                    if (candidate != null) {
                        target = next;
                        slots = candidate;
                        settleTiles(id);
                    }
                }
                updateGlassRegions();
            }
        });
        tile.addView(cover, new LayoutParams(-1, -1));

        int size = Math.round(cell * 0.34f), offset = -Math.round(cell * 0.03f);
        View minus = new View(mCtx) {
            final android.graphics.Paint ink = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(Canvas c) {
                float s = getWidth(), line = s * 0.035f;
                ink.setStyle(android.graphics.Paint.Style.FILL);
                ink.setColor(0x99565C64);
                c.drawCircle(s / 2, s / 2, s / 2 - line, ink);
                ink.setStyle(android.graphics.Paint.Style.STROKE);
                ink.setColor(0x99FFFFFF);
                ink.setStrokeWidth(line);
                c.drawCircle(s / 2, s / 2, s / 2 - line, ink);
                ink.setColor(Color.WHITE);
                ink.setStrokeCap(android.graphics.Paint.Cap.ROUND);
                ink.setStrokeWidth(s * 0.085f);
                c.drawLine(s * 0.3f, s / 2, s * 0.7f, s / 2, ink);
            }
        };
        minus.setFocusable(true);
        minus.setContentDescription("Remove " + LABELS[id]);
        minus.setOnClickListener(v -> {
            slots[id] = -1;
            v.setClickable(false);
            tile.animate().scaleX(0.3f).scaleY(0.3f).alpha(0f).setDuration(150)
                    .withEndAction(this::redraw).start();
        });
        put(tile, minus, offset, offset, size, size);
        if (!resizable(id)) return;

        View handle = new View(mCtx) {
            final android.graphics.Paint ink = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(Canvas c) {
                // Concentric with the corner of the control.
                float s = getWidth(), r = cell * 0.455f, m = s - cell * 0.5f;
                ink.setStyle(android.graphics.Paint.Style.STROKE);
                ink.setStrokeCap(android.graphics.Paint.Cap.ROUND);
                ink.setStrokeWidth(cell * 0.115f);
                ink.setColor(0xC8AEB6B8);
                c.drawArc(m - r, m - r, m + r, m + r, 24, 42, false, ink);
            }
        };
        handle.setFocusable(true);
        handle.setContentDescription("Resize " + LABELS[id]);
        handle.setOnClickListener(v -> nextSize(id));
        handle.setOnTouchListener(new OnTouchListener() {
            float x, y;
            int width, height;
            boolean moved;
            @Override public boolean onTouch(View v, MotionEvent e) {
                float dx = e.getRawX() - x, dy = e.getRawY() - y;
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        v.getParent().requestDisallowInterceptTouchEvent(true);
                        x = e.getRawX();
                        y = e.getRawY();
                        width = tile.getWidth();
                        height = tile.getHeight();
                        moved = false;
                        IosControlCenterView.this.removeCallbacks(mFitGallery);
                        tile.setTranslationZ(dp(12));
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        if (!moved && Math.hypot(dx, dy) < dp(7)) return true;
                        moved = true;
                        stretch(width + dx, height + dy);
                        return true;
                    case MotionEvent.ACTION_CANCEL:
                    case MotionEvent.ACTION_UP:
                        tile.setTranslationZ(0);
                        if (!moved && e.getActionMasked() == MotionEvent.ACTION_UP) v.performClick();
                        tile.animate().scaleX(1f).scaleY(1f).setDuration(220)
                                .setInterpolator(new android.view.animation.OvershootInterpolator(1.6f))
                                .setUpdateListener(a -> updateGlassRegions()).start();
                        fitGallery();
                        return true;
                }
                return true;
            }

            private void stretch(float wantW, float wantH) {
                int[][] all = sizes(id);
                int now = slots[id] / WIDE, best = now;
                double distance = Double.MAX_VALUE;
                for (int i = 0; i < all.length; i++) {
                    double d = Math.hypot(extent(all[i][0]) - wantW, extent(all[i][1]) - wantH);
                    if (d < distance) {
                        distance = d;
                        best = i;
                    }
                }
                if (best != now && setSize(id, best)) {
                    tile.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                }
                int[] span = span(id, slots[id]);
                float w = extent(span[0]), h = extent(span[1]);
                // Between two sizes the glass gives way a little under the finger.
                tile.setPivotX(0f);
                tile.setPivotY(0f);
                tile.setScaleX(1f + Math.max(-0.12f, Math.min(0.12f, (wantW - w) / w * 0.35f)));
                tile.setScaleY(1f + Math.max(-0.12f, Math.min(0.12f, (wantH - h) / h * 0.35f)));
                updateGlassRegions();
            }
        });
        // Small enough that the middle of a round control still picks it up.
        int side = Math.round(cell * 0.4f);
        tile.addView(handle, new LayoutParams(side, side, Gravity.RIGHT | Gravity.BOTTOM));
    }

    /** Below the grid: a line, the title with Reset, and every control that is not on the grid. */
    private int addGallery(FrameLayout content, int x, int top, int w) {
        boolean id = isIndonesian();
        int ink = isLightUi() ? 0xff1c1c1e : Color.WHITE;
        View line = new View(mCtx);
        line.setBackgroundColor(ink);
        put(content, line, x, top, w, Math.max(2, dp(1)));
        TextView title = label(id ? "TAMBAH KONTROL" : "ADD CONTROLS", 13);
        title.setLetterSpacing(0.07f);
        title.setAlpha(0.8f);
        title.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        int bar = dp(34);
        put(content, title, x, top + dp(14), w * 2 / 3, bar);
        TextView reset = command("Reset", () -> { slots = defaults(); redraw(); });
        reset.setTextSize(13);
        reset.setBackground(rounded(isLightUi() ? 0x22000000 : 0x24FFFFFF, bar));
        put(content, reset, x + w - dp(68), top + dp(14), dp(68), bar);
        int y = top + dp(14) + bar + dp(16), column = 0, caption = dp(30);
        for (int i = 0; i < slots.length; i++) {
            if (slots[i] >= 0) continue;
            int control = i;
            FrameLayout tile = new FrameLayout(mCtx);
            tile.setClipChildren(false);
            View item;
            if (sizes(i) == SIZE_TOGGLE) {
                item = control(i, cell, cell);
            } else {
                IosGlassTheme.GlyphDrawable glyph = new IosGlassTheme.GlyphDrawable(
                        i == 0 ? IosGlassTheme.IC_CELLULAR : i == 1 ? IosGlassTheme.IC_MUSIC
                        : i == 4 ? IosGlassTheme.IC_DARK_MODE : IosGlassTheme.IC_OPTIONS, ink);
                ImageView plain = new ImageView(mCtx);
                plain.setImageDrawable(glyph);
                if (i == 4) plain.setImageResource(R.drawable.ic_ios_cc_brightness);
                if (i == 5 || i == 17) plain.setImageResource(R.drawable.ic_ios_cc_volume);
                if (i == 6) plain.setImageResource(R.drawable.ic_ios_cc_focus);
                int pad = cell / 4;
                plain.setPadding(pad, pad, pad, pad);
                panel(plain, true);
                item = plain;
            }
            item.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            tile.addView(item, new LayoutParams(cell, cell));
            TextView name = label(LABELS[i], 10.5f);
            name.setSingleLine(false);
            name.setMaxLines(2);
            name.setGravity(Gravity.CENTER_HORIZONTAL);
            put(tile, name, -(step - cell) / 3, cell + dp(3), cell + (step - cell) * 2 / 3, caption);
            View cover = new View(mCtx);
            cover.setContentDescription((id ? "Tambah " : "Add ") + LABELS[i]);
            cover.setFocusable(true);
            cover.setOnClickListener(v -> addControl(control));
            tile.addView(cover, new LayoutParams(-1, -1));
            put(content, tile, x + column * step, y, cell, cell + caption + dp(3));
            if (++column == columns) {
                column = 0;
                y += cell + caption + dp(12);
            }
        }
        if (column > 0) y += cell + caption + dp(12);
        boolean none = true;
        for (int slot : slots) none &= slot >= 0;
        if (none) {
            TextView all = label(id ? "Semua kontrol sudah ditampilkan" : "All controls are shown", 12);
            all.setAlpha(0.5f);
            put(content, all, x, y, w, dp(24));
            y += dp(30);
        }
        return y + mInsetBottom + dp(16);
    }

    private void showPage(int next) {
        if (editing || next < 0 || next > 2 || next == page) return;
        int delta = next - page;
        page = next;
        redraw();
        grid.setTranslationY(Math.signum(delta) * cell);
        grid.setAlpha(0f);
        grid.animate().translationY(0).alpha(1).setDuration(210)
                .withEndAction(this::updateGlassRegions).start();
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            downY = event.getY();
            downX = event.getX();
            paging = !editing && !isLandscape() && !mOverlays.isShowing()
                    && downY > getHeight() * 0.14f && downY < getHeight() * 0.86f;
            if (editing || paging) getParent().requestDisallowInterceptTouchEvent(true);
        }
        if (paging && action == MotionEvent.ACTION_MOVE) {
            float dy = event.getY() - downY;
            if (Math.abs(dy) > dp(48) && Math.abs(dy) > Math.abs(event.getX() - downX) * 1.3f) {
                paging = false;
                MotionEvent cancel = MotionEvent.obtain(event);
                cancel.setAction(MotionEvent.ACTION_CANCEL);
                super.dispatchTouchEvent(cancel);
                cancel.recycle();
                showPage(page + (dy < 0 ? 1 : -1));
                return true;
            }
        }
        if (action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_UP) paging = false;
        return super.dispatchTouchEvent(event);
    }

    @Override public void requestDisallowInterceptTouchEvent(boolean disallow) {
        if (disallow) paging = false;
        super.requestDisallowInterceptTouchEvent(disallow);
    }


    private ImageView glyph(int id, String name, int size, int glyphSize, Runnable click) {
        ImageView icon = new ImageView(mCtx);
        icon.setImageDrawable(new IosGlassTheme.GlyphDrawable(id, isLightUi() ? 0xf01c1c1e : Color.WHITE));
        int pad = Math.max(0, (size - glyphSize) / 2);
        icon.setPadding(pad, pad, pad, pad);
        icon.setContentDescription(name);
        icon.setFocusable(true);
        icon.setOnClickListener(v -> click.run());
        return icon;
    }

    private void buildControls() {
        DisplayMetrics dm = new DisplayMetrics();
        mCtx.getSystemService(WindowManager.class).getDefaultDisplay().getRealMetrics(dm);
        boolean land = isLandscape();
        int width = dm.widthPixels, height = dm.heightPixels;
        columns = land ? 8 : 4;
        rows = land ? 4 : 7;
        if (!currentKey().equals(layoutKey)) {
            editing = false;
            page = 0;
            loadGrid();
        }
        int bar = dp(48);
        int right = width - mInsetRight, left = mInsetLeft;
        int usable = right - left;
        int cy = land ? mInsetTop + bar / 2 : Math.max(mInsetTop + dp(8), width / 10);
        int top = land ? cy + bar / 2 + dp(5) : Math.max(cy + bar, Math.round(height * 0.1875f));
        int room = height - top - mInsetBottom - dp(8);
        int gap = land ? dp(10) : Math.round(width * 0.039f);
        cell = Math.max(1, Math.min((room - (rows - 1) * gap) / rows,
                land ? (usable - 9 * gap) / 8 : Math.round(width * 0.1695f)));
        step = cell + gap;
        int w = columns * step - gap;
        int x = left + (usable - w) / 2;
        FrameLayout stage = new FrameLayout(mCtx);
        stage.setClipChildren(false);
        mModules = new LinearLayout(mCtx);
        mModules.addView(stage, new LinearLayout.LayoutParams(-1, -1));
        addView(mModules, new LayoutParams(-1, -1));
        {
            int margin = land ? bar / 2 : width / 72;
            mLandPlusIv = glyph(IosGlassTheme.IC_PLUS, "Edit controls", bar, dp(23),
                    () -> { if (editing) finishEdit(true); else edit(); });
            mLandPowerIv = glyph(IosGlassTheme.IC_POWER, "Power menu", bar, dp(27), this::openPowerMenu);
            mLandPowerIv.setOnLongClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                openPowerMenu();
                return true;
            });
            put(stage, mLandPlusIv, x + margin - bar / 2, cy - bar / 2, bar, bar);
            put(stage, mLandPowerIv, x + w - margin - bar / 2, cy - bar / 2, bar, bar);
            if (!editing) stage.setOnLongClickListener(v -> { edit(); return true; });
        }
        {
            int margin = land ? bar + dp(4) : width / 64;
            int line = land ? dp(22) : Math.min(width / 17, (top - cy - bar / 2) / 2);
            int lineY = land ? cy - line / 2 : top - Math.round(line * 3.07f);
            for (int i = 0; i < (land ? 1 : 2); i++) {
                LinearLayout info = new LinearLayout(mCtx);
                info.setGravity(Gravity.CENTER_VERTICAL);
                ImageView signal = makeSignalIconView();
                info.addView(signal, dp(23), dp(15));
                TextView badge = label("", 9);
                GradientDrawable border = rounded(0, dp(3));
                border.setStroke(dp(1), 0xDEFFFFFF);
                badge.setBackground(border);
                LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(dp(14), dp(14));
                badgeLp.leftMargin = dp(4);
                info.addView(badge, badgeLp);
                TextView carrier = label("", land ? 13 : 16);
                carrier.setPadding(dp(5), 0, dp(5), 0);
                carrier.setTypeface(mSfRegular);
                carrier.setMaxWidth(w / 2 - dp(36));
                info.addView(carrier);
                if (i == 0) {
                    mSim1CarrierTv = carrier;
                    mSim1SignalIv = signal;
                    firstBadge = badge;
                    mHeaderWifiIv = new ImageView(mCtx);
                    mHeaderWifiIv.setContentDescription("Wi-Fi");
                    info.addView(mHeaderWifiIv, dp(19), dp(14));
                    LinearLayout battery = new LinearLayout(mCtx);
                    battery.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
                    mBatteryPctTv = label("", land ? 13 : 16);
                    mBatteryPctTv.setPadding(0, 0, dp(5), 0);
                    mBatteryPctTv.setTypeface(mSfRegular);
                    battery.addView(mBatteryPctTv);
                    mHeaderBatteryDrawable = new IosBatteryDrawable(mCtx);
                    mHeaderBatteryDrawable.setShowPercent(false);
                    mStatusBatteryIv = new ImageView(mCtx);
                    mStatusBatteryIv.setImageDrawable(mHeaderBatteryDrawable);
                    battery.addView(mStatusBatteryIv, dp(33), dp(16));
                    put(stage, battery, x + w - margin - dp(99), lineY, dp(99), line);
                } else {
                    secondSignal = signal;
                    secondCarrier = carrier;
                    secondBadge = badge;
                    moon = new ImageView(mCtx);
                    moon.setImageResource(R.drawable.ic_ios_cc_focus_moon);
                    moon.setContentDescription("Do Not Disturb");
                    put(stage, moon, x + w - margin - dp(16), lineY + line, dp(16), line);
                }
                put(stage, info, x + margin, lineY + i * line, w - margin * 2 - dp(98), line);
            }
        }
        grid = new FrameLayout(mCtx);
        grid.setClipChildren(false);
        mTiles.clear();
        if (editing) {
            int shown = mShownRows = editRows();
            android.widget.ScrollView scroll = new android.widget.ScrollView(mCtx);
            scroll.setVerticalScrollBarEnabled(false);
            scroll.setOverScrollMode(OVER_SCROLL_NEVER);
            FrameLayout content = new FrameLayout(mCtx);
            content.setClipChildren(false);
            content.setOnClickListener(v -> finishEdit(true));
            int lead = gap / 2;
            put(content, grid, x, lead, w, shown * step);
            int end = addGallery(content, x, lead + shown * step - gap / 2, w);
            content.setMinimumHeight(end);
            scroll.addView(content, new LayoutParams(-1, end));
            scroll.setOnScrollChangeListener((v, l, t, ol, ot) -> {
                mEditScroll = t;
                updateGlassRegions();
            });
            // The stage lets children overflow, this frame keeps the list below the header.
            FrameLayout window = new FrameLayout(mCtx);
            window.addView(scroll, new LayoutParams(-1, -1));
            put(stage, window, 0, top - lead, width, height - top + lead);
            int restore = mEditScroll;
            scroll.post(() -> scroll.scrollTo(0, restore));
        } else {
            mEditScroll = 0;
            put(stage, grid, x, top, w, room);
        }
        if (!land && !editing) {
            int[] icons = {IosGlassTheme.IC_HEART, IosGlassTheme.IC_MUSIC, IosGlassTheme.IC_CELLULAR};
            String[] names = {"Favorites", "Media", "Connectivity"};
            int rail = Math.max(1, width - x - w);
            int spacing = Math.round(width * 0.147f);
            for (int i = 0; i < 3; i++) {
                int index = i;
                ImageView btn = glyph(icons[i], names[i], rail, dp(25), () -> showPage(index));
                btn.setSelected(page == i);
                btn.setAlpha(page == i ? 1f : 0.29f);
                put(stage, btn, width - rail, height / 2 - rail / 2 + (i - 1) * spacing, rail, rail);
            }
        }
        if (page == 2) { buildNetworks(w); return; }
        if (page == 1) { buildPlayer(w, room); return; }
        for (int i = 0; i < slots.length; i++) {
            if (slots[i] < 0) continue;
            int pos = slots[i] % WIDE;
            int tw = extent(spanX(i, slots[i])), th = extent(spanY(i, slots[i]));
            View item = sizedControl(i);
            if (editing) {
                FrameLayout tile = new FrameLayout(mCtx);
                tile.addView(item, new LayoutParams(-1, -1));
                addEditor(tile, i);
                mTiles.put(i, tile);
                item = tile;
            }
            put(grid, item, pos % columns * step, pos / columns * step, tw, th);
        }
        if (editing) stage.setOnClickListener(v -> finishEdit(true));
    }

    private int mEditScroll;
    private int mShownRows;
    /** Waits while a finger is on a tile, because a redraw replaces the tiles. */
    private Runnable mFitGallery;

    /** Saved grids may reach the last row; the list below starts after the used rows. */
    private int editRows() {
        int used = 0;
        for (int i = 0; i < slots.length; i++) {
            if (slots[i] >= 0) used = Math.max(used, slots[i] % WIDE / columns + spanY(i, slots[i]));
        }
        return Math.min(rows, used + 1);
    }

    /** Moves the list out of the way once the tiles have settled on more or fewer rows. */
    private void fitGallery() {
        removeCallbacks(mFitGallery);
        if (editRows() == mShownRows) return;
        View shown = grid;
        mFitGallery = () -> {
            if (editing && grid == shown && editRows() != mShownRows) redraw();
        };
        postDelayed(mFitGallery, 260);
    }

    private View control(int i, int w, int h) {
        String title = LABELS[i];
        Runnable more = this::openNetworks;
        switch (i) {
            case 0: return buildConnectivityBox(w, h);
            case 1:
                FrameLayout media = (FrameLayout) buildMediaBox(extent(2), false);
                // The large player keeps its controls in the upper half, like the reference.
                if (h > extent(2)) media.setPadding(0, 0, 0, h - extent(2) - step / 4);
                return media;
            case 2: return mBtnRotate = new GlassCircleBtn(mCtx, R.drawable.ic_ios_cc_rotation_lock,
                    title, COLOR_IOS_WHITE, COLOR_IOS_RED, GLASS_TINT_CIRCLE, Color.WHITE,
                    this::toggleRotationLock, null);
            case 3: return mBtnMirror = action(R.drawable.ic_ios_cc_mirroring, title,
                    () -> routes(android.media.MediaRouter.ROUTE_TYPE_REMOTE_DISPLAY),
                    () -> launchSettings(Settings.ACTION_CAST_SETTINGS));
            case 4:
            case 5:
                boolean brightness = i == 4;
                IosVerticalSlider slider = new IosVerticalSlider(mCtx, brightness ?
                        R.drawable.ic_ios_cc_brightness : R.drawable.ic_ios_cc_volume);
                slider.setContentDescription(title);
                int tint = brightness ? 0xFFFFCC00 : 0xFF00C6F3;
                slider.setIconColors(tint, tint);
                slider.setOnChangeListener(new IosVerticalSlider.OnChangeListener() {
                    @Override public void onProgressChanged(float p, boolean user) {
                        if (!user) return;
                        if (brightness) setBrightnessProgress(p); else setVolumeProgress(p);
                    }
                    @Override public void onLongPress() {
                        if (brightness) mOverlays.showBrightnessOverlay(); else mOverlays.showVolumeOverlay();
                    }
                });
                mGlassViews.add(slider);
                if (brightness) mBrightSlider = slider; else mVolSlider = slider;
                return slider;
            case 6: return buildFocusCapsule(w, h, false);
            case 7: return mBtnFlash = action(R.drawable.ic_ios_cc_flashlight, title, this::toggleFlashlight, null);
            case 8: return new GlassCircleBtn(mCtx, 0, title, COLOR_IOS_WHITE, COLOR_IOS_BLUE,
                    GLASS_TINT_CIRCLE, Color.WHITE, () -> launchSettings(
                    "android.settings.WIFI_DPP_ENROLLEE_QR_CODE_SCANNER"), this::openCamera, IosGlassTheme.IC_QR);
            case 9: return mBtnRecord = new GlassCircleBtn(mCtx, R.drawable.ic_ios_cc_screen_record, title,
                    COLOR_IOS_WHITE, COLOR_IOS_RED, GLASS_TINT_CIRCLE, Color.WHITE, this::toggleScreenRecord, null);
            case 10: return mBtnCamera = action(R.drawable.ic_ios_cc_camera, title, this::openCamera, null);
            case 11: return action(R.drawable.ic_ios_cc_timer, title, this::openTimer, null);
            case 12: return action(R.drawable.ic_ios_cc_calculator, title, this::openCalculator, null);
            case 13: return mLocation = action(R.drawable.ic_ios_cc_loc_arrow, title,
                    this::toggleLocation, this::openLocationSettings);
            case 14: return mBtnDarkMode = new GlassCircleBtn(mCtx, 0, title, COLOR_IOS_WHITE, Color.BLACK,
                    GLASS_TINT_CIRCLE, Color.WHITE, this::toggleDarkMode, mOverlays::showBrightnessOverlay,
                    IosGlassTheme.IC_DARK_MODE);
            case 15: return mBtnBatSaver = action(R.drawable.ic_ios_cc_battery, title, this::toggleBatterySaver,
                    () -> launchSettings(Settings.ACTION_BATTERY_SAVER_SETTINGS));
            case 16: return mAuto = action(R.drawable.ic_ios_cc_brightness, title,
                    this::toggleAutoBrightness, mOverlays::showBrightnessOverlay);
            case 17: return soundPicker(w, h);
            case 18: return mBtnCell = action(R.drawable.ic_ios_signal_4, title, this::toggleMobileData, more);
            case 19: return mExtraAirplane = action(R.drawable.ic_ios_cc_airplane, title, this::toggleAirplane, more);
            case 20: return mBtnBt = action(R.drawable.ic_ios_cc_bluetooth, title, this::toggleBluetooth,
                    this::openBluetoothSettings);
            case 21: return mBtnHotspot = action(R.drawable.ic_hotspot, title, this::toggleHotspot, more);
            case 22: return extraWifi = action(R.drawable.ic_ios_cc_wifi, title, this::toggleWifi, this::openWifiSettings);
            case 23: return action(R.drawable.ic_ios_cc_media_output, title, this::openMediaOutput, mOverlays::showVolumeOverlay);
            case 24: return new GlassCircleBtn(mCtx, 0, title, COLOR_IOS_WHITE, Color.BLACK,
                    GLASS_TINT_CIRCLE, Color.WHITE, () -> launchSettings(Settings.ACTION_SETTINGS),
                    null, IosGlassTheme.IC_SETTINGS);
            case 25: return action(R.drawable.ic_ios_cc_hearing, title, () -> launchSettings(Settings.ACTION_ACCESSIBILITY_SETTINGS), null);
            case 26: return action(R.drawable.ic_ios_cc_focus_moon, title,
                    () -> launchSettings(Settings.ACTION_ZEN_MODE_AUTOMATION_SETTINGS), null);
            default: return action(R.drawable.ic_ios_cc_brightness, title, mOverlays::showGlassTintOverlay, null);
        }
    }

    private GlassCircleBtn action(int icon, String label, Runnable tap, Runnable hold) {
        return new GlassCircleBtn(mCtx, icon, label, COLOR_IOS_WHITE, COLOR_IOS_BLUE,
                GLASS_TINT_CIRCLE, Color.WHITE, tap, hold);
    }



    private void shareNearby() {
        Intent i = new Intent("com.google.android.gms.nearby.sharing.UNIFIED")
                .setPackage("com.google.android.gms").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (i.resolveActivity(mCtx.getPackageManager()) != null) launchIntent(i, null);
        else openBluetoothSettings();
    }

    private void panel(View view, boolean pill) {
        IosLiquidGlassDrawable bg = new IosLiquidGlassDrawable(mCtx,
                IosLiquidGlassDrawable.MODE_LIVE_SCREEN, 32f, pill, GLASS_TINT_BOX);
        bg.attachHost(view);
        view.setBackground(bg);
        mGlassViews.add(view);
        attachGlassPress(view, bg);
    }

    private IosGlassTheme.GlyphDrawable optionsIcon() {
        IosGlassTheme.GlyphDrawable icon = new IosGlassTheme.GlyphDrawable(
                IosGlassTheme.IC_OPTIONS, isLightUi() ? 0x99000000 : 0x9AFFFFFF);
        icon.setBounds(0, 0, dp(12), dp(12));
        return icon;
    }

    private void buildNetworks(int width) {
        int[] icons = {R.drawable.ic_ios_cc_airplane, R.drawable.ic_ios_cc_wifi, 0,
                R.drawable.ic_ios_signal_4, R.drawable.ic_ios_cc_bluetooth, 0, 0};
        String[] names = {"Airplane Mode", "Wi-Fi", "Quick Share", "Mobile Data", "Bluetooth",
                "Personal Hotspot", "VPN"};
        Runnable[] taps = {this::toggleAirplane, this::toggleWifi, this::shareNearby, this::toggleMobileData,
                this::toggleBluetooth, this::toggleHotspot, this::openVpnSettings};
        Runnable[] holds = {() -> launchSettings(Settings.ACTION_AIRPLANE_MODE_SETTINGS),
                this::openWifiSettings, this::shareNearby,
                () -> launchSettings(Settings.ACTION_DATA_ROAMING_SETTINGS), this::openBluetoothSettings,
                () -> launchSettings(Settings.ACTION_WIRELESS_SETTINGS), this::openVpnSettings};
        for (int i = 0; i < names.length; i++) {
            boolean pill = i == 0 || i >= 5;
            int w = pill ? width : step + cell, h = pill ? cell : w;
            int x = pill ? 0 : ((i - 1) % 2) * 2 * step;
            int y = i == 0 ? 0 : (pill ? i : (i < 3 ? 1 : 3)) * step;
            FrameLayout tile = new FrameLayout(mCtx);
            panel(tile, pill);
            int index = i;
            tile.setOnClickListener(v -> { taps[index].run(); postDelayed(this::refreshNetworks, 350); });
            tile.setOnLongClickListener(v -> { holds[index].run(); return true; });
            ImageView badge = networkBadges[i] = new ImageView(mCtx);
            if (icons[i] != 0) badge.setImageResource(icons[i]);
            else badge.setImageDrawable(new IosGlassTheme.GlyphDrawable(i == 2 ?
                    IosGlassTheme.IC_SHARE : i == 5 ? IosGlassTheme.IC_LINK : IosGlassTheme.IC_GLOBE, Color.WHITE));
            int inset = cell / 5, d = cell - inset * 2, pad = d / 5;
            badge.setPadding(pad, pad, pad, pad);
            badge.setBackground(rounded(INNER_CIRCLE_OFF, d));
            put(tile, badge, inset, inset, d, d);
            TextView title = label(names[i], 14);
            TextView state = networkStates[i] = label("", 14);
            state.setTextColor(isLightUi() ? 0xb01c1c1e : 0xafffffff);
            title.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            state.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            int l = pill ? cell * 93 / 100 : cell / 4;
            int t = pill ? cell / 4 : h - cell * 76 / 100;
            put(tile, title, l, t, w - l - inset, cell / 4);
            if (!pill) {
                state.setCompoundDrawablesRelative(null, null, optionsIcon(), null);
                state.setCompoundDrawablePadding(dp(3));
                state.setMaxWidth(w - l - inset);
                state.setOnClickListener(v -> holds[index].run());
            }
            put(tile, state, l, t + cell / 4, pill ? w - l - inset : LayoutParams.WRAP_CONTENT, cell / 4);
            put(grid, tile, x, y, w, h);
        }
    }

    private void refreshNetworks() {
        if (networkBadges[0] == null && minis[0] == null) return;
        boolean[] on = {isAirplaneOn(), isWifiOn(), true,
                isMobileDataOn(), isBluetoothOn(), isHotspotOn(), isVpnActive()};
        int[] colors = {COLOR_IOS_ORANGE, COLOR_IOS_BLUE, COLOR_IOS_BLUE, COLOR_IOS_GREEN,
                COLOR_IOS_BLUE, COLOR_IOS_GREEN, COLOR_IOS_BLUE};
        for (int i = 0; i < on.length; i++) {
            if (networkBadges[i] != null) {
                String value = i == 1 ? getWifiSubtitle() : i == 2 ? "Open" : on[i] ? "On" : "Off";
                networkStates[i].setText(value);
                networkBadges[i].setBackground(rounded(on[i] ? colors[i] : isLightUi() ? 0x71000000 : INNER_CIRCLE_OFF, cell));
                ((View) networkBadges[i].getParent()).setSelected(i != 2 && on[i]);
            }
            if (i >= 3 && minis[i - 3] != null) {
                minis[i - 3].setBackground(rounded(on[i] ? colors[i] : isLightUi() ? 0x71000000 : INNER_CIRCLE_OFF, cell));
            }
        }
    }

    private android.widget.SeekBar mediaSlider(boolean position) {
        android.widget.SeekBar slider = new android.widget.SeekBar(mCtx);
        slider.setMax(1000);
        slider.setContentDescription(position ? "Playback position" : "Media volume");
        slider.setThumb(null);
        slider.setPadding(0, 0, 0, 0);
        GradientDrawable track = rounded(isLightUi() ? 0x39000000 : 0x62FFFFFF, dp(5));
        track.setSize(dp(80), dp(7.5f));
        android.graphics.drawable.ClipDrawable fill = new android.graphics.drawable.ClipDrawable(
                rounded(Color.WHITE, dp(5)), Gravity.LEFT, android.graphics.drawable.ClipDrawable.HORIZONTAL);
        android.graphics.drawable.LayerDrawable layers = new android.graphics.drawable.LayerDrawable(
                new android.graphics.drawable.Drawable[]{track, fill});
        layers.setId(0, android.R.id.background);
        layers.setId(1, android.R.id.progress);
        slider.setMaxHeight(dp(7.5f));
        slider.setMinHeight(dp(7.5f));
        slider.setProgressDrawable(layers);
        slider.setProgressTintList(ColorStateList.valueOf(isLightUi() ? 0xff323338 : Color.WHITE));
        slider.setOnTouchListener((v, e) -> {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) paging = false;
            return false;
        });
        slider.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar bar, int value, boolean user) {
                if (!user) return;
                if (!position) setVolumeProgress(value / 1000f);
                else if (seeking) updateTimeline();
                else if (mSession != null && bar.isEnabled()) {
                    mSession.getTransportControls().seekTo(durationMs() * value / 1000);
                }
            }
            @Override public void onStartTrackingTouch(android.widget.SeekBar bar) {
                if (position) seeking = true; else adjustingVolume = true;
                bar.getParent().requestDisallowInterceptTouchEvent(true);
            }
            @Override public void onStopTrackingTouch(android.widget.SeekBar bar) {
                if (!position) { adjustingVolume = false; return; }
                seeking = false;
                long duration = durationMs();
                if (mSession != null && duration > 0) {
                    mSession.getTransportControls().seekTo(duration * bar.getProgress() / 1000);
                }
            }
        });
        return slider;
    }

    private long durationMs() {
        MediaMetadata data = mSession != null ? mSession.getMetadata() : null;
        return data == null ? 0 : data.getLong(MediaMetadata.METADATA_KEY_DURATION);
    }

    private void updateTimeline() {
        removeCallbacks(tick);
        if (timeline == null || !isShown()) return;
        long total = durationMs();
        PlaybackState state = mSession == null ? null : mSession.getPlaybackState();
        boolean available = total > 0 && state != null && state.getPosition() >= 0;
        boolean running = state != null && state.getState() == PlaybackState.STATE_PLAYING;
        playbackStatus.invalidate();
        timeline.setEnabled(available && (state.getActions() & PlaybackState.ACTION_SEEK_TO) != 0);
        boolean playing = available && running;
        long pos = available ? state.getPosition() : 0;
        if (playing && state.getLastPositionUpdateTime() > 0) {
            pos += (android.os.SystemClock.elapsedRealtime() - state.getLastPositionUpdateTime())
                    * state.getPlaybackSpeed();
        }
        pos = Math.max(0, Math.min(pos, total));
        if (seeking && available) pos = total * timeline.getProgress() / 1000;
        else timeline.setProgress(available ? (int) (pos * 1000 / total) : 0);
        elapsed.setText(available ? android.text.format.DateUtils.formatElapsedTime(pos / 1000) : "–:––");
        remaining.setText(available ? "−" + android.text.format.DateUtils.formatElapsedTime((total - pos) / 1000) : "−–:––");
        if (!adjustingVolume) mediaVolume.setProgress(Math.round(1000 * getVolumeProgress()));
        if (playing) postDelayed(tick, 1000);
    }

    private void buildPlayer(int w, int room) {
        FrameLayout card = new FrameLayout(mCtx);
        panel(card, false);
        int pad = w * 8 / 100;
        int size = w - 2 * pad;
        int h = Math.min(room, Math.round(w * 1.79f));
        int art = Math.min(size, h - dp(260));
        art = Math.max(1, art);
        mMediaArtIv = new ImageView(mCtx);
        mMediaArtIv.setBackground(rounded(0x19ffffff, dp(12)));
        mMediaArtIv.setClipToOutline(true);
        mMediaArtIv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        put(card, mMediaArtIv, (w - art) / 2, pad, art, art);
        int base = pad + art, unit = (h - base) / 16;
        mMediaTitleTv = label("", 15.5f);
        mMediaTitleTv.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        int offset = unit / 3;
        put(card, mMediaTitleTv, pad, base + unit + offset, size - dp(40), unit * 2);
        playbackStatus = new View(mCtx) {
            final android.graphics.Paint ink = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(android.graphics.Canvas canvas) {
                ink.setColor(mMediaTitleTv.getCurrentTextColor());
                boolean animate = mWasPlaying && android.animation.ValueAnimator.areAnimatorsEnabled();
                float y = getHeight() / 2f, r = mDensity;
                long now = android.os.SystemClock.uptimeMillis();
                for (int i = 0; i < 6; i++) {
                    float x = getWidth() / 2f + (i - 2.5f) * 4 * r;
                    float h = animate ? r * (4 + 2.5f * (float) Math.sin(now * 0.011 + 2 * i)) : r;
                    canvas.drawRoundRect(x - r, y - h, x + r, y + h, r, r, ink);
                }
                if (animate && isShown()) postInvalidateDelayed(50);
            }
        };
        playbackStatus.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        put(card, playbackStatus, w - pad - dp(38), base + unit + offset, dp(32), unit * 2);
        mMediaSubtitleTv = label("", 12);
        mMediaSubtitleTv.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        put(card, mMediaSubtitleTv, pad, base + unit * 3 - unit / 3, size, unit);
        timeline = mediaSlider(true);
        put(card, timeline, pad, base + unit * 3 + unit / 2 + offset, size, unit * 2);
        elapsed = label("", 11);
        remaining = label("", 11);
        elapsed.setGravity(Gravity.START);
        remaining.setGravity(Gravity.END);
        elapsed.setAlpha(0.45f);
        remaining.setAlpha(0.45f);
        put(card, elapsed, pad, base + unit * 5 + offset, size / 2, unit * 2);
        put(card, remaining, w / 2, base + unit * 5 + offset, size / 2, unit * 2);
        mMediaPrevIv = makeMediaTransportBtn(R.drawable.ic_ios_cc_prev, dp(36), Color.WHITE, "Previous", this::sendMediaPrev);
        mMediaPlayIv = makeMediaTransportBtn(R.drawable.ic_ios_cc_play, dp(36), Color.WHITE, "Play or pause", this::sendMediaPlayPause);
        mMediaNextIv = makeMediaTransportBtn(R.drawable.ic_ios_cc_next, dp(36), Color.WHITE, "Next", this::sendMediaNext);
        ImageView[] controls = {mMediaPrevIv, mMediaPlayIv, mMediaNextIv};
        for (int i = 0; i < 3; i++) {
            put(card, controls[i], pad + size / 8 + size * i / 4, base + unit * 6 + unit * 2 / 3,
                    size / 4, unit * 3);
        }
        mediaVolume = mediaSlider(false);
        put(card, mediaVolume, pad + size / 10, base + unit * 10, size * 77 / 100, unit * 3);
        for (int i = 0; i < 2; i++) {
            ImageView volume = new ImageView(mCtx);
            if (i == 0) volume.setImageDrawable(new IosGlassTheme.GlyphDrawable(
                    IosGlassTheme.IC_SPEAKER, Color.WHITE));
            else volume.setImageResource(R.drawable.ic_ios_cc_volume);
            if (isLightUi()) volume.setColorFilter(0xff1c1c1e);
            volume.setAlpha(0.66f);
            put(card, volume, i == 0 ? pad : w - pad - dp(24), base + unit * 10, dp(i == 0 ? 16 : 22), unit * 3);
        }
        TextView output = command(isIndonesian() ? "Keluaran" : "Output", this::openMediaOutput);
        output.setContentDescription(isIndonesian() ? "Keluaran audio" : "Audio output");
        output.setTypeface(mSfRegular);
        output.setTextSize(13);
        output.setBackground(rounded(0x22FFFFFF, unit));
        android.graphics.drawable.Drawable route = mCtx.getDrawable(R.drawable.ic_ios_cc_media_output);
        if (isLightUi()) route.mutate().setTint(0xff1c1c1e);
        route.setBounds(0, 0, dp(17), dp(17));
        output.setCompoundDrawablesRelative(route, null, null, null);
        output.setPadding(dp(11), 0, dp(10), 0);
        output.setCompoundDrawablePadding(dp(3));
        int outWidth = Math.max(dp(90), Math.round(output.getPaint().measureText(output.getText().toString())) + dp(43));
        put(card, output, (w - outWidth) / 2, base + unit * 13 - unit / 10, outWidth, unit * 2);
        put(grid, card, 0, Math.min(room - h, Math.round(w * 0.13f)), w, h);
    }



    private void glassPill(View view) {
        IosLiquidGlassDrawable bg = new IosLiquidGlassDrawable(mCtx,
                IosLiquidGlassDrawable.MODE_LIVE_SCREEN, 32f, true, GLASS_TINT_CIRCLE);
        bg.attachHost(view);
        view.setBackground(bg);
        mGlassViews.add(view);
        attachGlassPress(view, bg);
    }

    private View soundPicker(int width, int height) {
        FrameLayout picker = new FrameLayout(mCtx);
        glassPill(picker);
        int step = width / 3;
        int size = Math.min(step, Math.round(height * 0.62f));
        mSoundThumb = new View(mCtx);
        GradientDrawable thumb = new GradientDrawable();
        thumb.setShape(GradientDrawable.OVAL);
        thumb.setColor(Color.WHITE);
        mSoundThumb.setBackground(thumb);
        LayoutParams lp = new LayoutParams(size, size, Gravity.LEFT | Gravity.CENTER_VERTICAL);
        lp.leftMargin = (step - size) / 2;
        picker.addView(mSoundThumb, lp);
        int[] icons = {R.drawable.ic_qs_ringer_audible, R.drawable.ic_qs_ringer_vibrate,
                R.drawable.ic_qs_ringer_silent};
        String[] labels = {"Ring", "Vibrate", "Silent"};
        for (int i = 0; i < icons.length; i++) {
            final int mode = AudioManager.RINGER_MODE_NORMAL - i;
            ImageView item = mSoundModes[i] = new ImageView(mCtx);
            item.setImageResource(icons[i]);
            item.setContentDescription(labels[i]);
            item.setFocusable(true);
            int px = Math.round(size * 0.55f);
            item.setPadding((step - px) / 2, (height - px) / 2, (step - px) / 2, (height - px) / 2);
            item.setOnTouchListener((v, event) -> {
                int a = event.getActionMasked();
                if (a == MotionEvent.ACTION_DOWN) {
                    v.getParent().requestDisallowInterceptTouchEvent(true);
                    mSoundThumb.animate().cancel();
                } else if (a == MotionEvent.ACTION_MOVE) {
                    float x = v.getLeft() + event.getX() - step * 0.5f;
                    mSoundThumb.setTranslationX(Math.max(0f, Math.min(step * 2f, x)));
                } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                    v.getParent().requestDisallowInterceptTouchEvent(false);
                    if (a == MotionEvent.ACTION_UP && event.getY() >= 0 && event.getY() < height) {
                        int selected = Math.max(0, Math.min(2, (int) ((v.getLeft() + event.getX()) / step)));
                        mSoundModes[selected].performClick();
                    } else {
                        updateSoundPicker();
                    }
                }
                return true;
            });
            item.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                setRingerMode(mode);
                updateSoundPicker();
            });
            LayoutParams pos = new LayoutParams(step, height, Gravity.LEFT);
            pos.leftMargin = step * i;
            picker.addView(item, pos);
        }
        return picker;
    }

    private void updateSoundPicker() {
        if (mSoundThumb == null) return;
        int selected = Math.max(0, Math.min(2, AudioManager.RINGER_MODE_NORMAL - getRingerMode()));
        int x = selected * mSoundModes[0].getLayoutParams().width;
        if (isShown() && mSoundThumb.isLaidOut()) {
            mSoundThumb.animate().translationX(x).setDuration(180)
                    .setInterpolator(new android.view.animation.OvershootInterpolator(0.7f)).start();
        } else {
            mSoundThumb.animate().cancel();
            mSoundThumb.setTranslationX(x);
        }
        for (int i = 0; i < 3; i++) {
            mSoundModes[i].setSelected(i == selected);
            mSoundModes[i].setImageTintList(ColorStateList.valueOf(i == selected ? COLOR_IOS_RED : 0x99FFFFFF));
        }
    }

    private ImageView makeSignalIconView() {
        ImageView iv = new ImageView(mCtx);
        iv.setImageDrawable(new com.android.systemui.statusbar.IosSignalDrawable(mCtx));
        iv.setImageLevel(mSignalLevel);
        iv.setImageTintList(ColorStateList.valueOf(0xF5FFFFFF));
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(16), dp(12));
        lp.rightMargin = dp(5);
        iv.setLayoutParams(lp);
        return iv;
    }

    private void openNetworks() {
        if (isLandscape()) mOverlays.showConnectivityOverlay(); else showPage(2);
    }

    private View buildConnectivityBox(int width, int height) {
        boolean row = width > height * 2;
        int boxSize = row ? height * 2 : width;
        LinearLayout box = new LinearLayout(mCtx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setClipChildren(false);

        IosLiquidGlassDrawable bg = new IosLiquidGlassDrawable(
                mCtx, IosLiquidGlassDrawable.MODE_LIVE_SCREEN, 30f, false, GLASS_TINT_BOX);
        bg.attachHost(box);
        box.setBackground(bg);
        mGlassViews.add(box);

        int pad = Math.round(boxSize * (row ? 0.06f : 0.094f));
        int innerGap = Math.round(boxSize * 0.094f);
        int subCircle = row ? height - pad * 2 : (boxSize - pad * 2 - innerGap) / 2;
        if (row) box.setOrientation(LinearLayout.HORIZONTAL);
        box.setPadding(pad, pad, pad, pad);

        LinearLayout topRow = new LinearLayout(mCtx);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams trLp = row ? new LinearLayout.LayoutParams(0, subCircle, 1f)
                : new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, subCircle);
        if (!row) trLp.bottomMargin = innerGap;

        mBtnAirplane = new GlassCircleBtn(mCtx, R.drawable.ic_ios_cc_airplane, "Airplane Mode",
                COLOR_IOS_ORANGE, Color.WHITE, INNER_CIRCLE_OFF, Color.WHITE,
                this::toggleAirplane, this::openNetworks);
        GlassCircleBtn share = new GlassCircleBtn(mCtx, 0, "Quick Share",
                COLOR_IOS_BLUE, Color.WHITE, INNER_CIRCLE_OFF, Color.WHITE,
                this::shareNearby, this::openNetworks, IosGlassTheme.IC_SHARE);
        // Quick Share opens the system chooser. Its blue icon is a shortcut, not a radio state.
        share.setBackground(rounded(COLOR_IOS_BLUE, subCircle));
        LinearLayout.LayoutParams c1 = new LinearLayout.LayoutParams(subCircle, subCircle);
        c1.rightMargin = innerGap;
        topRow.addView(mBtnAirplane, c1);
        topRow.addView(share, new LinearLayout.LayoutParams(subCircle, subCircle));
        box.addView(topRow, trLp);

        LinearLayout botRow = new LinearLayout(mCtx);
        botRow.setOrientation(LinearLayout.HORIZONTAL);
        botRow.setGravity(Gravity.CENTER);

        mBtnWifi = new GlassCircleBtn(mCtx, R.drawable.ic_ios_cc_wifi, "Wi-Fi",
                COLOR_IOS_BLUE, Color.WHITE, INNER_CIRCLE_OFF, Color.WHITE,
                this::toggleWifi, this::openNetworks);
        LinearLayout.LayoutParams c3 = new LinearLayout.LayoutParams(subCircle, subCircle);
        c3.rightMargin = innerGap;
        botRow.addView(mBtnWifi, c3);

        // The small icons share one touch target.
        LinearLayout subGrid = new LinearLayout(mCtx);
        subGrid.setOrientation(LinearLayout.VERTICAL);
        subGrid.setGravity(Gravity.CENTER);
        subGrid.setClickable(true);
        subGrid.setFocusable(true);
        subGrid.setContentDescription("More connectivity options");
        subGrid.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            openNetworks();
        });
        int miniGap = dp(4);
        int miniSz = Math.max(1, (subCircle - miniGap) / 2);
        LinearLayout mg1 = new LinearLayout(mCtx);
        mg1.setOrientation(LinearLayout.HORIZONTAL);
        mg1.addView(minis[0] = makeMiniDot(R.drawable.ic_ios_signal_4, 0, miniSz, miniGap));
        mg1.addView(minis[1] = makeMiniDot(R.drawable.ic_ios_cc_bluetooth, 0, miniSz, 0));
        LinearLayout.LayoutParams mg1Lp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, miniSz);
        mg1Lp.bottomMargin = miniGap;
        subGrid.addView(mg1, mg1Lp);

        LinearLayout mg2 = new LinearLayout(mCtx);
        mg2.setOrientation(LinearLayout.HORIZONTAL);
        mg2.addView(minis[2] = makeMiniDot(0, IosGlassTheme.IC_LINK, miniSz, miniGap));
        mg2.addView(minis[3] = makeMiniDot(0, IosGlassTheme.IC_GLOBE, miniSz, 0));
        subGrid.addView(mg2, new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, miniSz));

        botRow.addView(subGrid, new LinearLayout.LayoutParams(subCircle, subCircle));
        box.addView(botRow, row ? new LinearLayout.LayoutParams(0, subCircle, 1f)
                : new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, subCircle));
        return box;
    }

    private View makeMiniDot(int iconRes, int glyphId, int size, int rightMargin) {
        FrameLayout fl = new FrameLayout(mCtx);
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.OVAL);
        gd.setColor(0x36FFFFFF);
        fl.setBackground(gd);
        ImageView iv = new ImageView(mCtx);
        if (iconRes != 0) {
            iv.setImageResource(iconRes);
            iv.setImageTintList(ColorStateList.valueOf(0xE8FFFFFF));
        } else {
            iv.setImageDrawable(new IosGlassTheme.GlyphDrawable(glyphId, 0xE8FFFFFF));
        }
        int g = Math.round(size * (glyphId == IosGlassTheme.IC_LINK ? 0.73f : 0.61f));
        fl.addView(iv, new FrameLayout.LayoutParams(g, g, Gravity.CENTER));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
        lp.rightMargin = rightMargin;
        fl.setLayoutParams(lp);
        return fl;
    }

    private View buildMediaBox(int boxSize, boolean landscapeStyle) {
        FrameLayout box = new FrameLayout(mCtx);
        box.setClipChildren(false);
        IosLiquidGlassDrawable bg = new IosLiquidGlassDrawable(
                mCtx, IosLiquidGlassDrawable.MODE_LIVE_SCREEN, landscapeStyle ? 30f : 34f, false, GLASS_TINT_MEDIA);
        bg.attachHost(box);
        box.setBackground(bg);
        mGlassViews.add(box);
        attachGlassPress(box, bg);
        box.setOnClickListener(v -> { if (isLandscape()) mOverlays.showMediaOverlay(); else showPage(1); });
        box.setOnLongClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            if (isLandscape()) mOverlays.showMediaOverlay(); else showPage(1);
            return true;
        });

        mMediaLandscapeStyle = landscapeStyle;
        {
            FrameLayout artWrap = new FrameLayout(mCtx);
            GradientDrawable aBg = new GradientDrawable();
            aBg.setColor(0x20FFFFFF);
            aBg.setCornerRadius(dp(14));
            artWrap.setBackground(aBg);
            artWrap.setClipToOutline(true);
            artWrap.setVisibility(GONE);
            mMediaArtWrap = artWrap;
            mMediaArtIv = new ImageView(mCtx);
            mMediaArtIv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            artWrap.addView(mMediaArtIv, new FrameLayout.LayoutParams(
                    LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
            int artSz = Math.round(boxSize * 0.34f);
            LayoutParams aLp = new LayoutParams(artSz, artSz, Gravity.TOP | Gravity.START);
            aLp.leftMargin = Math.round(boxSize * 0.095f);
            aLp.topMargin = aLp.leftMargin;
            box.addView(artWrap, aLp);
        }

        // Upper-right circular Media Output icon (AirPlay)
        FrameLayout outBtn = new FrameLayout(mCtx);
        mMediaOutBtn = outBtn;
        if (landscapeStyle) outBtn.setVisibility(GONE);
        GradientDrawable obBg = new GradientDrawable();
        obBg.setShape(GradientDrawable.OVAL);
        obBg.setColor(0x20FFFFFF);
        outBtn.setBackground(obBg);
        outBtn.setContentDescription("Media output");
        ImageView outIv = mMediaOutIv = new ImageView(mCtx);
        outIv.setImageResource(R.drawable.ic_ios_cc_media_output);
        outIv.setImageTintList(ColorStateList.valueOf(0xF0FFFFFF));
        outBtn.addView(outIv, new FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER));
        outBtn.setOnClickListener(v -> openMediaOutput());
        int outSz = Math.round(boxSize * 0.27f);
        LayoutParams outLp = new LayoutParams(outSz, outSz, Gravity.TOP | Gravity.END);
        outLp.topMargin = dp(landscapeStyle ? 12 : 14);
        outLp.rightMargin = dp(landscapeStyle ? 12 : 14);
        box.addView(outBtn, outLp);

        LinearLayout titles = new LinearLayout(mCtx);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setGravity(Gravity.START);
        titles.setPadding(dp(17), 0, dp(13), 0);

        mMediaTitleTv = new TextView(mCtx);
        softShadow(mMediaTitleTv);
        mMediaTitleTv.setText(isIndonesian() ? "Tidak Diputar" : "Not Playing");
        mMediaTitleTv.setTextColor(0xEBFFFFFF);
        mMediaTitleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, landscapeStyle ? 13f : 15f);
        mMediaTitleTv.setTypeface(mSfMedium);
        mMediaTitleTv.setSingleLine(true);
        mMediaTitleTv.setEllipsize(TextUtils.TruncateAt.END);
        mMediaTitleTv.setGravity(Gravity.START);
        titles.addView(mMediaTitleTv);

        mMediaSubtitleTv = new TextView(mCtx);
        softShadow(mMediaSubtitleTv);
        mMediaSubtitleTv.setTextColor(0x99FFFFFF);
        mMediaSubtitleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        mMediaSubtitleTv.setTypeface(mSfRegular);
        mMediaSubtitleTv.setSingleLine(true);
        mMediaSubtitleTv.setEllipsize(TextUtils.TruncateAt.END);
        mMediaSubtitleTv.setGravity(Gravity.START);
        mMediaSubtitleTv.setVisibility(GONE);
        titles.addView(mMediaSubtitleTv);

        LayoutParams tLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_VERTICAL | Gravity.START);
        tLp.topMargin = landscapeStyle ? dp(10) : Math.round(boxSize * 0.095f);
        tLp.bottomMargin = 0;
        box.addView(titles, tLp);

        LinearLayout transport = new LinearLayout(mCtx);
        transport.setOrientation(LinearLayout.HORIZONTAL);
        transport.setGravity(Gravity.CENTER);

        mMediaPrevIv = makeMediaTransportBtn(R.drawable.ic_ios_cc_prev, dp(26), 0x58FFFFFF, "Previous",
                () -> sendMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS));
        mMediaPlayIv = makeMediaTransportBtn(R.drawable.ic_ios_cc_play, dp(28), 0xF5FFFFFF, "Play or pause",
                () -> sendMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE));
        mMediaNextIv = makeMediaTransportBtn(R.drawable.ic_ios_cc_next, dp(26), 0x58FFFFFF, "Next",
                () -> sendMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT));

        transport.addView(mMediaPrevIv, new LinearLayout.LayoutParams(0, dp(42), 1f));
        transport.addView(mMediaPlayIv, new LinearLayout.LayoutParams(0, dp(42), 1f));
        transport.addView(mMediaNextIv, new LinearLayout.LayoutParams(0, dp(42), 1f));

        LayoutParams trLp = new LayoutParams(LayoutParams.MATCH_PARENT, dp(42), Gravity.BOTTOM);
        trLp.bottomMargin = dp(5);
        trLp.leftMargin = dp(8);
        trLp.rightMargin = dp(8);
        box.addView(transport, trLp);

        return box;
    }

    private ImageView makeMediaTransportBtn(int resId, int iconPx, int tint, String desc, Runnable onClick) {
        ImageView iv = new ImageView(mCtx);
        iv.setImageResource(resId);
        iv.setImageTintList(ColorStateList.valueOf(tint));
        iv.setContentDescription(desc);
        boolean play = resId == R.drawable.ic_ios_cc_play;
        int pad = play ? dp(iconPx > dp(30) ? 5.5f : 7f) : dp(iconPx > dp(30) ? 0 : 5);
        iv.setPadding(pad, pad, pad, pad);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        iv.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            v.animate().scaleX(0.86f).scaleY(0.86f).setDuration(80)
                    .withEndAction(() -> v.animate().scaleX(1f).scaleY(1f).setDuration(120).start()).start();
            onClick.run();
            mHandler.postDelayed(this::refreshMediaState, 220);
        });
        return iv;
    }

    private View buildFocusCapsule(int width, int height, boolean showSubtitle) {
        LinearLayout pill = new LinearLayout(mCtx);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(Math.round(height * 0.2f), 0, dp(12), 0);
        pill.setClickable(true);
        pill.setFocusable(true);
        pill.setContentDescription("Focus Do Not Disturb");

        mFocusPillBg = new IosLiquidGlassDrawable(
                mCtx, IosLiquidGlassDrawable.MODE_LIVE_SCREEN, height * 0.5f / mDensity, true, GLASS_TINT_CIRCLE);
        mFocusPillBg.attachHost(pill);
        pill.setBackground(mFocusPillBg);
        mGlassViews.add(pill);

        int badgeD = Math.max(dp(34), Math.round(height * 0.59f));
        FrameLayout badge = new FrameLayout(mCtx);
        mFocusInnerBadgeBg = new GradientDrawable();
        mFocusInnerBadgeBg.setShape(GradientDrawable.OVAL);
        mFocusInnerBadgeBg.setColor(0x32FFFFFF);
        badge.setBackground(mFocusInnerBadgeBg);

        mFocusGlyphIv = new ImageView(mCtx);
        mFocusGlyphIv.setImageResource(showSubtitle ? R.drawable.ic_ios_cc_focus_moon : R.drawable.ic_ios_cc_focus);
        mFocusGlyphIv.setImageTintList(ColorStateList.valueOf(Color.WHITE));
        int gSz = Math.round(badgeD * 0.60f);
        badge.addView(mFocusGlyphIv, new FrameLayout.LayoutParams(gSz, gSz, Gravity.CENTER));
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(badgeD, badgeD);
        bLp.rightMargin = dp(10);
        pill.addView(badge, bLp);

        LinearLayout txt = new LinearLayout(mCtx);
        txt.setOrientation(LinearLayout.VERTICAL);

        mFocusLabelTv = new TextView(mCtx);
        softShadow(mFocusLabelTv);
        mFocusLabelTv.setText(showSubtitle ? "Do Not Disturb" : (isIndonesian() ? "Fokus" : "Focus"));
        mFocusLabelTv.setTextColor(0xF5FFFFFF);
        mFocusLabelTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, showSubtitle ? 11.5f : 14f);
        mFocusLabelTv.setTypeface(mSfMedium);
        mFocusLabelTv.setMaxLines(2);
        mFocusLabelTv.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_BALANCED);
        mFocusLabelTv.setEllipsize(TextUtils.TruncateAt.END);
        txt.addView(mFocusLabelTv);

        if (showSubtitle) {
            mFocusSubTv = new TextView(mCtx);
            softShadow(mFocusSubTv);
            mFocusSubTv.setText("Off");
            mFocusSubTv.setTextColor(0xA6FFFFFF);
            mFocusSubTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            mFocusSubTv.setTypeface(mSfRegular);
            mFocusSubTv.setSingleLine(true);
            txt.addView(mFocusSubTv);
        }
        pill.addView(txt, new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

        ImageView options = new ImageView(mCtx);
        options.setImageDrawable(optionsIcon());
        options.setScaleType(ImageView.ScaleType.FIT_CENTER);
        options.setPadding(dp(4), 0, dp(4), 0);
        options.setContentDescription("Focus settings");
        options.setOnClickListener(v -> launchSettings(Settings.ACTION_ZEN_MODE_SETTINGS));
        pill.addView(options, new LinearLayout.LayoutParams(dp(22), height));
        pill.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            toggleDnd();
        });
        pill.setOnLongClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            launchSettings(Settings.ACTION_ZEN_MODE_SETTINGS);
            return true;
        });
        attachGlassPress(pill, mFocusPillBg);
        return pill;
    }

    private void attachGlassPress(View v, IosLiquidGlassDrawable bg) {
        v.setOnTouchListener((view, ev) -> {
            bg.setHotspot(ev.getX(), ev.getY());
            if (ev.getActionMasked() == MotionEvent.ACTION_DOWN) {
                bg.setPressedState(true);
                float scale = view instanceof GlassCircleBtn ? 0.92f : 0.96f;
                view.animate().scaleX(scale).scaleY(scale).setDuration(90).start();
            } else if (ev.getActionMasked() == MotionEvent.ACTION_UP
                    || ev.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                bg.setPressedState(false);
                view.animate().scaleX(1f).scaleY(1f).setDuration(140).start();
            }
            return false;
        });
    }

    // ---- Real State Refresh ----
    private boolean isLightUi() {
        return mGlassEngine.useLightGlassStyle(true);
    }

    public void refreshAllStates() {
        boolean light = isLightUi();
        refreshHeaderStatus();
        GlassCircleBtn[] allBtns = {
            mBtnAirplane, mExtraAirplane, mBtnCell, mBtnWifi, mBtnBt, mBtnHotspot, extraWifi,
            mBtnRotate, mBtnMirror, mBtnFlash, mBtnCamera,
            mBtnRecord, mBtnDarkMode, mBtnBatSaver
        };
        for (GlassCircleBtn b : allBtns) {
            if (b != null) b.setLightMode(light);
        }
        int priInk = light ? 0xF01C1C1E : 0xF5FFFFFF;
        if (priInk != mLastGlyphInk) {
            mLastGlyphInk = priInk;
            if (mLandPlusIv != null) mLandPlusIv.setImageDrawable(new IosGlassTheme.GlyphDrawable(IosGlassTheme.IC_PLUS, priInk));
            if (mLandPowerIv != null) mLandPowerIv.setImageDrawable(new IosGlassTheme.GlyphDrawable(IosGlassTheme.IC_POWER, priInk));
        }
        if (mMediaOutIv != null) mMediaOutIv.setImageTintList(ColorStateList.valueOf(priInk));
        boolean airOn = isAirplaneOn();
        boolean wifiOn = isWifiOn();
        boolean hotOn = isHotspotOn();
        if (mBtnAirplane != null) mBtnAirplane.setActive(airOn);
        if (mExtraAirplane != null) mExtraAirplane.setActive(airOn);
        if (mBtnCell != null) mBtnCell.setActive(isMobileDataOn());
        if (mBtnWifi != null) mBtnWifi.setActive(wifiOn);
        if (mBtnBt != null) mBtnBt.setActive(isBluetoothOn());
        if (mBtnHotspot != null) mBtnHotspot.setActive(hotOn);
        if (extraWifi != null) extraWifi.setActive(wifiOn);
        refreshNetworks();
        updateSoundPicker();
        if (mLocation != null) mLocation.setActive(isLocationOn());
        if (mAuto != null) mAuto.setActive(isAutoBrightnessOn());
        if (mBtnDarkMode != null) mBtnDarkMode.setActive(isDarkModeOn());
        if (mBtnBatSaver != null) mBtnBatSaver.setActive(mPowerMgr != null && mPowerMgr.isPowerSaveMode());

        boolean rotLocked = isRotationLocked();
        if (mBtnRotate != null) mBtnRotate.setActive(rotLocked);
        boolean dnd = isDndOn();
        if (moon != null) moon.setVisibility(dnd ? VISIBLE : GONE);
        if (mFocusPillBg != null) {
            mFocusInnerBadgeBg.setColor(dnd ? Color.WHITE : 0x30FFFFFF);
            mFocusGlyphIv.setImageResource(R.drawable.ic_ios_cc_focus_moon);
            mFocusGlyphIv.setImageTintList(ColorStateList.valueOf(dnd ? COLOR_IOS_INDIGO : priInk));
            mFocusLabelTv.setTextColor(priInk);
            String fLabel = isIndonesian() ? (dnd ? "Jangan Ganggu" : "Fokus")
                    : (dnd ? "Do Not Disturb" : "Focus");
            if (!TextUtils.equals(mFocusLabelTv.getText(), fLabel)) mFocusLabelTv.setText(fLabel);
        }

        if (mBtnMirror != null) {
            android.media.MediaRouter router = mCtx.getSystemService(android.media.MediaRouter.class);
            android.media.MediaRouter.RouteInfo route = router == null ? null : router.getSelectedRoute();
            mBtnMirror.setActive(route != null && !route.isDefault() &&
                    route.matchesTypes(android.media.MediaRouter.ROUTE_TYPE_REMOTE_DISPLAY));
        }
        if (mBrightSlider != null) mBrightSlider.setProgress(getBrightnessProgress());
        if (mVolSlider != null) mVolSlider.setProgress(getVolumeProgress());

        updateFlashlightUi();
        updateRecordUi();
        refreshMediaState();
    }

    private void refreshHeaderStatus() {
        boolean light = isLightUi();
        int hdrInk = light ? 0xF01C1C1E : 0xF5FFFFFF;
        if (mSim1SignalIv != null) mSim1SignalIv.setImageTintList(ColorStateList.valueOf(hdrInk));
        if (mSim1CarrierTv != null) mSim1CarrierTv.setTextColor(hdrInk);
        if (mHeaderWifiIv != null) mHeaderWifiIv.setImageTintList(ColorStateList.valueOf(hdrInk));
        if (mBatteryPctTv != null) mBatteryPctTv.setTextColor(hdrInk);
        if (mHeaderBatteryDrawable != null) {
            mHeaderBatteryDrawable.setColors(hdrInk, light ? 0x441C1C1E : 0x55FFFFFF, hdrInk);
        }
        if (mSim1CarrierTv != null) {
            List<SubscriptionInfo> rawSubs = null;
            try {
                if (mSubMgr != null) rawSubs = mSubMgr.getActiveSubscriptionInfoList();
            } catch (SecurityException ignored) {}
            List<SubscriptionInfo> subs = new ArrayList<>();
            int dataSubId = SubscriptionManager.getDefaultDataSubscriptionId();
            if (rawSubs != null) {
                for (SubscriptionInfo s : rawSubs) {
                    boolean enabled = true;
                    try {
                        if (mSubMgr != null) enabled = mSubMgr.isSubscriptionEnabled(s.getSubscriptionId());
                    } catch (Exception ignored) {}
                    if (!enabled) continue;
                    if (s.getSubscriptionId() == dataSubId) {
                        subs.add(0, s);
                    } else {
                        subs.add(s);
                    }
                }
            }
            int count = subs.size();
            boolean airplane = isAirplaneOn();
            for (int i = 0; i < 2; i++) {
                TextView carrier = i == 0 ? mSim1CarrierTv : secondCarrier;
                if (carrier == null) continue;
                ImageView signal = i == 0 ? mSim1SignalIv : secondSignal;
                TextView badge = i == 0 ? firstBadge : secondBadge;
                SubscriptionInfo sub = i < count ? subs.get(i) : null;
                boolean visible = sub != null && !airplane;
                carrier.setVisibility(i == 0 || visible ? VISIBLE : GONE);
                signal.setVisibility(visible ? VISIBLE : GONE);
                badge.setVisibility(visible && count > 1 ? VISIBLE : GONE);
                badge.setTextColor(hdrInk);
                ((GradientDrawable) badge.getBackground()).setStroke(dp(1), hdrInk);
                String badgeTxt = sub != null && sub.getSubscriptionId() == dataSubId ? "D" : "P";
                if (!TextUtils.equals(badge.getText(), badgeTxt)) badge.setText(badgeTxt);
                carrier.setTextColor(hdrInk);
                signal.setImageTintList(ColorStateList.valueOf(hdrInk));
                CharSequence name = visible ? sub.getCarrierName() : null;
                int bars = 0;
                if (visible && mTelMgr != null) {
                    try {
                        TelephonyManager subTm = mTelMgr.createForSubscriptionId(sub.getSubscriptionId());
                        ServiceState ss = subTm.getServiceState();
                        boolean inService = ss != null && ss.getState() == ServiceState.STATE_IN_SERVICE;
                        if (inService) {
                            SignalStrength strength = subTm.getSignalStrength();
                            bars = strength == null ? 0 : Math.max(0, Math.min(4, strength.getLevel()));
                        } else {
                            bars = 0;
                            name = "No Service";
                        }
                    } catch (SecurityException e) {
                        bars = 0;
                    }
                }
                CharSequence carrierTxt = airplane ? "Airplane Mode" : count == 0 ? "No SIM"
                        : TextUtils.isEmpty(name) ? "No Service" : name;
                if (!TextUtils.equals(carrier.getText(), carrierTxt)) carrier.setText(carrierTxt);
                if (visible) {
                    signal.setImageLevel(bars);
                }
            }
            WifiInfo wifi = isWifiOn() ? mWifiMgr.getConnectionInfo() : null;
            boolean connected = wifi != null && wifi.getNetworkId() >= 0;
            mHeaderWifiIv.setVisibility(connected ? VISIBLE : GONE);
            if (connected) {
                int level = WifiManager.calculateSignalLevel(wifi.getRssi(), 5);
                mHeaderWifiIv.setImageDrawable(new com.android.systemui.statusbar.StatusBarWifiView.WifiBands(level, false));
            }
        }

        if (mBatteryPctTv != null) mBatteryPctTv.setText(mBatteryLevel + "%");
        if (mHeaderBatteryDrawable != null) {
            mHeaderBatteryDrawable.setBatteryLevel(mBatteryLevel);
            mHeaderBatteryDrawable.setCharging(mBatteryCharging);
            mHeaderBatteryDrawable.setPowerSaveEnabled(mPowerMgr != null && mPowerMgr.isPowerSaveMode());
        }
    }

    private void refreshMediaState() {
        if (!isShown() || mMediaTitleTv == null) return;
        MediaController selected = null;
        String title = null, artist = null;
        boolean playing = false;
        Bitmap art = null;
        if (mMediaMgr != null) {
            try {
                List<MediaController> list = mMediaMgr.getActiveSessions(null);
                if (list != null) {
                    for (MediaController mc : list) {
                        PlaybackState ps = mc.getPlaybackState();
                        if (ps == null || ps.getState() == PlaybackState.STATE_ERROR
                                || ps.getState() == PlaybackState.STATE_NONE) continue;
                        if (selected == null || (ps != null && ps.getState() == PlaybackState.STATE_PLAYING)) {
                            selected = mc;
                            title = artist = null; art = null;
                            playing = ps != null && ps.getState() == PlaybackState.STATE_PLAYING;
                        } else continue;
                        MediaMetadata mm = mc.getMetadata();
                        if (mm != null) {
                            String t = mm.getString(MediaMetadata.METADATA_KEY_TITLE);
                            if (!TextUtils.isEmpty(t)) {
                                title = t;
                                artist = mm.getString(MediaMetadata.METADATA_KEY_ARTIST);
                                art = mm.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
                                if (art == null) art = mm.getBitmap(MediaMetadata.METADATA_KEY_ART);
                                playing = (ps != null && ps.getState() == PlaybackState.STATE_PLAYING);
                                if (playing) break;
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {}
        }
        if (mSession != null && (selected == null ||
                !mSession.getSessionToken().equals(selected.getSessionToken()))) {
            mSession.unregisterCallback(mPlayback);
            mSession = null;
        }
        if (selected != null && mSession == null) {
            mSession = selected;
            selected.registerCallback(mPlayback, mHandler);
        }
        if (mWasPlaying != playing && mMediaPlayIv != null) {
            mWasPlaying = playing;
            mMediaPlayIv.setAlpha(0.45f);
            mMediaPlayIv.animate().alpha(1f).setDuration(STATE_MS);
        }
        if (mMediaArtIv != null) {
            mMediaArtIv.setImageBitmap(art);
        }
        if (mMediaArtWrap != null) {
            mMediaArtWrap.setVisibility(art != null || !mMediaLandscapeStyle ? VISIBLE : GONE);
        }
        if (mMediaOutBtn != null && mMediaLandscapeStyle) {
            mMediaOutBtn.setVisibility((playing || !TextUtils.isEmpty(title)) ? VISIBLE : GONE);
        }
        boolean light = isLightUi();
        int mPri = light ? 0xEC1C1C1E : 0xF5FFFFFF;
        int mSec = light ? 0x991C1C1E : 0xC8FFFFFF;
        int mDis = light ? 0x551C1C1E : 0x55FFFFFF;
        if (TextUtils.isEmpty(title)) {
            mMediaTitleTv.setText(isIndonesian() ? "Tidak Diputar" : "Not Playing");
            mMediaTitleTv.setTextColor(mPri);
            if (mMediaSubtitleTv != null) mMediaSubtitleTv.setVisibility(GONE);
            if (mMediaPrevIv != null) mMediaPrevIv.setImageTintList(ColorStateList.valueOf(mDis));
            if (mMediaNextIv != null) mMediaNextIv.setImageTintList(ColorStateList.valueOf(mDis));
        } else {
            mMediaTitleTv.setText(title);
            mMediaTitleTv.setTextColor(mPri);
            if (mMediaSubtitleTv != null) {
                if (!TextUtils.isEmpty(artist)) {
                    mMediaSubtitleTv.setText(artist);
                    mMediaSubtitleTv.setTextColor(mSec);
                    mMediaSubtitleTv.setVisibility(VISIBLE);
                } else {
                    mMediaSubtitleTv.setVisibility(GONE);
                }
            }
            if (mMediaPrevIv != null) mMediaPrevIv.setImageTintList(ColorStateList.valueOf(mPri));
            if (mMediaNextIv != null) mMediaNextIv.setImageTintList(ColorStateList.valueOf(mPri));
        }
        PlaybackState state = mSession != null ? mSession.getPlaybackState() : null;
        long actions = state == null ? 0 : state.getActions();
        if (mMediaPrevIv != null) {
            mMediaPrevIv.setEnabled((actions & PlaybackState.ACTION_SKIP_TO_PREVIOUS) != 0);
            if (!mMediaPrevIv.isEnabled()) mMediaPrevIv.setImageTintList(ColorStateList.valueOf(mDis));
        }
        if (mMediaNextIv != null) {
            mMediaNextIv.setEnabled((actions & PlaybackState.ACTION_SKIP_TO_NEXT) != 0);
            if (!mMediaNextIv.isEnabled()) mMediaNextIv.setImageTintList(ColorStateList.valueOf(mDis));
        }
        if (mMediaPlayIv != null) {
            updateTimeline();
            mMediaPlayIv.setContentDescription(playing
                    ? (isIndonesian() ? "Jeda" : "Pause") : (isIndonesian() ? "Putar" : "Play"));
            mMediaPlayIv.setImageResource(playing ? R.drawable.ic_ios_cc_pause : R.drawable.ic_ios_cc_play);
            mMediaPlayIv.setImageTintList(ColorStateList.valueOf(mPri));
        }
    }

    private void updateFlashlightUi() { if (mBtnFlash != null) mBtnFlash.setActive(mTorchOn); }

    private void updateRecordUi() {
        try {
            RecordingController rc = Dependency.get(RecordingController.class);
            if (rc != null) mRecordingActive = rc.isRecording();
        } catch (Throwable ignored) {}
        if (mBtnRecord != null) mBtnRecord.setActive(mRecordingActive);
    }

    private void openPowerMenu() {
        try {
            if (GlobalActionsImpl.isBlockedByKeyguard(mCtx)) {
                // Ask for unlock first, then open the menu.
                Dependency.get(ActivityStarter.class).dismissKeyguardThenExecute(() -> {
                    showPowerMenu();
                    return false;
                }, null, true /* afterKeyguardGone */);
                return;
            }
            showPowerMenu();
        } catch (Throwable ignored) {}
    }

    private void showPowerMenu() {
        try {
            CommandQueue cq = SysUiServiceProvider.getComponent(mCtx, CommandQueue.class);
            if (cq != null) {
                cq.animateCollapsePanels();
                cq.showGlobalActionsMenu();
            }
        } catch (Throwable ignored) {}
    }

    // ---- Real System Toggles & Host Methods ----
    public boolean isAirplaneOn() {
        return Settings.Global.getInt(mCtx.getContentResolver(), Settings.Global.AIRPLANE_MODE_ON, 0) != 0;
    }

    public void toggleAirplane() {
        boolean next = !isAirplaneOn();
        try {
            Settings.Global.putInt(mCtx.getContentResolver(), Settings.Global.AIRPLANE_MODE_ON, next ? 1 : 0);
            Intent i = new Intent(Intent.ACTION_AIRPLANE_MODE_CHANGED);
            i.putExtra("state", next);
            mCtx.sendBroadcast(i);
        } catch (Throwable ignored) {}
        boolean aOn = isAirplaneOn();
        if (mBtnAirplane != null) mBtnAirplane.setActive(aOn);
        if (mExtraAirplane != null) mExtraAirplane.setActive(aOn);
    }

    public boolean isMobileDataOn() {
        if (mTelMgr != null) {
            try { return mTelMgr.isDataEnabled(); } catch (Throwable ignored) {}
        }
        return Settings.Global.getInt(mCtx.getContentResolver(), "mobile_data", 0) != 0;
    }

    public void toggleMobileData() {
        boolean next = !isMobileDataOn();
        try {
            if (mTelMgr != null) mTelMgr.setDataEnabled(next);
            Settings.Global.putInt(mCtx.getContentResolver(), "mobile_data", next ? 1 : 0);
        } catch (Throwable ignored) {}
        boolean on = isMobileDataOn();
        if (mBtnCell != null) mBtnCell.setActive(on);
    }

    public boolean isWifiOn() { return mWifiMgr != null && mWifiMgr.isWifiEnabled(); }

    public void toggleWifi() {
        if (mWifiMgr != null) {
            mWifiMgr.setWifiEnabled(!mWifiMgr.isWifiEnabled());
            if (mBtnWifi != null) mBtnWifi.setActive(isWifiOn());
        }
    }

    public boolean isBluetoothOn() {
        BluetoothAdapter ba = BluetoothAdapter.getDefaultAdapter();
        return ba != null && ba.isEnabled();
    }

    public void toggleBluetooth() {
        BluetoothAdapter ba = BluetoothAdapter.getDefaultAdapter();
        if (ba != null) {
            if (ba.isEnabled()) ba.disable(); else ba.enable();
            if (mBtnBt != null) mBtnBt.setActive(isBluetoothOn());
        }
    }

    public boolean isLocationOn() {
        return Settings.Secure.getInt(mCtx.getContentResolver(),
                Settings.Secure.LOCATION_MODE, Settings.Secure.LOCATION_MODE_OFF)
                != Settings.Secure.LOCATION_MODE_OFF;
    }

    public void toggleLocation() {
        boolean next = !isLocationOn();
        try {
            Settings.Secure.putInt(mCtx.getContentResolver(), Settings.Secure.LOCATION_MODE,
                    next ? Settings.Secure.LOCATION_MODE_HIGH_ACCURACY : Settings.Secure.LOCATION_MODE_OFF);
        } catch (Throwable ignored) {}
    }

    private boolean isRotationLocked() {
        return Settings.System.getInt(mCtx.getContentResolver(),
                Settings.System.ACCELEROMETER_ROTATION, 0) == 0;
    }

    private void toggleRotationLock() {
        boolean lockNext = !isRotationLocked();
        Settings.System.putInt(mCtx.getContentResolver(),
                Settings.System.ACCELEROMETER_ROTATION, lockNext ? 0 : 1);
        mHandler.postDelayed(this::refreshAllStates, 60);
    }

    private boolean isDndOn() {
        if (mNotifMgr == null) return false;
        int f = mNotifMgr.getCurrentInterruptionFilter();
        return f != NotificationManager.INTERRUPTION_FILTER_ALL
                && f != NotificationManager.INTERRUPTION_FILTER_UNKNOWN;
    }

    private void toggleDnd() {
        if (mNotifMgr == null) return;
        boolean next = !isDndOn();
        try {
            mNotifMgr.setInterruptionFilter(next
                    ? NotificationManager.INTERRUPTION_FILTER_PRIORITY
                    : NotificationManager.INTERRUPTION_FILTER_ALL);
        } catch (Throwable ignored) {}
        mHandler.postDelayed(this::refreshAllStates, 80);
    }

    private void toggleBatterySaver() {
        if (mPowerMgr == null) return;
        try {
            mPowerMgr.setPowerSaveModeEnabled(!mPowerMgr.isPowerSaveMode());
            mHandler.postDelayed(this::refreshAllStates, 120);
        } catch (Throwable ignored) {}
    }

    private void toggleFlashlight() {
        if (mCamMgr == null || mTorchCameraId == null) return;
        try {
            boolean next = !mTorchOn;
            mCamMgr.setTorchMode(mTorchCameraId, next);
            mTorchOn = next;
            updateFlashlightUi();
        } catch (Throwable ignored) {}
    }

    private void openTimer() {
        Intent i = new Intent(AlarmClock.ACTION_SHOW_TIMERS);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        launchIntent(i, new ComponentName("com.android.deskclock", "com.android.deskclock.DeskClock"));
    }

    private void openCalculator() {
        Intent i = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALCULATOR);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        launchIntent(i, new ComponentName("com.android.calculator2", "com.android.calculator2.Calculator"));
    }

    private void openCamera() {
        Intent i = new Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        launchIntent(i, null);
    }

    private void toggleScreenRecord() {
        try {
            RecordingController rc = Dependency.get(RecordingController.class);
            if (rc != null && rc.isRecording()) {
                rc.stopRecording();
                mRecordingActive = false;
                updateRecordUi();
                return;
            }
            Intent i = new Intent(mCtx, ScreenRecordDialog.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            launchIntent(i, null);
        } catch (Throwable ignored) {}
    }

    private void sendMediaKey(int keyCode) {
        MediaController session = mSession;
        PlaybackState state = session == null ? null : session.getPlaybackState();
        if (state != null) {
            MediaController.TransportControls controls = session.getTransportControls();
            long actions = state.getActions();
            if (keyCode == KeyEvent.KEYCODE_MEDIA_NEXT) {
                if ((actions & PlaybackState.ACTION_SKIP_TO_NEXT) != 0) controls.skipToNext();
            } else if (keyCode == KeyEvent.KEYCODE_MEDIA_PREVIOUS) {
                if ((actions & PlaybackState.ACTION_SKIP_TO_PREVIOUS) != 0) controls.skipToPrevious();
            } else if (state.getState() == PlaybackState.STATE_PLAYING) {
                if ((actions & (PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE)) != 0) controls.pause();
            } else if ((actions & (PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PLAY_PAUSE)) != 0) {
                controls.play();
            }
            return;
        }
        if (mAudioMgr == null) return;
        long now = android.os.SystemClock.uptimeMillis();
        mAudioMgr.dispatchMediaKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0));
        mAudioMgr.dispatchMediaKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0));
    }

    public float getBrightnessProgress() {
        int val = Settings.System.getInt(mCtx.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, 128);
        return Math.max(0f, Math.min(1f, val / 255f));
    }

    public void setBrightnessProgress(float p) {
        int val = Math.max(4, Math.min(255, Math.round(p * 255f)));
        try {
            Settings.System.putInt(mCtx.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE,
                    Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
            Settings.System.putInt(mCtx.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, val);
        } catch (Throwable ignored) {}
    }

    private float getStreamProgress(int stream) {
        if (mAudioMgr == null) return 0.5f;
        int max = Math.max(1, mAudioMgr.getStreamMaxVolume(stream));
        return mAudioMgr.getStreamVolume(stream) / (float) max;
    }

    private void setStreamProgress(int stream, float p) {
        if (mAudioMgr == null) return;
        int max = Math.max(1, mAudioMgr.getStreamMaxVolume(stream));
        int v = Math.max(0, Math.min(max, Math.round(p * max)));
        mAudioMgr.setStreamVolume(stream, v, 0);
    }

    public float getVolumeProgress() { return getStreamProgress(AudioManager.STREAM_MUSIC); }
    public void setVolumeProgress(float p) { setStreamProgress(AudioManager.STREAM_MUSIC, p); }
    public float getRingVolumeProgress() { return getStreamProgress(AudioManager.STREAM_RING); }
    public void setRingVolumeProgress(float p) { setStreamProgress(AudioManager.STREAM_RING, p); }
    public float getAlarmVolumeProgress() { return getStreamProgress(AudioManager.STREAM_ALARM); }
    public void setAlarmVolumeProgress(float p) { setStreamProgress(AudioManager.STREAM_ALARM, p); }
    public int getRingerMode() { return mAudioMgr != null ? mAudioMgr.getRingerMode() : AudioManager.RINGER_MODE_NORMAL; }
    public void setRingerMode(int mode) {
        if (mAudioMgr == null) return;
        try { mAudioMgr.setRingerMode(mode); } catch (Throwable ignored) {}
    }

    public float getGlassTintLevel() { return mGlassEngine.getGlassTintLevel(); }
    public void setGlassTintLevel(float v) {
        float clamped = Math.max(0f, Math.min(1f, v));
        try { Settings.System.putFloat(mCtx.getContentResolver(), "ios_liquid_glass_tint", clamped); Settings.System.putFloat(mCtx.getContentResolver(), LumaGlassConfig.KEY_TINT, clamped * 0.45f); }
        catch (Throwable ignored) {}
        mGlassEngine.refreshTintSetting();
        invalidateGlassHierarchy();
    }

    public String getWifiSubtitle() {
        if (mWifiMgr == null || !mWifiMgr.isWifiEnabled()) return "Off";
        try {
            WifiInfo wi = mWifiMgr.getConnectionInfo();
            if (wi != null && wi.getNetworkId() != -1 && wi.getSSID() != null) {
                String ssid = wi.getSSID().replace("\"", "");
                if (!"<unknown ssid>".equals(ssid)) return ssid;
            }
        } catch (Throwable ignored) {}
        return "Not Connected";
    }

    public boolean isHotspotOn() {
        HotspotController hotspot = Dependency.get(HotspotController.class);
        return hotspot != null && hotspot.isHotspotEnabled();
    }

    public void toggleHotspot() {
        HotspotController hotspot = Dependency.get(HotspotController.class);
        if (hotspot == null || !hotspot.isHotspotSupported()) {
            launchSettings(Settings.ACTION_WIRELESS_SETTINGS);
        } else if (!hotspot.isHotspotTransient()) {
            hotspot.setHotspotEnabled(!hotspot.isHotspotEnabled());
        }
    }

    public boolean isVpnActive() {
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager)
                    mCtx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null) {
                android.net.Network active = cm.getActiveNetwork();
                android.net.NetworkCapabilities nc = active != null ? cm.getNetworkCapabilities(active) : null;
                return nc != null && nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN);
            }
        } catch (Throwable ignored) {}
        return false;
    }

    public boolean isAutoBrightnessOn() {
        return Settings.System.getInt(mCtx.getContentResolver(),
                Settings.System.SCREEN_BRIGHTNESS_MODE, 0) == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC;
    }

    public void toggleAutoBrightness() {
        boolean next = !isAutoBrightnessOn();
        Settings.System.putInt(mCtx.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE,
                next ? Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
                     : Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
    }

    public boolean isDarkModeOn() {
        int ui = mCtx.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return ui == Configuration.UI_MODE_NIGHT_YES;
    }

    public void toggleDarkMode() {
        try {
            android.app.UiModeManager um = (android.app.UiModeManager)
                    mCtx.getSystemService(Context.UI_MODE_SERVICE);
            if (um != null) {
                um.setNightMode(isDarkModeOn()
                        ? android.app.UiModeManager.MODE_NIGHT_NO
                        : android.app.UiModeManager.MODE_NIGHT_YES);
            }
        } catch (Throwable ignored) {}
    }

    public boolean isNightShiftOn() {
        return Settings.Secure.getInt(mCtx.getContentResolver(), "night_display_activated", 0) != 0;
    }

    public void toggleNightShift() {
        Settings.Secure.putInt(mCtx.getContentResolver(), "night_display_activated",
                isNightShiftOn() ? 0 : 1);
    }

    public Bitmap getMediaArt() {
        if (mMediaMgr == null) return null;
        try {
            List<MediaController> list = mMediaMgr.getActiveSessions(null);
            if (list != null) {
                for (MediaController mc : list) {
                    MediaMetadata mm = mc.getMetadata();
                    if (mm != null) {
                        Bitmap b = mm.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
                        if (b == null) b = mm.getBitmap(MediaMetadata.METADATA_KEY_ART);
                        if (b != null) return b;
                    }
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }

    public String getMediaTitle() {
        return mMediaTitleTv != null && mMediaTitleTv.getText() != null
                ? mMediaTitleTv.getText().toString() : (isIndonesian() ? "Tidak Diputar" : "Not Playing");
    }

    public String getMediaArtist() {
        return mMediaSubtitleTv != null && mMediaSubtitleTv.getVisibility() == VISIBLE
                && mMediaSubtitleTv.getText() != null ? mMediaSubtitleTv.getText().toString() : "";
    }

    public boolean isMediaPlaying() {
        if (mMediaMgr == null) return false;
        try {
            List<MediaController> list = mMediaMgr.getActiveSessions(null);
            if (list != null) {
                for (MediaController mc : list) {
                    PlaybackState ps = mc.getPlaybackState();
                    if (ps != null && ps.getState() == PlaybackState.STATE_PLAYING) return true;
                }
            }
        } catch (Throwable ignored) {}
        return false;
    }

    public void sendMediaPrev() { sendMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS); }
    public void sendMediaNext() { sendMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT); }
    public void sendMediaPlayPause() { sendMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE); }
    public void openWifiSettings() { launchSettings(Settings.ACTION_WIFI_SETTINGS); }
    public void openBluetoothSettings() { launchSettings(Settings.ACTION_BLUETOOTH_SETTINGS); }
    public void openVpnSettings() { launchSettings(Settings.ACTION_VPN_SETTINGS); }
    public void openLocationSettings() { launchSettings(Settings.ACTION_LOCATION_SOURCE_SETTINGS); }
    public void openMediaOutput() { routes(android.media.MediaRouter.ROUTE_TYPE_LIVE_AUDIO); }

    private android.app.Dialog routeDialog;

    private void routes(int type) {
        boolean cast = type == android.media.MediaRouter.ROUTE_TYPE_REMOTE_DISPLAY;
        String settings = cast ? Settings.ACTION_CAST_SETTINGS : Settings.ACTION_BLUETOOTH_SETTINGS;
        if (mCtx.getSystemService(android.app.KeyguardManager.class).isDeviceLocked()) {
            launchSettings(settings);
            return;
        }
        if (routeDialog != null && routeDialog.isShowing()) return;
        android.app.Dialog dialog = routeDialog = com.android.internal.app.MediaRouteDialogPresenter.createDialog(
                mCtx, type, v -> {
                    if (routeDialog != null) routeDialog.dismiss();
                    launchSettings(settings);
                });
        dialog.getWindow().setType(WindowManager.LayoutParams.TYPE_KEYGUARD_DIALOG);
        SystemUIDialog.registerDismissListener(dialog);
        SystemUIDialog.setWindowOnTop(dialog);
        IosDialogGlass.apply(dialog);
        mCtx.getSystemService(android.app.StatusBarManager.class).collapsePanels();
        dialog.show();
    }
    @Override public void onOverlayVisibilityChanged(boolean visible) {
        if (mModules == null) return;
        mModules.setVisibility(visible ? INVISIBLE : VISIBLE);
        if (!visible && isShown()) refreshAllStates();
        updateGlassRegions();
    }
    @Override public void onOverlayMoved() { updateGlassRegions(); }
    private void launchSettings(String action) {
        Intent i = new Intent(action);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        launchIntent(i, null);
    }

    private void launchIntent(Intent intent, ComponentName fallback) {
        try {
            ActivityStarter starter = Dependency.get(ActivityStarter.class);
            if (starter != null) {
                starter.postStartActivityDismissingKeyguard(intent, 0);
                return;
            }
        } catch (Throwable ignored) {}
        try {
            mCtx.startActivity(intent);
        } catch (Throwable e) {
            if (fallback != null) {
                try {
                    Intent fb = new Intent(Intent.ACTION_MAIN).setComponent(fallback)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    mCtx.startActivity(fb);
                } catch (Throwable ignored) {}
            }
        }
    }

    private int getStatusBarHeight() {
        int id = mCtx.getResources().getIdentifier("status_bar_height", "dimen", "android");
        return id > 0 ? mCtx.getResources().getDimensionPixelSize(id) : dp(28);
    }

    private int dp(float v) { return Math.round(v * mDensity); }

    private class GlassCircleBtn extends FrameLayout {
        private final IosLiquidGlassDrawable mBg;
        private final ImageView mIcon;
        private TextView caption;
        private final int mGlyphId;
        private final float mGlyphRatio;
        private final int mActiveBg, mActiveGlyph, mInactiveBg, mInactiveGlyph;
        private boolean mActive = false;
        private android.animation.ValueAnimator mColor;
        private float mAmount;

        GlassCircleBtn(Context ctx, int iconRes, String desc,
                       int activeBg, int activeGlyph, int inactiveBg, int inactiveGlyph,
                       Runnable onClick, Runnable onLongClick) {
            this(ctx, iconRes, desc, activeBg, activeGlyph, inactiveBg, inactiveGlyph, onClick, onLongClick, 0);
        }

        GlassCircleBtn(Context ctx, int iconRes, String desc,
                       int activeBg, int activeGlyph, int inactiveBg, int inactiveGlyph,
                       Runnable onClick, Runnable onLongClick, int glyphId) {
            super(ctx);
            mActiveBg = activeBg;
            mActiveGlyph = activeGlyph;
            mInactiveBg = inactiveBg;
            mInactiveGlyph = inactiveGlyph;
            mCurInactiveGlyph = inactiveGlyph;
            mGlyphId = glyphId;

            mBg = new IosLiquidGlassDrawable(ctx, IosLiquidGlassDrawable.MODE_LIVE_SCREEN,
                    40f, true, inactiveBg);
            mBg.attachHost(this);
            if (inactiveBg == INNER_CIRCLE_OFF) mBg.setTintColor(inactiveBg, true);
            setBackground(mBg);
            mGlassViews.add(this);

            if (glyphId == IosGlassTheme.IC_PLUS || glyphId == IosGlassTheme.IC_SETTINGS) {
                int inset = dp(4);
                setBackground(new android.graphics.drawable.InsetDrawable(mBg, inset));
                setPadding(0, 0, 0, 0);
            }
            mGlyphRatio = glyphId == IosGlassTheme.IC_SHARE ? 0.44f
                    : iconRes == R.drawable.ic_ios_cc_flashlight ? 0.49f
                    : iconRes == R.drawable.ic_ios_cc_wifi || iconRes == R.drawable.ic_ios_cc_airplane
                    || iconRes == R.drawable.ic_ios_cc_bluetooth || iconRes == R.drawable.ic_ios_cc_cellular
                    ? 0.48f : glyphId == IosGlassTheme.IC_PLUS || glyphId == IosGlassTheme.IC_SETTINGS
                    ? 0.59f : iconRes == R.drawable.ic_ios_cc_screen_record ? 0.63f : 0.53f;
            mIcon = new ImageView(ctx);
            if (iconRes != 0) {
                mIcon.setImageResource(iconRes);
                mIcon.setImageTintList(ColorStateList.valueOf(inactiveGlyph));
            } else {
                mIcon.setImageDrawable(new IosGlassTheme.GlyphDrawable(glyphId, inactiveGlyph));
            }
            mIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            addView(mIcon, new LayoutParams(dp(24), dp(24), Gravity.CENTER));

            setLightMode(isLightUi());
            setClickable(true);
            setFocusable(true);
            setContentDescription(desc);
            setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                if (onClick != null) onClick.run();
            });
            if (onLongClick != null) {
                setOnLongClickListener(v -> {
                    v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                    onLongClick.run();
                    return true;
                });
            }
            attachGlassPress(this, mBg);
        }

        @Override
        protected void onMeasure(int widthSpec, int heightSpec) {
            int side = Math.min(MeasureSpec.getSize(widthSpec), MeasureSpec.getSize(heightSpec));
            LayoutParams lp = (LayoutParams) mIcon.getLayoutParams();
            lp.width = lp.height = Math.max(dp(18), Math.round(side * mGlyphRatio));
            super.onMeasure(widthSpec, heightSpec);
        }

        private int mCurInactiveGlyph;
        void setLightMode(boolean light) {
            int want = light ? 0xE61C1C1E : mInactiveGlyph;
            if (mCurInactiveGlyph == want) return;
            mCurInactiveGlyph = want;
            if (!mActive) {
                if (mGlyphId != 0) mIcon.setImageDrawable(new IosGlassTheme.GlyphDrawable(mGlyphId, want));
                else mIcon.setImageTintList(ColorStateList.valueOf(want));
            }
        }

        void setActive(boolean active) {
            if (mActive == active) return;
            mActive = active;
            if (caption != null) caption.setTextColor(active || isLightUi() ? Color.BLACK : Color.WHITE);
            setSelected(active);
            if (mColor != null) mColor.cancel();
            mColor = android.animation.ValueAnimator.ofFloat(mAmount, active ? 1f : 0f);
            mColor.setDuration(isShown() ? STATE_MS : 0);
            mColor.addUpdateListener(v -> {
                mAmount = (Float) v.getAnimatedValue();
                mBg.setTintColor(com.android.internal.graphics.ColorUtils.blendARGB(
                        mInactiveBg, mActiveBg, mAmount), mAmount > 0f || mInactiveBg == INNER_CIRCLE_OFF);
                int c = com.android.internal.graphics.ColorUtils.blendARGB(
                        mCurInactiveGlyph, mActiveGlyph, mAmount);
                if (mGlyphId != 0) {
                    mIcon.setImageDrawable(new IosGlassTheme.GlyphDrawable(mGlyphId, c));
                } else {
                    mIcon.setImageTintList(ColorStateList.valueOf(c));
                }
            });
            mColor.start();
        }
    }
}

