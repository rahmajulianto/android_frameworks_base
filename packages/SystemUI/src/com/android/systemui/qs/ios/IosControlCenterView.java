package com.android.systemui.qs.ios;

import android.app.ActivityManager;
import android.app.NotificationManager;
import android.bluetooth.BluetoothAdapter;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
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
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.android.systemui.Dependency;
import com.android.systemui.R;
import com.android.systemui.plugins.ActivityStarter;
import com.android.systemui.screenrecord.RecordingController;
import com.android.systemui.screenrecord.ScreenRecordDialog;
import com.android.systemui.statusbar.CommandQueue;
import com.android.systemui.statusbar.IosBatteryDrawable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Authentic iOS 27 Liquid Glass Control Center supporting BOTH:
 *  - Portrait (Ref #2): 4-column modular grid, left carrier+signal+Wi-Fi, right battery+rot-lock
 *  - Landscape (Ref 4bdba569 + Riset Desain iOS 27): multi-column horizontal reflow with top +/-power,
 *    Connectivity 2x2 + mini sub-cluster, Media card, vertical Brightness & Volume sliders,
 *    stacked Orientation Lock & DND capsules, and bottom circular utility row.
 */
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

    private static final int[] SIGNAL_RES = {
        R.drawable.ic_ios_signal_0, R.drawable.ic_ios_signal_1,
        R.drawable.ic_ios_signal_2, R.drawable.ic_ios_signal_3,
        R.drawable.ic_ios_signal_4
    };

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
    private int mSignalLevel = 4;
    private boolean mReceiverRegistered = false;
    private boolean mRecordingActive = false;
    private float mBackdropBlurAlpha = 1f;
    private int mBuiltOrientation = Configuration.ORIENTATION_UNDEFINED;

    // Header widgets
    private LinearLayout mActiveAppRow;
    private TextView mActiveAppTv;
    private ImageView mHeaderRotLockIv;
    private ImageView mSim1SignalIv, mSim2SignalIv, mHeaderWifiIv;
    private TextView mSim1BadgeTv, mSim1CarrierTv, mSim2BadgeTv, mSim2CarrierTv;
    private LinearLayout mSim2Row;
    private TextView mBatteryPctTv;
    private ImageView mStatusBatteryIv;
    private IosBatteryDrawable mHeaderBatteryDrawable;

    // Grid controls (Portrait + Landscape shared references; unused in one orientation remain null)
    private GlassCircleBtn mBtnAirplane, mBtnCell, mBtnWifi, mBtnBt, mBtnHotspot;
    private GlassCircleBtn mBtnRotate, mBtnMirror;
    private GlassCircleBtn mBtnFlash, mBtnTimer, mBtnCalc, mBtnCamera;
    private GlassCircleBtn mBtnRecord, mBtnHearing;
    private GlassCircleBtn mBtnDarkMode, mBtnRinger, mBtnBatSaver, mBtnLandData;
    private GlassCircleBtn mBtnLandAirplane2, mBtnLandHotspot;

    // DisplayCutout + system bar safe insets (portrait & landscape)
    private int mInsetLeft = 0, mInsetTop = 0, mInsetRight = 0, mInsetBottom = 0;

    // Landscape Wi-Fi & Screen Mirroring horizontal capsules
    private IosLiquidGlassDrawable mWifiPillBg, mMirrorPillBg;
    private GradientDrawable mWifiPillBadgeBg, mMirrorPillBadgeBg;
    private ImageView mWifiPillGlyphIv, mMirrorPillGlyphIv;
    private TextView mWifiPillTitleTv, mWifiPillSubTv, mMirrorPillTitleTv, mMirrorPillSubTv;

    // Landscape Orientation Lock capsule
    private IosLiquidGlassDrawable mRotPillBg;
    private GradientDrawable mRotPillBadgeBg;
    private ImageView mRotPillGlyphIv;
    private TextView mRotPillTitleTv, mRotPillSubTv;

    // Media card widgets
    private TextView mMediaTitleTv, mMediaSubtitleTv;
    private ImageView mMediaPlayIv, mMediaPrevIv, mMediaNextIv, mMediaArtIv, mMediaOutIv;
    private View mMediaArtWrap, mMediaOutBtn;
    private boolean mMediaLandscapeStyle;
    private ImageView mLandPlusIv, mLandPowerIv;
    private TextView mActiveAppChevTv;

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

    public void prepareForOpen() {
        int curOri = mCtx.getResources().getConfiguration().orientation;
        if (curOri != mBuiltOrientation) buildUi();
        mReachedOpen = false;
        mGlassEngine.onReady(() -> { refreshAllStates(); invalidateGlassHierarchy(); });
        invalidateGlassHierarchy();
        if (mMediaMgr != null) {
            try { mMediaMgr.addOnActiveSessionsChangedListener(mSessions, null, mHandler); }
            catch (SecurityException ignored) {}
        }
    }

    public void finishReveal() {
        mOverlays.reset();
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

    public void setReveal(float fraction) {
        float p = Math.max(0f, Math.min(1f, fraction));
        if (p >= 1f) mReachedOpen = true;
        float t = p * p * (3f - 2f * p);
        mBackdropBlurAlpha = p;
        com.android.systemui.statusbar.NotificationShadeDepthController.get(mCtx)
                .setControlCenterExpansion(this, p);
        float motion = android.animation.ValueAnimator.areAnimatorsEnabled() ? 1f : 0f;
        if (mModules != null) {
            for (int i = 0; i < mModules.getChildCount(); i++) {
                View row = mModules.getChildAt(i);
                float lag = i * 0.020f * motion;
                float a = Math.max(0f, (t - lag) / (1f - lag));
                row.setAlpha(a);
                float scale = 1f - 0.16f * (1f - a) * motion;
                row.setScaleX(scale);
                row.setScaleY(scale);
                float shift = mReachedOpen ? -0.14f : 0.34f * a - 0.06f;
                row.setTranslationY(getHeight() * motion * (1f - a) * shift);
            }
        }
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
        mGlassEngine.drawBackdrop(canvas, w, h, mBackdropBlurAlpha);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (!mReceiverRegistered) {
            IntentFilter f = new IntentFilter();
            f.addAction(Intent.ACTION_BATTERY_CHANGED);
            f.addAction(WifiManager.WIFI_STATE_CHANGED_ACTION);
            f.addAction(WifiManager.NETWORK_STATE_CHANGED_ACTION);
            f.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
            f.addAction(Intent.ACTION_AIRPLANE_MODE_CHANGED);
            f.addAction(AudioManager.RINGER_MODE_CHANGED_ACTION);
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
                    Settings.System.SCREEN_BRIGHTNESS}) {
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
        com.android.systemui.statusbar.NotificationShadeDepthController.get(mCtx).clearBlur(this);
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
        mActiveAppRow = null; mActiveAppTv = null; mHeaderRotLockIv = null;
        mSim1SignalIv = null; mSim2SignalIv = null; mHeaderWifiIv = null;
        mSim1BadgeTv = null; mSim1CarrierTv = null; mSim2BadgeTv = null; mSim2CarrierTv = null;
        mSim2Row = null; mBatteryPctTv = null; mStatusBatteryIv = null; mHeaderBatteryDrawable = null;
        mBtnAirplane = mBtnCell = mBtnWifi = mBtnBt = mBtnHotspot = null;
        mBtnRotate = mBtnMirror = null;
        mBtnFlash = mBtnTimer = mBtnCalc = mBtnCamera = null;
        mBtnRecord = mBtnHearing = null;
        mBtnDarkMode = mBtnRinger = mBtnBatSaver = mBtnLandData = null;
        mBtnLandAirplane2 = mBtnLandHotspot = null;
        mWifiPillBg = null; mWifiPillBadgeBg = null; mWifiPillGlyphIv = null;
        mWifiPillTitleTv = mWifiPillSubTv = null;
        mMirrorPillBg = null; mMirrorPillBadgeBg = null; mMirrorPillGlyphIv = null;
        mMirrorPillTitleTv = mMirrorPillSubTv = null;
        mRotPillBg = null; mRotPillBadgeBg = null; mRotPillGlyphIv = null;
        mRotPillTitleTv = mRotPillSubTv = null;
        mMediaTitleTv = mMediaSubtitleTv = null;
        mMediaPlayIv = mMediaPrevIv = mMediaNextIv = mMediaArtIv = mMediaOutIv = null;
        mMediaArtWrap = mMediaOutBtn = null;
        mMediaLandscapeStyle = false;
        mLandPlusIv = mLandPowerIv = null; mActiveAppChevTv = null;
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
        removeAllViews();
        resetWidgetRefs();
        syncCutoutFallback();
        setClickable(true);
        setFocusable(true);
        setClipChildren(false);
        setClipToPadding(false);

        mBuiltOrientation = mCtx.getResources().getConfiguration().orientation;
        if (mBuiltOrientation == Configuration.ORIENTATION_LANDSCAPE) {
            buildLandscapeUi();
        } else {
            buildPortraitUi();
        }
        addView(mOverlays, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
    }

    // =========================================================================
    // PORTRAIT CONTROL CENTER (Matches Ref #2)
    // =========================================================================
    private void buildPortraitUi() {
        DisplayMetrics dm = mCtx.getResources().getDisplayMetrics();
        int screenW = Math.min(dm.widthPixels, dm.heightPixels);
        int statusBarH = getStatusBarHeight();

        int sidePad = Math.max(dp(22), Math.round(screenW * 0.088f));
        int gap = Math.max(dp(13), Math.round(screenW * 0.038f));
        int usableW = screenW - sidePad * 2;
        int cell = (usableW - gap * 3) / 4;
        int box2x2 = cell * 2 + gap;

        LinearLayout root = mModules = new LinearLayout(mCtx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setClipChildren(false);
        root.setClipToPadding(false);
        root.setPadding(Math.max(sidePad, mInsetLeft + dp(12)), Math.max(Math.max(statusBarH, mInsetTop) + dp(10), Math.round(screenW * 0.12f)), Math.max(sidePad, mInsetRight + dp(12)), Math.max(dp(16), mInsetBottom + dp(8)));

        // 1. Top-center Active Foreground App Indicator (Ref #2)
        mActiveAppRow = new LinearLayout(mCtx);
        mActiveAppRow.setOrientation(LinearLayout.HORIZONTAL);
        mActiveAppRow.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams appRowLp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(24));
        appRowLp.bottomMargin = dp(16);

        FrameLayout locBadge = new FrameLayout(mCtx);
        GradientDrawable lbBg = new GradientDrawable();
        lbBg.setShape(GradientDrawable.OVAL);
        lbBg.setColor(COLOR_IOS_BLUE);
        locBadge.setBackground(lbBg);
        ImageView locArrow = new ImageView(mCtx);
        locArrow.setImageResource(R.drawable.ic_ios_cc_loc_arrow);
        locArrow.setImageTintList(ColorStateList.valueOf(Color.WHITE));
        locBadge.addView(locArrow, new FrameLayout.LayoutParams(dp(11), dp(11), Gravity.CENTER));
        LinearLayout.LayoutParams lbLp = new LinearLayout.LayoutParams(dp(18), dp(18));
        lbLp.rightMargin = dp(7);
        mActiveAppRow.addView(locBadge, lbLp);

        mActiveAppTv = new TextView(mCtx);
        mActiveAppTv.setTextColor(0xF0FFFFFF);
        mActiveAppTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        mActiveAppTv.setTypeface(mSfRegular);
        mActiveAppRow.addView(mActiveAppTv);

        TextView chev = mActiveAppChevTv = new TextView(mCtx);
        chev.setText("  ›");
        chev.setTextColor(0x88FFFFFF);
        chev.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        mActiveAppRow.addView(chev);
        mActiveAppRow.setVisibility(INVISIBLE);
        root.addView(mActiveAppRow, appRowLp);

        // 2. Status Header Row: LEFT = [signal] Carrier [wifi], RIGHT = 78% [battery] + rot-lock below
        LinearLayout statusCluster = new LinearLayout(mCtx);
        statusCluster.setOrientation(LinearLayout.HORIZONTAL);
        statusCluster.setGravity(Gravity.TOP);
        LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        scLp.bottomMargin = dp(24);

        LinearLayout simCol = new LinearLayout(mCtx);
        simCol.setOrientation(LinearLayout.VERTICAL);

        LinearLayout sim1Row = new LinearLayout(mCtx);
        sim1Row.setOrientation(LinearLayout.HORIZONTAL);
        sim1Row.setGravity(Gravity.CENTER_VERTICAL);
        sim1Row.setMinimumHeight(dp(20));

        mSim1SignalIv = makeSignalIconView();
        sim1Row.addView(mSim1SignalIv);

        mSim1BadgeTv = makeSimBadge("1");
        mSim1BadgeTv.setVisibility(GONE);
        sim1Row.addView(mSim1BadgeTv);

        mSim1CarrierTv = new TextView(mCtx);
        mSim1CarrierTv.setTextColor(0xF5FFFFFF);
        mSim1CarrierTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        mSim1CarrierTv.setTypeface(mSfMedium);
        mSim1CarrierTv.setSingleLine(true);
        mSim1CarrierTv.setEllipsize(TextUtils.TruncateAt.END);
        sim1Row.addView(mSim1CarrierTv);

        mHeaderWifiIv = new ImageView(mCtx);
        mHeaderWifiIv.setImageResource(R.drawable.ic_ios_cc_wifi);
        mHeaderWifiIv.setImageTintList(ColorStateList.valueOf(0xF5FFFFFF));
        mHeaderWifiIv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams wfLp = new LinearLayout.LayoutParams(dp(15), dp(15));
        wfLp.leftMargin = dp(6);
        sim1Row.addView(mHeaderWifiIv, wfLp);
        simCol.addView(sim1Row);

        mSim2Row = new LinearLayout(mCtx);
        mSim2Row.setOrientation(LinearLayout.HORIZONTAL);
        mSim2Row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams s2rLp = new LinearLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        s2rLp.topMargin = dp(3);

        mSim2SignalIv = makeSignalIconView();
        mSim2Row.addView(mSim2SignalIv);
        mSim2BadgeTv = makeSimBadge("2");
        mSim2Row.addView(mSim2BadgeTv);
        mSim2CarrierTv = new TextView(mCtx);
        mSim2CarrierTv.setTextColor(0xEBFFFFFF);
        mSim2CarrierTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        mSim2CarrierTv.setTypeface(mSfMedium);
        mSim2CarrierTv.setSingleLine(true);
        mSim2Row.addView(mSim2CarrierTv);
        mSim2Row.setVisibility(GONE);
        simCol.addView(mSim2Row, s2rLp);

        statusCluster.addView(simCol, new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

        // Right column: Battery % + Outlined horizontal battery, Rotation Lock below
        LinearLayout rightCol = new LinearLayout(mCtx);
        rightCol.setOrientation(LinearLayout.VERTICAL);
        rightCol.setGravity(Gravity.END);

        LinearLayout batRow = new LinearLayout(mCtx);
        batRow.setOrientation(LinearLayout.HORIZONTAL);
        batRow.setGravity(Gravity.CENTER_VERTICAL);

        mBatteryPctTv = new TextView(mCtx);
        mBatteryPctTv.setTextColor(0xF5FFFFFF);
        mBatteryPctTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        mBatteryPctTv.setTypeface(mSfMedium);
        mBatteryPctTv.setSingleLine(true);
        mBatteryPctTv.setText("100%");
        LinearLayout.LayoutParams bpLp = new LinearLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        bpLp.rightMargin = dp(5);
        batRow.addView(mBatteryPctTv, bpLp);

        mHeaderBatteryDrawable = new IosBatteryDrawable(mCtx);
        mHeaderBatteryDrawable.setShowPercent(false);
        mHeaderBatteryDrawable.setColors(Color.WHITE, 0x55FFFFFF, Color.WHITE);
        mStatusBatteryIv = new ImageView(mCtx);
        mStatusBatteryIv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        mStatusBatteryIv.setImageDrawable(mHeaderBatteryDrawable);
        batRow.addView(mStatusBatteryIv, new LinearLayout.LayoutParams(dp(28), dp(14)));
        rightCol.addView(batRow, new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));

        mHeaderRotLockIv = new ImageView(mCtx);
        mHeaderRotLockIv.setImageResource(R.drawable.ic_ios_cc_rotation_lock);
        mHeaderRotLockIv.setImageTintList(ColorStateList.valueOf(0xEBFFFFFF));
        LinearLayout.LayoutParams rlIndLp = new LinearLayout.LayoutParams(dp(14), dp(14));
        rlIndLp.topMargin = dp(4);
        mHeaderRotLockIv.setVisibility(INVISIBLE);
        rightCol.addView(mHeaderRotLockIv, rlIndLp);

        statusCluster.addView(rightCol, new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
        root.addView(statusCluster, scLp);

        // 3. ROW 1-2: [ Connectivity 2x2 ] [ Media Player 2x2 ]
        LinearLayout row12 = new LinearLayout(mCtx);
        row12.setOrientation(LinearLayout.HORIZONTAL);
        row12.setClipChildren(false);
        LinearLayout.LayoutParams r12Lp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, box2x2);
        r12Lp.bottomMargin = gap;

        View connCard = buildPortraitConnectivityBox(box2x2);
        LinearLayout.LayoutParams ccLp = new LinearLayout.LayoutParams(box2x2, box2x2);
        ccLp.rightMargin = gap;
        row12.addView(connCard, ccLp);

        View mediaCard = buildMediaBox(box2x2, false);
        row12.addView(mediaCard, new LinearLayout.LayoutParams(box2x2, box2x2));
        root.addView(row12, r12Lp);

        // 4. ROW 3-4: Left=[ [Rotate, Cast] / [Fokus] ] | Right=[ Brightness, Volume ]
        LinearLayout row34 = new LinearLayout(mCtx);
        row34.setOrientation(LinearLayout.HORIZONTAL);
        row34.setClipChildren(false);
        LinearLayout.LayoutParams r34Lp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, box2x2);
        r34Lp.bottomMargin = gap;

        LinearLayout left34 = new LinearLayout(mCtx);
        left34.setOrientation(LinearLayout.VERTICAL);
        left34.setClipChildren(false);
        LinearLayout.LayoutParams l34Lp = new LinearLayout.LayoutParams(box2x2, box2x2);
        l34Lp.rightMargin = gap;

        LinearLayout row3Left = new LinearLayout(mCtx);
        row3Left.setOrientation(LinearLayout.HORIZONTAL);
        row3Left.setClipChildren(false);
        LinearLayout.LayoutParams r3lLp = new LinearLayout.LayoutParams(box2x2, cell);
        r3lLp.bottomMargin = gap;

        mBtnRotate = new GlassCircleBtn(mCtx, R.drawable.ic_ios_cc_rotation_lock, "Rotation Lock",
                COLOR_IOS_WHITE, COLOR_IOS_RED, GLASS_TINT_CIRCLE, Color.WHITE,
                this::toggleRotationLock, null);
        LinearLayout.LayoutParams rotLp = new LinearLayout.LayoutParams(cell, cell);
        rotLp.rightMargin = gap;
        row3Left.addView(mBtnRotate, rotLp);

        mBtnMirror = new GlassCircleBtn(mCtx, R.drawable.ic_ios_cc_mirroring, "Screen Mirroring",
                COLOR_IOS_WHITE, COLOR_IOS_BLUE, GLASS_TINT_CIRCLE, Color.WHITE,
                () -> launchSettings(Settings.ACTION_CAST_SETTINGS), null);
        row3Left.addView(mBtnMirror, new LinearLayout.LayoutParams(cell, cell));
        left34.addView(row3Left, r3lLp);

        View focusCapsule = buildFocusCapsule(box2x2, cell, false);
        left34.addView(focusCapsule, new LinearLayout.LayoutParams(box2x2, cell));
        row34.addView(left34, l34Lp);

        LinearLayout right34 = new LinearLayout(mCtx);
        right34.setOrientation(LinearLayout.HORIZONTAL);
        right34.setClipChildren(false);

        mBrightSlider = new IosVerticalSlider(mCtx, R.drawable.ic_ios_cc_brightness);
        mBrightSlider.setContentDescription("Brightness");
        mBrightSlider.setIconColors(0xFFF5B400, 0xF0FFFFFF);
        mBrightSlider.setOnChangeListener(new IosVerticalSlider.OnChangeListener() {
            @Override public void onProgressChanged(float p, boolean fromUser) {
                if (fromUser) setBrightnessProgress(p);
            }
            @Override public void onLongPress() { mOverlays.showBrightnessOverlay(); }
        });
        mGlassViews.add(mBrightSlider);
        LinearLayout.LayoutParams bsLp = new LinearLayout.LayoutParams(cell, box2x2);
        bsLp.rightMargin = gap;
        right34.addView(mBrightSlider, bsLp);

        mVolSlider = new IosVerticalSlider(mCtx, R.drawable.ic_ios_cc_volume);
        mVolSlider.setContentDescription("Volume");
        mVolSlider.setIconColors(0xFF1C1C1E, 0xF0FFFFFF);
        mVolSlider.setOnChangeListener(new IosVerticalSlider.OnChangeListener() {
            @Override public void onProgressChanged(float p, boolean fromUser) {
                if (fromUser) setVolumeProgress(p);
            }
            @Override public void onLongPress() { mOverlays.showVolumeOverlay(); }
        });
        mGlassViews.add(mVolSlider);
        right34.addView(mVolSlider, new LinearLayout.LayoutParams(cell, box2x2));
        row34.addView(right34, new LinearLayout.LayoutParams(box2x2, box2x2));
        root.addView(row34, r34Lp);

        // 5. ROW 5: 4 Circular Utility Controls
        LinearLayout row5 = new LinearLayout(mCtx);
        row5.setOrientation(LinearLayout.HORIZONTAL);
        row5.setClipChildren(false);
        LinearLayout.LayoutParams r5Lp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, cell);
        r5Lp.bottomMargin = gap;

        mBtnFlash = new GlassCircleBtn(mCtx, R.drawable.ic_ios_cc_flashlight, "Flashlight",
                COLOR_IOS_WHITE, COLOR_IOS_BLUE, GLASS_TINT_CIRCLE, Color.WHITE,
                this::toggleFlashlight, null);
        mBtnTimer = new GlassCircleBtn(mCtx, R.drawable.ic_ios_cc_timer, "Timer",
                COLOR_IOS_WHITE, COLOR_IOS_ORANGE, GLASS_TINT_CIRCLE, Color.WHITE,
                this::openTimer, null);
        mBtnCalc = new GlassCircleBtn(mCtx, R.drawable.ic_ios_cc_calculator, "Calculator",
                COLOR_IOS_WHITE, 0xFF1C1C1E, GLASS_TINT_CIRCLE, Color.WHITE,
                this::openCalculator, null);
        mBtnCamera = new GlassCircleBtn(mCtx, R.drawable.ic_ios_cc_camera, "Camera",
                COLOR_IOS_WHITE, 0xFF1C1C1E, GLASS_TINT_CIRCLE, Color.WHITE,
                this::openCamera, null);

        addRowCircle(row5, mBtnFlash, cell, gap, true);
        addRowCircle(row5, mBtnTimer, cell, gap, true);
        addRowCircle(row5, mBtnCalc, cell, gap, true);
        addRowCircle(row5, mBtnCamera, cell, gap, false);
        root.addView(row5, r5Lp);

        // 6. ROW 6: 2 Circular Utility Controls on Left
        LinearLayout row6 = new LinearLayout(mCtx);
        row6.setOrientation(LinearLayout.HORIZONTAL);
        row6.setClipChildren(false);

        mBtnRecord = new GlassCircleBtn(mCtx, R.drawable.ic_ios_cc_screen_record, "Screen Record",
                COLOR_IOS_WHITE, COLOR_IOS_RED, GLASS_TINT_CIRCLE, Color.WHITE,
                this::toggleScreenRecord, null);
        mBtnHearing = new GlassCircleBtn(mCtx, R.drawable.ic_ios_cc_hearing, "Accessibility",
                COLOR_IOS_WHITE, COLOR_IOS_BLUE, GLASS_TINT_CIRCLE, Color.WHITE,
                () -> launchSettings(Settings.ACTION_ACCESSIBILITY_SETTINGS),
                () -> mOverlays.showGlassTintOverlay());

        addRowCircle(row6, mBtnRecord, cell, gap, true);
        addRowCircle(row6, mBtnHearing, cell, gap, false);
        root.addView(row6, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, cell));

        addView(root, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
    }

    // =========================================================================
    // LANDSCAPE CONTROL CENTER (Matches Ref 4bdba569 + Riset Desain iOS 27)
    // =========================================================================
    private void buildLandscapeUi() {
        DisplayMetrics dm = new DisplayMetrics();
        WindowManager wm = (WindowManager) mCtx.getSystemService(Context.WINDOW_SERVICE);
        if (wm != null && wm.getDefaultDisplay() != null) {
            wm.getDefaultDisplay().getRealMetrics(dm);
        } else {
            dm = mCtx.getResources().getDisplayMetrics();
        }
        int screenW = Math.max(dm.widthPixels, dm.heightPixels);
        int screenH = Math.min(dm.widthPixels, dm.heightPixels);

        // Respect physical DisplayCutout notch and side NavigationBar so zero tiles get obscured
        int padL = Math.max(dp(20), mInsetLeft + dp(14));
        int padR = Math.max(dp(20), mInsetRight + dp(14));
        int padT = Math.max(dp(8), mInsetTop + dp(6));
        int padB = Math.max(dp(8), mInsetBottom + dp(6));
        int gap = dp(11);
        int headerH = dp(30);
        int headerGap = dp(10);

        int usableW = Math.max(dp(480), screenW - padL - padR);
        int usableH = Math.max(dp(240), screenH - padT - padB - headerH - headerGap);
        int maxWCell = (usableW - gap * 7) / 8;
        int maxHCell = (usableH - gap * 3) / 4;
        int cell = Math.max(dp(46), Math.min(dp(72), Math.min(maxWCell, maxHCell)));
        int box2x2 = cell * 2 + gap;
        int totalRowW = cell * 8 + gap * 7;

        LinearLayout root = mModules = new LinearLayout(mCtx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setClipChildren(false);
        root.setClipToPadding(false);
        root.setPadding(padL, padT, padR, padB);

        // 1. Single unified header row: [+] [signal] Carrier    ...    [battery] % [power]
        LinearLayout headerRow = new LinearLayout(mCtx);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);

        ImageView plusBtn = mLandPlusIv = new ImageView(mCtx);
        plusBtn.setImageDrawable(new IosGlassTheme.GlyphDrawable(IosGlassTheme.IC_PLUS, 0xF5FFFFFF));
        plusBtn.setPadding(dp(4), dp(4), dp(4), dp(4));
        plusBtn.setContentDescription("Liquid Glass appearance");
        plusBtn.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            mOverlays.showGlassTintOverlay();
        });
        LinearLayout.LayoutParams plusLp = new LinearLayout.LayoutParams(dp(28), dp(28));
        plusLp.rightMargin = dp(10);
        headerRow.addView(plusBtn, plusLp);

        mSim1SignalIv = makeSignalIconView();
        headerRow.addView(mSim1SignalIv);

        mSim1CarrierTv = new TextView(mCtx);
        mSim1CarrierTv.setTextColor(0xF5FFFFFF);
        mSim1CarrierTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        mSim1CarrierTv.setTypeface(mSfMedium);
        mSim1CarrierTv.setSingleLine(true);
        headerRow.addView(mSim1CarrierTv);

        headerRow.addView(new View(mCtx), new LinearLayout.LayoutParams(0, 1, 1f));

        mHeaderBatteryDrawable = new IosBatteryDrawable(mCtx);
        mHeaderBatteryDrawable.setShowPercent(false);
        mHeaderBatteryDrawable.setColors(Color.WHITE, 0x55FFFFFF, Color.WHITE);
        mStatusBatteryIv = new ImageView(mCtx);
        mStatusBatteryIv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        mStatusBatteryIv.setImageDrawable(mHeaderBatteryDrawable);
        LinearLayout.LayoutParams lbBatLp = new LinearLayout.LayoutParams(dp(26), dp(13));
        lbBatLp.rightMargin = dp(6);
        headerRow.addView(mStatusBatteryIv, lbBatLp);

        mBatteryPctTv = new TextView(mCtx);
        mBatteryPctTv.setTextColor(0xF5FFFFFF);
        mBatteryPctTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        mBatteryPctTv.setTypeface(mSfMedium);
        mBatteryPctTv.setText("100%");
        LinearLayout.LayoutParams pctLp = new LinearLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        pctLp.rightMargin = dp(12);
        headerRow.addView(mBatteryPctTv, pctLp);

        ImageView powerBtn = mLandPowerIv = new ImageView(mCtx);
        powerBtn.setImageDrawable(new IosGlassTheme.GlyphDrawable(IosGlassTheme.IC_POWER, 0xF5FFFFFF));
        powerBtn.setPadding(dp(4), dp(4), dp(4), dp(4));
        powerBtn.setContentDescription("Power menu");
        powerBtn.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            openPowerMenu();
        });
        headerRow.addView(powerBtn, new LinearLayout.LayoutParams(dp(28), dp(28)));

        LinearLayout.LayoutParams hrLp = new LinearLayout.LayoutParams(totalRowW, headerH);
        hrLp.bottomMargin = headerGap;
        root.addView(headerRow, hrLp);

        // 2. Main 2x8 Row: [Connectivity 2x2] [Media 2x2] [Brightness 1x2] [Volume 1x2] [Wi-Fi Pill / Airplane + Record]
        LinearLayout mainRow = new LinearLayout(mCtx);
        mainRow.setOrientation(LinearLayout.HORIZONTAL);
        mainRow.setClipChildren(false);
        LinearLayout.LayoutParams mrLp = new LinearLayout.LayoutParams(totalRowW, box2x2);
        mrLp.bottomMargin = gap;

        View connCard = buildLandscapeConnectivityBox(box2x2);
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(box2x2, box2x2);
        cLp.rightMargin = gap;
        mainRow.addView(connCard, cLp);

        View mediaCard = buildMediaBox(box2x2, true);
        LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(box2x2, box2x2);
        mLp.rightMargin = gap;
        mainRow.addView(mediaCard, mLp);

        mBrightSlider = new IosVerticalSlider(mCtx, R.drawable.ic_ios_cc_brightness);
        mBrightSlider.setContentDescription("Brightness");
        mBrightSlider.setIconColors(0xFFF5B400, 0xFFF5B400);
        mBrightSlider.setOnChangeListener(new IosVerticalSlider.OnChangeListener() {
            @Override public void onProgressChanged(float p, boolean fromUser) {
                if (fromUser) setBrightnessProgress(p);
            }
            @Override public void onLongPress() { mOverlays.showBrightnessOverlay(); }
        });
        mGlassViews.add(mBrightSlider);
        LinearLayout.LayoutParams bsLp = new LinearLayout.LayoutParams(cell, box2x2);
        bsLp.rightMargin = gap;
        mainRow.addView(mBrightSlider, bsLp);

        mVolSlider = new IosVerticalSlider(mCtx, R.drawable.ic_ios_cc_volume);
        mVolSlider.setContentDescription("Volume");
        mVolSlider.setIconColors(COLOR_IOS_BLUE, COLOR_IOS_BLUE);
        mVolSlider.setOnChangeListener(new IosVerticalSlider.OnChangeListener() {
            @Override public void onProgressChanged(float p, boolean fromUser) {
                if (fromUser) setVolumeProgress(p);
            }
            @Override public void onLongPress() { mOverlays.showVolumeOverlay(); }
        });
        mGlassViews.add(mVolSlider);
        LinearLayout.LayoutParams vsLp = new LinearLayout.LayoutParams(cell, box2x2);
        vsLp.rightMargin = gap;
        mainRow.addView(mVolSlider, vsLp);

        // Cols 7-8: Wi-Fi capsule on top, [Airplane][Screen Record] circles underneath
        LinearLayout rightCol = new LinearLayout(mCtx);
        rightCol.setOrientation(LinearLayout.VERTICAL);
        rightCol.setClipChildren(false);

        View wifiPill = buildLandscapeWifiCapsule(box2x2, cell);
        LinearLayout.LayoutParams wpLp = new LinearLayout.LayoutParams(box2x2, cell);
        wpLp.bottomMargin = gap;
        rightCol.addView(wifiPill, wpLp);

        LinearLayout rightBotRow = new LinearLayout(mCtx);
        rightBotRow.setOrientation(LinearLayout.HORIZONTAL);
        rightBotRow.setClipChildren(false);

        mBtnLandAirplane2 = new GlassCircleBtn(mCtx, R.drawable.ic_ios_cc_airplane, "Airplane Mode",
                COLOR_IOS_ORANGE, Color.WHITE, GLASS_TINT_CIRCLE, Color.WHITE,
                this::toggleAirplane, () -> mOverlays.showConnectivityOverlay());
        mBtnRecord = new GlassCircleBtn(mCtx, R.drawable.ic_ios_cc_screen_record, "Screen Record",
                COLOR_IOS_RED, Color.WHITE, GLASS_TINT_CIRCLE, Color.WHITE,
                this::toggleScreenRecord, null);
        addRowCircle(rightBotRow, mBtnLandAirplane2, cell, gap, true);
        addRowCircle(rightBotRow, mBtnRecord, cell, gap, false);
        rightCol.addView(rightBotRow, new LinearLayout.LayoutParams(box2x2, cell));

        mainRow.addView(rightCol, new LinearLayout.LayoutParams(box2x2, box2x2));
        root.addView(mainRow, mrLp);

        // 3. Row 3: [Torch][DarkMode][Ringer][Signal] [Screen Mirroring Pill 2x1] [Bluetooth][Hotspot]
        LinearLayout utilRow = new LinearLayout(mCtx);
        utilRow.setOrientation(LinearLayout.HORIZONTAL);
        utilRow.setClipChildren(false);

        mBtnFlash = new GlassCircleBtn(mCtx, R.drawable.ic_ios_cc_flashlight, "Flashlight",
                COLOR_IOS_WHITE, COLOR_IOS_BLUE, GLASS_TINT_CIRCLE, Color.WHITE,
                this::toggleFlashlight, null);
        mBtnDarkMode = new GlassCircleBtn(mCtx, 0, "Dark Mode",
                COLOR_IOS_WHITE, COLOR_IOS_INDIGO, GLASS_TINT_CIRCLE, Color.WHITE,
                this::toggleDarkMode, null, IosGlassTheme.IC_DARK_MODE);
        mBtnRinger = new GlassCircleBtn(mCtx, R.drawable.ic_volume_ringer, "Ringer",
                COLOR_IOS_WHITE, COLOR_IOS_RED, GLASS_TINT_CIRCLE, Color.WHITE,
                this::cycleRingerMode, () -> mOverlays.showVolumeOverlay());
        mBtnLandData = new GlassCircleBtn(mCtx, R.drawable.ic_ios_signal_4, "Mobile Data",
                COLOR_IOS_GREEN, Color.WHITE, GLASS_TINT_CIRCLE, Color.WHITE,
                this::toggleMobileData, () -> mOverlays.showConnectivityOverlay());

        addRowCircle(utilRow, mBtnFlash, cell, gap, true);
        addRowCircle(utilRow, mBtnDarkMode, cell, gap, true);
        addRowCircle(utilRow, mBtnRinger, cell, gap, true);
        addRowCircle(utilRow, mBtnLandData, cell, gap, true);

        View mirrorPill = buildLandscapeMirrorCapsule(box2x2, cell);
        LinearLayout.LayoutParams mpLp = new LinearLayout.LayoutParams(box2x2, cell);
        mpLp.rightMargin = gap;
        utilRow.addView(mirrorPill, mpLp);

        mBtnBt = new GlassCircleBtn(mCtx, R.drawable.ic_ios_cc_bluetooth, "Bluetooth",
                COLOR_IOS_BLUE, Color.WHITE, GLASS_TINT_CIRCLE, Color.WHITE,
                this::toggleBluetooth, () -> mOverlays.showConnectivityOverlay());
        mBtnLandHotspot = new GlassCircleBtn(mCtx, R.drawable.ic_hotspot, "Personal Hotspot",
                COLOR_IOS_GREEN, Color.WHITE, GLASS_TINT_CIRCLE, Color.WHITE,
                this::toggleHotspot, () -> mOverlays.showConnectivityOverlay());
        addRowCircle(utilRow, mBtnBt, cell, gap, true);
        addRowCircle(utilRow, mBtnLandHotspot, cell, gap, false);

        LinearLayout.LayoutParams urLp = new LinearLayout.LayoutParams(totalRowW, cell);
        urLp.bottomMargin = gap;
        root.addView(utilRow, urLp);

        // 4. Row 4: Left-aligned Shield / Rotation Lock circle under Col 1
        LinearLayout row4 = new LinearLayout(mCtx);
        row4.setOrientation(LinearLayout.HORIZONTAL);
        row4.setClipChildren(false);
        mBtnRotate = new GlassCircleBtn(mCtx, 0, "Rotation Lock",
                COLOR_IOS_WHITE, COLOR_IOS_RED, GLASS_TINT_CIRCLE, Color.WHITE,
                this::toggleRotationLock, null, IosGlassTheme.IC_SHIELD);
        addRowCircle(row4, mBtnRotate, cell, gap, false);
        root.addView(row4, new LinearLayout.LayoutParams(totalRowW, cell));

        addView(root, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
    }

    private View buildLandscapeWifiCapsule(int width, int height) {
        LinearLayout pill = new LinearLayout(mCtx);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(dp(8), 0, dp(10), 0);
        pill.setContentDescription("Wi-Fi");
        mWifiPillBg = new IosLiquidGlassDrawable(
                mCtx, IosLiquidGlassDrawable.MODE_LIVE_SCREEN, height / (2f * mDensity), true, GLASS_TINT_CIRCLE);
        mWifiPillBg.attachHost(pill);
        pill.setBackground(mWifiPillBg);
        mGlassViews.add(pill);

        int badgeSz = Math.max(dp(34), height - dp(16));
        FrameLayout badge = new FrameLayout(mCtx);
        mWifiPillBadgeBg = new GradientDrawable();
        mWifiPillBadgeBg.setShape(GradientDrawable.OVAL);
        mWifiPillBadgeBg.setColor(COLOR_IOS_BLUE);
        badge.setBackground(mWifiPillBadgeBg);
        mWifiPillGlyphIv = new ImageView(mCtx);
        mWifiPillGlyphIv.setImageResource(R.drawable.ic_ios_cc_wifi);
        mWifiPillGlyphIv.setImageTintList(ColorStateList.valueOf(Color.WHITE));
        badge.addView(mWifiPillGlyphIv, new FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(badgeSz, badgeSz);
        blp.rightMargin = dp(8);
        pill.addView(badge, blp);

        LinearLayout texts = new LinearLayout(mCtx);
        texts.setOrientation(LinearLayout.VERTICAL);
        mWifiPillTitleTv = new TextView(mCtx);
        mWifiPillTitleTv.setText("Wi-Fi");
        mWifiPillTitleTv.setTextColor(Color.WHITE);
        mWifiPillTitleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        mWifiPillTitleTv.setTypeface(mSfMedium);
        mWifiPillTitleTv.setSingleLine(true);
        texts.addView(mWifiPillTitleTv);

        mWifiPillSubTv = new TextView(mCtx);
        mWifiPillSubTv.setText("Not connected");
        mWifiPillSubTv.setTextColor(0xB8FFFFFF);
        mWifiPillSubTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        mWifiPillSubTv.setTypeface(mSfRegular);
        mWifiPillSubTv.setSingleLine(true);
        mWifiPillSubTv.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(mWifiPillSubTv);
        pill.addView(texts, new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

        pill.setClickable(true);
        pill.setFocusable(true);
        pill.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            toggleWifi();
            mHandler.postDelayed(this::refreshAllStates, 150);
        });
        pill.setOnLongClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            mOverlays.showConnectivityOverlay();
            return true;
        });
        attachGlassPress(pill, mWifiPillBg);
        return pill;
    }

    private View buildLandscapeMirrorCapsule(int width, int height) {
        LinearLayout pill = new LinearLayout(mCtx);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(dp(6), 0, dp(6), 0);
        pill.setContentDescription("Screen Mirroring");
        mMirrorPillBg = new IosLiquidGlassDrawable(
                mCtx, IosLiquidGlassDrawable.MODE_LIVE_SCREEN, height / (2f * mDensity), true, GLASS_TINT_CIRCLE);
        mMirrorPillBg.attachHost(pill);
        pill.setBackground(mMirrorPillBg);
        mGlassViews.add(pill);

        int badgeSz = Math.max(dp(30), height - dp(24));
        FrameLayout badge = new FrameLayout(mCtx);
        mMirrorPillBadgeBg = new GradientDrawable();
        mMirrorPillBadgeBg.setShape(GradientDrawable.OVAL);
        mMirrorPillBadgeBg.setColor(0x28FFFFFF);
        badge.setBackground(mMirrorPillBadgeBg);
        mMirrorPillGlyphIv = new ImageView(mCtx);
        mMirrorPillGlyphIv.setImageResource(R.drawable.ic_ios_cc_mirroring);
        mMirrorPillGlyphIv.setImageTintList(ColorStateList.valueOf(Color.WHITE));
        badge.addView(mMirrorPillGlyphIv, new FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(badgeSz, badgeSz);
        blp.rightMargin = dp(6);
        pill.addView(badge, blp);

        LinearLayout texts = new LinearLayout(mCtx);
        texts.setOrientation(LinearLayout.VERTICAL);
        mMirrorPillTitleTv = new TextView(mCtx);
        mMirrorPillTitleTv.setText("Screen Mirroring");
        mMirrorPillTitleTv.setTextColor(Color.WHITE);
        mMirrorPillTitleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.6f);
        mMirrorPillTitleTv.setTypeface(mSfMedium);
        mMirrorPillTitleTv.setSingleLine(true);
        mMirrorPillTitleTv.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(mMirrorPillTitleTv);

        mMirrorPillSubTv = new TextView(mCtx);
        mMirrorPillSubTv.setText("Off");
        mMirrorPillSubTv.setTextColor(0xB8FFFFFF);
        mMirrorPillSubTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.6f);
        mMirrorPillSubTv.setTypeface(mSfRegular);
        mMirrorPillSubTv.setSingleLine(true);
        texts.addView(mMirrorPillSubTv);
        pill.addView(texts, new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

        pill.setClickable(true);
        pill.setFocusable(true);
        pill.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            launchSettings(Settings.ACTION_CAST_SETTINGS);
        });
        attachGlassPress(pill, mMirrorPillBg);
        return pill;
    }
    private ImageView makeSignalIconView() {
        ImageView iv = new ImageView(mCtx);
        iv.setImageResource(SIGNAL_RES[mSignalLevel]);
        iv.setImageTintList(ColorStateList.valueOf(0xF5FFFFFF));
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(16), dp(12));
        lp.rightMargin = dp(5);
        iv.setLayoutParams(lp);
        return iv;
    }

    private void addRowCircle(LinearLayout row, View child, int cell, int gap, boolean marginRight) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(cell, cell);
        if (marginRight) lp.rightMargin = gap;
        row.addView(child, lp);
    }

    private TextView makeSimBadge(String txt) {
        TextView tv = new TextView(mCtx);
        tv.setText(txt);
        tv.setTextColor(0xE8FFFFFF);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
        tv.setTypeface(mSfMedium);
        tv.setGravity(Gravity.CENTER);
        GradientDrawable gd = new GradientDrawable();
        gd.setCornerRadius(dp(3));
        gd.setStroke(Math.max(1, dp(1)), 0xB0FFFFFF);
        gd.setColor(0x18FFFFFF);
        tv.setBackground(gd);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(14), dp(14));
        lp.rightMargin = dp(5);
        tv.setLayoutParams(lp);
        return tv;
    }

    private View buildPortraitConnectivityBox(int boxSize) {
        LinearLayout box = new LinearLayout(mCtx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setClipChildren(false);

        IosLiquidGlassDrawable bg = new IosLiquidGlassDrawable(
                mCtx, IosLiquidGlassDrawable.MODE_LIVE_SCREEN, 34f, false, GLASS_TINT_BOX);
        bg.attachHost(box);
        box.setBackground(bg);
        mGlassViews.add(box);
        box.setOnLongClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            mOverlays.showConnectivityOverlay();
            return true;
        });

        int pad = Math.round(boxSize * 0.095f);
        int innerGap = Math.round(boxSize * 0.095f);
        int subCircle = (boxSize - pad * 2 - innerGap) / 2;
        box.setPadding(pad, pad, pad, pad);

        LinearLayout topRow = new LinearLayout(mCtx);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams trLp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, subCircle);
        trLp.bottomMargin = innerGap;

        mBtnAirplane = new GlassCircleBtn(mCtx, R.drawable.ic_ios_cc_airplane, "Airplane Mode",
                COLOR_IOS_ORANGE, Color.WHITE, INNER_CIRCLE_OFF, Color.WHITE,
                this::toggleAirplane, () -> mOverlays.showConnectivityOverlay());
        mBtnCell = new GlassCircleBtn(mCtx, R.drawable.ic_ios_cc_cellular, "Mobile Data",
                COLOR_IOS_GREEN, Color.WHITE, INNER_CIRCLE_OFF, Color.WHITE,
                this::toggleMobileData, () -> mOverlays.showConnectivityOverlay());
        LinearLayout.LayoutParams c1 = new LinearLayout.LayoutParams(subCircle, subCircle);
        c1.rightMargin = innerGap;
        topRow.addView(mBtnAirplane, c1);
        topRow.addView(mBtnCell, new LinearLayout.LayoutParams(subCircle, subCircle));
        box.addView(topRow, trLp);

        LinearLayout botRow = new LinearLayout(mCtx);
        botRow.setOrientation(LinearLayout.HORIZONTAL);
        botRow.setGravity(Gravity.CENTER);

        mBtnWifi = new GlassCircleBtn(mCtx, R.drawable.ic_ios_cc_wifi, "Wi-Fi",
                COLOR_IOS_BLUE, Color.WHITE, INNER_CIRCLE_OFF, Color.WHITE,
                this::toggleWifi, () -> mOverlays.showConnectivityOverlay());
        mBtnBt = new GlassCircleBtn(mCtx, R.drawable.ic_ios_cc_bluetooth, "Bluetooth",
                COLOR_IOS_BLUE, Color.WHITE, INNER_CIRCLE_OFF, Color.WHITE,
                this::toggleBluetooth, () -> mOverlays.showConnectivityOverlay());
        LinearLayout.LayoutParams c3 = new LinearLayout.LayoutParams(subCircle, subCircle);
        c3.rightMargin = innerGap;
        botRow.addView(mBtnWifi, c3);
        botRow.addView(mBtnBt, new LinearLayout.LayoutParams(subCircle, subCircle));
        box.addView(botRow, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, subCircle));

        return box;
    }

    private View buildLandscapeConnectivityBox(int boxSize) {
        LinearLayout box = new LinearLayout(mCtx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setClipChildren(false);

        IosLiquidGlassDrawable bg = new IosLiquidGlassDrawable(
                mCtx, IosLiquidGlassDrawable.MODE_LIVE_SCREEN, 30f, false, GLASS_TINT_BOX);
        bg.attachHost(box);
        box.setBackground(bg);
        mGlassViews.add(box);

        int pad = Math.round(boxSize * 0.088f);
        int innerGap = Math.round(boxSize * 0.088f);
        int subCircle = (boxSize - pad * 2 - innerGap) / 2;
        box.setPadding(pad, pad, pad, pad);

        LinearLayout topRow = new LinearLayout(mCtx);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams trLp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, subCircle);
        trLp.bottomMargin = innerGap;

        mBtnAirplane = new GlassCircleBtn(mCtx, R.drawable.ic_ios_cc_airplane, "Airplane Mode",
                COLOR_IOS_ORANGE, Color.WHITE, INNER_CIRCLE_OFF, Color.WHITE,
                this::toggleAirplane, () -> mOverlays.showConnectivityOverlay());
        mBtnHotspot = new GlassCircleBtn(mCtx, R.drawable.ic_hotspot, "Personal Hotspot",
                COLOR_IOS_GREEN, Color.WHITE, INNER_CIRCLE_OFF, Color.WHITE,
                this::toggleHotspot, () -> mOverlays.showConnectivityOverlay());
        LinearLayout.LayoutParams c1 = new LinearLayout.LayoutParams(subCircle, subCircle);
        c1.rightMargin = innerGap;
        topRow.addView(mBtnAirplane, c1);
        topRow.addView(mBtnHotspot, new LinearLayout.LayoutParams(subCircle, subCircle));
        box.addView(topRow, trLp);

        LinearLayout botRow = new LinearLayout(mCtx);
        botRow.setOrientation(LinearLayout.HORIZONTAL);
        botRow.setGravity(Gravity.CENTER);

        mBtnWifi = new GlassCircleBtn(mCtx, R.drawable.ic_ios_cc_wifi, "Wi-Fi",
                COLOR_IOS_BLUE, Color.WHITE, INNER_CIRCLE_OFF, Color.WHITE,
                this::toggleWifi, () -> mOverlays.showConnectivityOverlay());
        LinearLayout.LayoutParams c3 = new LinearLayout.LayoutParams(subCircle, subCircle);
        c3.rightMargin = innerGap;
        botRow.addView(mBtnWifi, c3);

        // Mini 2x2 sub-cluster (Data, BT, VPN, Location -> taps expand full 7-row Connectivity sheet!)
        LinearLayout subGrid = new LinearLayout(mCtx);
        subGrid.setOrientation(LinearLayout.VERTICAL);
        subGrid.setGravity(Gravity.CENTER);
        subGrid.setClickable(true);
        subGrid.setFocusable(true);
        subGrid.setContentDescription("More connectivity options");
        subGrid.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            mOverlays.showConnectivityOverlay();
        });
        int miniGap = dp(4);
        int miniSz = Math.max(dp(18), (subCircle - miniGap) / 2);
        LinearLayout mg1 = new LinearLayout(mCtx);
        mg1.setOrientation(LinearLayout.HORIZONTAL);
        mg1.addView(makeMiniDot(R.drawable.ic_ios_signal_4, 0, miniSz, miniGap));
        mg1.addView(makeMiniDot(R.drawable.ic_ios_cc_bluetooth, 0, miniSz, 0));
        LinearLayout.LayoutParams mg1Lp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, miniSz);
        mg1Lp.bottomMargin = miniGap;
        subGrid.addView(mg1, mg1Lp);

        LinearLayout mg2 = new LinearLayout(mCtx);
        mg2.setOrientation(LinearLayout.HORIZONTAL);
        mg2.addView(makeMiniDot(0, IosGlassTheme.IC_SHIELD, miniSz, miniGap));
        mg2.addView(makeMiniDot(R.drawable.ic_ios_cc_loc_arrow, 0, miniSz, 0));
        subGrid.addView(mg2, new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, miniSz));

        botRow.addView(subGrid, new LinearLayout.LayoutParams(subCircle, subCircle));
        box.addView(botRow, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, subCircle));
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
        int g = Math.round(size * 0.56f);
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
        box.setOnLongClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            mOverlays.showMediaOverlay();
            return true;
        });

        mMediaLandscapeStyle = landscapeStyle;
        // Landscape top-left rounded artwork tile (shown only when real artwork exists)
        if (landscapeStyle) {
            FrameLayout artWrap = new FrameLayout(mCtx);
            GradientDrawable aBg = new GradientDrawable();
            aBg.setColor(0x34FFFFFF);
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
            aLp.leftMargin = dp(12);
            aLp.topMargin = dp(12);
            box.addView(artWrap, aLp);
        }

        // Upper-right circular Media Output icon (AirPlay)
        FrameLayout outBtn = new FrameLayout(mCtx);
        mMediaOutBtn = outBtn;
        if (landscapeStyle) outBtn.setVisibility(GONE);
        GradientDrawable obBg = new GradientDrawable();
        obBg.setShape(GradientDrawable.OVAL);
        obBg.setColor(0x32FFFFFF);
        outBtn.setBackground(obBg);
        outBtn.setContentDescription("Media output");
        ImageView outIv = mMediaOutIv = new ImageView(mCtx);
        outIv.setImageResource(R.drawable.ic_ios_cc_media_output);
        outIv.setImageTintList(ColorStateList.valueOf(0xF0FFFFFF));
        outBtn.addView(outIv, new FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER));
        outBtn.setOnClickListener(v -> launchSettings(Settings.ACTION_BLUETOOTH_SETTINGS));
        int outSz = dp(landscapeStyle ? 32 : 36);
        LayoutParams outLp = new LayoutParams(outSz, outSz, Gravity.TOP | Gravity.END);
        outLp.topMargin = dp(landscapeStyle ? 12 : 14);
        outLp.rightMargin = dp(landscapeStyle ? 12 : 14);
        box.addView(outBtn, outLp);

        LinearLayout titles = new LinearLayout(mCtx);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setGravity(landscapeStyle ? Gravity.START : Gravity.CENTER_HORIZONTAL);
        titles.setPadding(dp(12), 0, dp(12), 0);

        mMediaTitleTv = new TextView(mCtx);
        mMediaTitleTv.setText(isIndonesian() ? "Tidak Diputar" : "Not Playing");
        mMediaTitleTv.setTextColor(0xEBFFFFFF);
        mMediaTitleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, landscapeStyle ? 13f : 14f);
        mMediaTitleTv.setTypeface(mSfMedium);
        mMediaTitleTv.setSingleLine(true);
        mMediaTitleTv.setEllipsize(TextUtils.TruncateAt.END);
        mMediaTitleTv.setGravity(landscapeStyle ? Gravity.START : Gravity.CENTER);
        titles.addView(mMediaTitleTv);

        mMediaSubtitleTv = new TextView(mCtx);
        mMediaSubtitleTv.setTextColor(0x99FFFFFF);
        mMediaSubtitleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        mMediaSubtitleTv.setTypeface(mSfRegular);
        mMediaSubtitleTv.setSingleLine(true);
        mMediaSubtitleTv.setEllipsize(TextUtils.TruncateAt.END);
        mMediaSubtitleTv.setGravity(landscapeStyle ? Gravity.START : Gravity.CENTER);
        mMediaSubtitleTv.setVisibility(GONE);
        titles.addView(mMediaSubtitleTv);

        LayoutParams tLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT,
                landscapeStyle ? (Gravity.CENTER_VERTICAL | Gravity.START) : Gravity.CENTER);
        tLp.topMargin = landscapeStyle ? dp(10) : 0;
        tLp.bottomMargin = landscapeStyle ? 0 : dp(8);
        box.addView(titles, tLp);

        LinearLayout transport = new LinearLayout(mCtx);
        transport.setOrientation(LinearLayout.HORIZONTAL);
        transport.setGravity(Gravity.CENTER);

        mMediaPrevIv = makeMediaTransportBtn(R.drawable.ic_ios_cc_prev, dp(26), 0x58FFFFFF, "Previous",
                () -> sendMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS));
        mMediaPlayIv = makeMediaTransportBtn(R.drawable.ic_ios_cc_play, dp(22), 0xF5FFFFFF, "Play or pause",
                () -> sendMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE));
        mMediaNextIv = makeMediaTransportBtn(R.drawable.ic_ios_cc_next, dp(26), 0x58FFFFFF, "Next",
                () -> sendMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT));

        transport.addView(mMediaPrevIv, new LinearLayout.LayoutParams(0, dp(38), 1f));
        transport.addView(mMediaPlayIv, new LinearLayout.LayoutParams(0, dp(42), 1f));
        transport.addView(mMediaNextIv, new LinearLayout.LayoutParams(0, dp(38), 1f));

        LayoutParams trLp = new LayoutParams(LayoutParams.MATCH_PARENT, dp(42), Gravity.BOTTOM);
        trLp.bottomMargin = dp(8);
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
        int pad = Math.max(dp(4), (dp(40) - iconPx) / 2);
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

    private View buildOrientationCapsule(int width, int height) {
        LinearLayout pill = new LinearLayout(mCtx);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(dp(8), 0, dp(8), 0);
        pill.setClickable(true);
        pill.setFocusable(true);
        pill.setContentDescription("Orientation Lock");

        mRotPillBg = new IosLiquidGlassDrawable(
                mCtx, IosLiquidGlassDrawable.MODE_LIVE_SCREEN, height * 0.5f / mDensity, true, GLASS_TINT_CIRCLE);
        mRotPillBg.attachHost(pill);
        pill.setBackground(mRotPillBg);
        mGlassViews.add(pill);

        int badgeD = Math.max(dp(34), Math.round(height * 0.68f));
        FrameLayout badge = new FrameLayout(mCtx);
        mRotPillBadgeBg = new GradientDrawable();
        mRotPillBadgeBg.setShape(GradientDrawable.OVAL);
        mRotPillBadgeBg.setColor(0x32FFFFFF);
        badge.setBackground(mRotPillBadgeBg);

        mRotPillGlyphIv = new ImageView(mCtx);
        mRotPillGlyphIv.setImageResource(R.drawable.ic_ios_cc_rotation_lock);
        mRotPillGlyphIv.setImageTintList(ColorStateList.valueOf(Color.WHITE));
        int gSz = Math.round(badgeD * 0.48f);
        badge.addView(mRotPillGlyphIv, new FrameLayout.LayoutParams(gSz, gSz, Gravity.CENTER));
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(badgeD, badgeD);
        bLp.rightMargin = dp(10);
        pill.addView(badge, bLp);

        LinearLayout txt = new LinearLayout(mCtx);
        txt.setOrientation(LinearLayout.VERTICAL);
        mRotPillTitleTv = new TextView(mCtx);
        mRotPillTitleTv.setText("Orientation Lock");
        mRotPillTitleTv.setTextColor(0xF5FFFFFF);
        mRotPillTitleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        mRotPillTitleTv.setTypeface(mSfMedium);
        mRotPillTitleTv.setSingleLine(true);
        mRotPillTitleTv.setEllipsize(TextUtils.TruncateAt.END);
        txt.addView(mRotPillTitleTv);

        mRotPillSubTv = new TextView(mCtx);
        mRotPillSubTv.setText("Off");
        mRotPillSubTv.setTextColor(0xA6FFFFFF);
        mRotPillSubTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        mRotPillSubTv.setTypeface(mSfRegular);
        mRotPillSubTv.setSingleLine(true);
        txt.addView(mRotPillSubTv);
        pill.addView(txt, new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

        pill.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            toggleRotationLock();
        });
        attachGlassPress(pill, mRotPillBg);
        return pill;
    }

    private View buildFocusCapsule(int width, int height, boolean showSubtitle) {
        LinearLayout pill = new LinearLayout(mCtx);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(dp(8), 0, dp(8), 0);
        pill.setClickable(true);
        pill.setFocusable(true);
        pill.setContentDescription("Focus Do Not Disturb");

        mFocusPillBg = new IosLiquidGlassDrawable(
                mCtx, IosLiquidGlassDrawable.MODE_LIVE_SCREEN, height * 0.5f / mDensity, true, GLASS_TINT_CIRCLE);
        mFocusPillBg.attachHost(pill);
        pill.setBackground(mFocusPillBg);
        mGlassViews.add(pill);

        int badgeD = Math.max(dp(34), Math.round(height * 0.68f));
        FrameLayout badge = new FrameLayout(mCtx);
        mFocusInnerBadgeBg = new GradientDrawable();
        mFocusInnerBadgeBg.setShape(GradientDrawable.OVAL);
        mFocusInnerBadgeBg.setColor(0x32FFFFFF);
        badge.setBackground(mFocusInnerBadgeBg);

        mFocusGlyphIv = new ImageView(mCtx);
        mFocusGlyphIv.setImageResource(showSubtitle ? R.drawable.ic_ios_cc_focus_moon : R.drawable.ic_ios_cc_focus);
        mFocusGlyphIv.setImageTintList(ColorStateList.valueOf(Color.WHITE));
        int gSz = Math.round(badgeD * 0.44f);
        badge.addView(mFocusGlyphIv, new FrameLayout.LayoutParams(gSz, gSz, Gravity.CENTER));
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(badgeD, badgeD);
        bLp.rightMargin = dp(10);
        pill.addView(badge, bLp);

        LinearLayout txt = new LinearLayout(mCtx);
        txt.setOrientation(LinearLayout.VERTICAL);

        mFocusLabelTv = new TextView(mCtx);
        mFocusLabelTv.setText(showSubtitle ? "Do Not Disturb" : (isIndonesian() ? "Fokus" : "Focus"));
        mFocusLabelTv.setTextColor(0xF5FFFFFF);
        mFocusLabelTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, showSubtitle ? 11.5f : 14f);
        mFocusLabelTv.setTypeface(mSfMedium);
        mFocusLabelTv.setSingleLine(true);
        mFocusLabelTv.setEllipsize(TextUtils.TruncateAt.END);
        txt.addView(mFocusLabelTv);

        if (showSubtitle) {
            mFocusSubTv = new TextView(mCtx);
            mFocusSubTv.setText("Off");
            mFocusSubTv.setTextColor(0xA6FFFFFF);
            mFocusSubTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            mFocusSubTv.setTypeface(mSfRegular);
            mFocusSubTv.setSingleLine(true);
            txt.addView(mFocusSubTv);
        }
        pill.addView(txt, new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

        pill.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            toggleDnd();
        });
        pill.setOnLongClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            mOverlays.showGlassTintOverlay();
            return true;
        });
        attachGlassPress(pill, mFocusPillBg);
        return pill;
    }

    private void attachGlassPress(View v, IosLiquidGlassDrawable bg) {
        v.setOnTouchListener((view, ev) -> {
            if (ev.getActionMasked() == MotionEvent.ACTION_DOWN) {
                bg.setPressedState(true);
                view.animate().scaleX(0.96f).scaleY(0.96f).setDuration(90).start();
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
            mBtnAirplane, mBtnLandAirplane2, mBtnCell, mBtnWifi, mBtnBt, mBtnHotspot, mBtnLandHotspot,
            mBtnRotate, mBtnMirror, mBtnFlash, mBtnTimer, mBtnCalc, mBtnCamera,
            mBtnRecord, mBtnHearing, mBtnDarkMode, mBtnRinger, mBtnBatSaver, mBtnLandData
        };
        for (GlassCircleBtn b : allBtns) {
            if (b != null) b.setLightMode(light);
        }
        int priInk = light ? 0xF01C1C1E : 0xF5FFFFFF;
        int secInk = light ? 0x991C1C1E : 0xA6FFFFFF;
        if (mLandPlusIv != null) mLandPlusIv.setImageDrawable(new IosGlassTheme.GlyphDrawable(IosGlassTheme.IC_PLUS, priInk));
        if (mLandPowerIv != null) mLandPowerIv.setImageDrawable(new IosGlassTheme.GlyphDrawable(IosGlassTheme.IC_POWER, priInk));
        if (mMediaOutIv != null) mMediaOutIv.setImageTintList(ColorStateList.valueOf(priInk));
        boolean airOn = isAirplaneOn();
        boolean wifiOn = isWifiOn();
        boolean hotOn = isHotspotOn();
        if (mBtnAirplane != null) mBtnAirplane.setActive(airOn);
        if (mBtnLandAirplane2 != null) mBtnLandAirplane2.setActive(airOn);
        if (mBtnCell != null) mBtnCell.setActive(isMobileDataOn());
        if (mBtnWifi != null) mBtnWifi.setActive(wifiOn);
        if (mBtnBt != null) mBtnBt.setActive(isBluetoothOn());
        if (mBtnHotspot != null) mBtnHotspot.setActive(hotOn);
        if (mBtnLandHotspot != null) mBtnLandHotspot.setActive(hotOn);
        if (mWifiPillBg != null) {
            mWifiPillBg.setTintColor(GLASS_TINT_CIRCLE, false);
            mWifiPillBadgeBg.setColor(wifiOn ? COLOR_IOS_BLUE : (light ? 0x1A000000 : 0x32FFFFFF));
            mWifiPillGlyphIv.setImageTintList(ColorStateList.valueOf(wifiOn ? Color.WHITE : priInk));
            mWifiPillTitleTv.setTextColor(priInk);
            mWifiPillSubTv.setTextColor(secInk);
            mWifiPillSubTv.setText(getWifiSubtitle());
        }
        if (mMirrorPillBg != null) {
            mMirrorPillBg.setTintColor(GLASS_TINT_CIRCLE, false);
            mMirrorPillBadgeBg.setColor(light ? 0x1A000000 : 0x32FFFFFF);
            mMirrorPillGlyphIv.setImageTintList(ColorStateList.valueOf(priInk));
            mMirrorPillTitleTv.setTextColor(priInk);
            mMirrorPillSubTv.setTextColor(secInk);
        }
        if (mBtnDarkMode != null) mBtnDarkMode.setActive(isDarkModeOn());
        if (mBtnRinger != null) mBtnRinger.setActive(getRingerMode() != AudioManager.RINGER_MODE_NORMAL);
        if (mBtnBatSaver != null) mBtnBatSaver.setActive(mPowerMgr != null && mPowerMgr.isPowerSaveMode());
        if (mBtnLandData != null) mBtnLandData.setActive(isMobileDataOn());

        boolean rotLocked = isRotationLocked();
        if (mBtnRotate != null) mBtnRotate.setActive(rotLocked);
        if (mHeaderRotLockIv != null) mHeaderRotLockIv.setVisibility(rotLocked ? VISIBLE : INVISIBLE);
        if (mRotPillBg != null) {
            mRotPillBg.setTintColor(rotLocked ? COLOR_IOS_WHITE : GLASS_TINT_CIRCLE, rotLocked);
            mRotPillBadgeBg.setColor(rotLocked ? COLOR_IOS_RED : (light ? 0x1A000000 : 0x32FFFFFF));
            mRotPillGlyphIv.setImageTintList(ColorStateList.valueOf(rotLocked ? Color.WHITE : priInk));
            mRotPillTitleTv.setTextColor(rotLocked ? 0xFF1C1C1E : priInk);
            mRotPillSubTv.setTextColor(rotLocked ? 0x991C1C1E : secInk);
            mRotPillSubTv.setText(rotLocked ? "On" : "Off");
        }

        boolean dnd = isDndOn();
        if (mFocusPillBg != null) {
            mFocusPillBg.setTintColor(dnd ? COLOR_IOS_WHITE : GLASS_TINT_CIRCLE, dnd);
            mFocusInnerBadgeBg.setColor(dnd ? COLOR_IOS_INDIGO : (light ? 0x1A000000 : 0x32FFFFFF));
            mFocusGlyphIv.setImageResource((dnd || mFocusSubTv != null)
                    ? R.drawable.ic_ios_cc_focus_moon : R.drawable.ic_ios_cc_focus);
            mFocusGlyphIv.setImageTintList(ColorStateList.valueOf(dnd ? Color.WHITE : priInk));
            mFocusLabelTv.setTextColor(dnd ? 0xFF1C1C1E : priInk);
            if (mFocusSubTv != null) {
                mFocusLabelTv.setText("Do Not Disturb");
                mFocusSubTv.setTextColor(dnd ? 0x991C1C1E : secInk);
                mFocusSubTv.setText(dnd ? "On" : "Off");
            } else {
                mFocusLabelTv.setText(isIndonesian() ? (dnd ? "Jangan Ganggu" : "Fokus")
                        : (dnd ? "Do Not Disturb" : "Focus"));
            }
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
        int hdrMuted = light ? 0x881C1C1E : 0x88FFFFFF;
        if (mActiveAppTv != null) mActiveAppTv.setTextColor(hdrInk);
        if (mActiveAppChevTv != null) mActiveAppChevTv.setTextColor(hdrMuted);
        if (mSim1SignalIv != null) mSim1SignalIv.setImageTintList(ColorStateList.valueOf(hdrInk));
        if (mSim2SignalIv != null) mSim2SignalIv.setImageTintList(ColorStateList.valueOf(hdrInk));
        if (mSim1CarrierTv != null) mSim1CarrierTv.setTextColor(hdrInk);
        if (mSim2CarrierTv != null) mSim2CarrierTv.setTextColor(hdrInk);
        if (mHeaderWifiIv != null) mHeaderWifiIv.setImageTintList(ColorStateList.valueOf(hdrInk));
        if (mBatteryPctTv != null) mBatteryPctTv.setTextColor(hdrInk);
        if (mHeaderRotLockIv != null) mHeaderRotLockIv.setImageTintList(ColorStateList.valueOf(hdrInk));
        if (mHeaderBatteryDrawable != null) {
            mHeaderBatteryDrawable.setColors(hdrInk, light ? 0x441C1C1E : 0x55FFFFFF, hdrInk);
        }
        if (mActiveAppRow != null && mActiveAppTv != null) {
            String topApp = getActiveForegroundAppName();
            if (!TextUtils.isEmpty(topApp)) {
                mActiveAppTv.setText(topApp);
                mActiveAppRow.setVisibility(VISIBLE);
            } else {
                mActiveAppRow.setVisibility(INVISIBLE);
            }
        }

        if (mSim1SignalIv != null) mSim1SignalIv.setImageResource(SIGNAL_RES[mSignalLevel]);
        if (mSim2SignalIv != null) mSim2SignalIv.setImageResource(SIGNAL_RES[mSignalLevel]);
        if (mHeaderWifiIv != null) mHeaderWifiIv.setVisibility(isWifiOn() ? VISIBLE : GONE);

        List<SubscriptionInfo> subs = null;
        if (mSubMgr != null) {
            try { subs = mSubMgr.getActiveSubscriptionInfoList(); } catch (Throwable ignored) {}
        }
        if (mSim1CarrierTv != null) {
            if (subs != null && subs.size() >= 2 && mSim2Row != null) {
                CharSequence c1 = subs.get(0).getCarrierName();
                CharSequence c2 = subs.get(1).getCarrierName();
                if (mSim1BadgeTv != null) mSim1BadgeTv.setVisibility(VISIBLE);
                mSim1CarrierTv.setText(!TextUtils.isEmpty(c1) ? c1 : "SIM 1");
                if (mSim2CarrierTv != null) mSim2CarrierTv.setText(!TextUtils.isEmpty(c2) ? c2 : "SIM 2");
                mSim2Row.setVisibility(VISIBLE);
            } else {
                if (mSim1BadgeTv != null) mSim1BadgeTv.setVisibility(GONE);
                if (mSim2Row != null) mSim2Row.setVisibility(GONE);
                String carrier = "";
                if (subs != null && !subs.isEmpty() && !TextUtils.isEmpty(subs.get(0).getCarrierName())) {
                    carrier = subs.get(0).getCarrierName().toString();
                } else if (mTelMgr != null) {
                    try { carrier = mTelMgr.getNetworkOperatorName(); } catch (Throwable ignored) {}
                }
                if (TextUtils.isEmpty(carrier)) carrier = isWifiOn() ? "Wi-Fi" : "No Service";
                mSim1CarrierTv.setText(carrier);
            }
        }

        if (mBatteryPctTv != null) mBatteryPctTv.setText(mBatteryLevel + "%");
        if (mHeaderBatteryDrawable != null) {
            mHeaderBatteryDrawable.setBatteryLevel(mBatteryLevel);
            mHeaderBatteryDrawable.setCharging(mBatteryCharging);
            mHeaderBatteryDrawable.setPowerSaveEnabled(mPowerMgr != null && mPowerMgr.isPowerSaveMode());
        }
    }

    private String getActiveForegroundAppName() {
        try {
            ActivityManager am = (ActivityManager) mCtx.getSystemService(Context.ACTIVITY_SERVICE);
            if (am == null) return null;
            List<ActivityManager.RunningTaskInfo> tasks = am.getRunningTasks(1);
            if (tasks == null || tasks.isEmpty() || tasks.get(0).topActivity == null) return null;
            String pkg = tasks.get(0).topActivity.getPackageName();
            if (TextUtils.isEmpty(pkg) || pkg.contains("launcher") || pkg.equals("com.android.systemui")) return null;
            PackageManager pm = mCtx.getPackageManager();
            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            CharSequence label = pm.getApplicationLabel(ai);
            return label != null ? label.toString() : null;
        } catch (Throwable ignored) { return null; }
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
            mMediaArtWrap.setVisibility(art != null ? VISIBLE : GONE);
        }
        if (mMediaOutBtn != null && mMediaLandscapeStyle) {
            mMediaOutBtn.setVisibility((playing || !TextUtils.isEmpty(title)) ? VISIBLE : GONE);
        }
        boolean light = isLightUi();
        int mPri = light ? 0xEC1C1C1E : 0xF5FFFFFF;
        int mSec = light ? 0x991C1C1E : 0xC8FFFFFF;
        int mDis = light ? 0x551C1C1E : 0x66FFFFFF;
        if (TextUtils.isEmpty(title)) {
            mMediaTitleTv.setText(isIndonesian() ? "Tidak Diputar" : "Not Playing");
            mMediaTitleTv.setTextColor(mSec);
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
        if (mMediaPlayIv != null) {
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
            CommandQueue cq = Dependency.get(CommandQueue.class);
            if (cq != null) cq.showGlobalActionsMenu();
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
        if (mBtnLandAirplane2 != null) mBtnLandAirplane2.setActive(aOn);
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
        if (mBtnLandData != null) mBtnLandData.setActive(on);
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

    private void cycleRingerMode() {
        if (mAudioMgr == null) return;
        int cur = mAudioMgr.getRingerMode();
        int next = (cur == AudioManager.RINGER_MODE_NORMAL)
                ? AudioManager.RINGER_MODE_VIBRATE
                : (cur == AudioManager.RINGER_MODE_VIBRATE
                        ? AudioManager.RINGER_MODE_SILENT : AudioManager.RINGER_MODE_NORMAL);
        setRingerMode(next);
        mHandler.postDelayed(this::refreshAllStates, 80);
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
        if (mWifiMgr == null) return false;
        try {
            return Boolean.TRUE.equals(WifiManager.class.getMethod("isWifiApEnabled").invoke(mWifiMgr));
        } catch (Throwable ignored) { return false; }
    }

    public void toggleHotspot() { launchSettings("android.settings.TETHER_SETTINGS"); }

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
    public void openMediaOutput() { launchSettings(Settings.ACTION_BLUETOOTH_SETTINGS); }
    public void onOverlayDismissed() { refreshAllStates(); }
    public List<String> getHiddenTileIds() { return Collections.emptyList(); }
    public int getTileGlyph(String id) { return IosGlassTheme.IC_SETTINGS; }
    public String getTileLabel(String id) { return id; }
    public void restoreHiddenTile(String id) {}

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
            setBackground(mBg);
            mGlassViews.add(this);

            mGlyphRatio = iconRes == R.drawable.ic_ios_cc_wifi || iconRes == R.drawable.ic_ios_cc_airplane
                    || iconRes == R.drawable.ic_ios_cc_bluetooth || iconRes == R.drawable.ic_ios_cc_cellular
                    ? 0.50f : 0.52f;
            mIcon = new ImageView(ctx);
            if (iconRes != 0) {
                mIcon.setImageResource(iconRes);
                mIcon.setImageTintList(ColorStateList.valueOf(inactiveGlyph));
            } else {
                mIcon.setImageDrawable(new IosGlassTheme.GlyphDrawable(glyphId, inactiveGlyph));
            }
            mIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            addView(mIcon, new LayoutParams(dp(24), dp(24), Gravity.CENTER));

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
            setOnTouchListener((v, ev) -> {
                if (ev.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    mBg.setPressedState(true);
                    v.animate().scaleX(0.92f).scaleY(0.92f).setDuration(90).start();
                } else if (ev.getActionMasked() == MotionEvent.ACTION_UP
                        || ev.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                    mBg.setPressedState(false);
                    v.animate().scaleX(1f).scaleY(1f).setDuration(150).start();
                }
                return false;
            });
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
            setSelected(active);
            if (mColor != null) mColor.cancel();
            mColor = android.animation.ValueAnimator.ofFloat(mAmount, active ? 1f : 0f);
            mColor.setDuration(isShown() ? STATE_MS : 0);
            mColor.addUpdateListener(v -> {
                mAmount = (Float) v.getAnimatedValue();
                mBg.setTintColor(com.android.internal.graphics.ColorUtils.blendARGB(
                        mInactiveBg, mActiveBg, mAmount), mAmount == 1f);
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

