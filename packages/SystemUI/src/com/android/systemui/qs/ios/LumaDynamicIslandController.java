package com.android.systemui.qs.ios;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.KeyguardManager;
import android.app.Notification;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Outline;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.BatteryManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.service.notification.StatusBarNotification;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.Log;
import android.util.TypedValue;
import android.view.DisplayCutout;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.WindowManager;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.android.internal.statusbar.NotificationVisibility;
import com.android.systemui.R;
import com.android.systemui.statusbar.notification.NotificationEntryListener;
import com.android.systemui.statusbar.notification.NotificationEntryManager;
import com.android.systemui.statusbar.notification.collection.NotificationEntry;

import java.util.List;

/**
 * Native Android 10 SystemUI Dynamic Island controller tuned for notch-integrated geometry.
 * Uses GPU-only internal view morphing inside a tightly bounded overlay window (zero per-frame
 * WindowManager.updateViewLayout IPC, zero FLAG_LAYOUT_NO_LIMITS, zero full-screen dimming).
 */
public final class LumaDynamicIslandController implements LumaGlassConfig.Listener {
    private static final String TAG = "LumaDynamicIsland";
    private static final PathInterpolator MORPH_INTERP = new PathInterpolator(0.22f, 1.0f, 0.36f, 1.0f);

    private static final int MODE_HIDDEN = 0;
    private static final int MODE_MEDIA = 1;
    private static final int MODE_CHARGING = 2;
    private static final int MODE_NOTIF = 3;
    private static final int MODE_ONGOING = 4;

    private final Context mCtx;
    private final WindowManager mWm;
    private final MediaSessionManager mMediaMgr;
    private final KeyguardManager mKm;
    private final PowerManager mPm;
    private final LumaGlassConfig mConfig;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final float mDensity;

    private final FrameLayout mRoot;
    private final FrameLayout mPill;
    private final GradientDrawable mPillBg;
    private final WindowManager.LayoutParams mLp;

    private boolean mAttached = false;
    private boolean mExpanded = false;
    private boolean mShadeOpen = false;
    private boolean mFullscreen = false;
    private boolean mScreenOn = true;
    private boolean mHiding = false;
    private boolean mLastPlugged = false;
    private boolean mPluggedInit = false;

    private int mStatusBarHeightPx = 0;
    private int mCutoutTopPx = 0;
    private float mTouchDownY = 0f;

    private int mCurW = 0;
    private int mCurH = 0;
    private float mCurRadius = 0f;
    private ValueAnimator mMorphAnim;

    // Media state
    private MediaController mActiveMedia;
    private boolean mMediaPlaying = false;
    private String mMediaTitle = "";
    private String mMediaArtist = "";
    private Bitmap mMediaArt;

    // Charging pulse state
    private boolean mChargingPulse = false;
    private int mBatteryPct = 100;
    private final Runnable mEndChargePulse = () -> {
        mChargingPulse = false;
        refreshState();
    };

    // Transient notification alert state
    private String mAlertKey;
    private String mAlertPkg;
    private String mAlertTitle;
    private String mAlertText;
    private Drawable mAlertIcon;
    private PendingIntent mAlertIntent;
    private final Runnable mEndAlert = () -> {
        if (!mExpanded) {
            clearAlert();
            refreshState();
        }
    };

    // Ongoing activity (timer / download / call)
    private String mOngoingKey;
    private String mOngoingTitle;
    private String mOngoingSub;
    private int mOngoingKind = 0; // 1=timer, 2=download, 3=call
    private int mOngoingProgress = -1;
    private PendingIntent mOngoingIntent;

    private int mLastMode = MODE_HIDDEN;
    private boolean mLastExpanded = false;
    private String mLastContentSig = "";

    private final MediaController.Callback mMediaCb = new MediaController.Callback() {
        @Override
        public void onPlaybackStateChanged(@Nullable PlaybackState state) {
            syncMediaState();
            refreshState();
        }

        @Override
        public void onMetadataChanged(@Nullable MediaMetadata metadata) {
            syncMediaState();
            refreshState();
        }
    };

    private final MediaSessionManager.OnActiveSessionsChangedListener mSessionsListener = controllers -> {
        selectMediaController(controllers);
        refreshState();
    };

    private final NotificationEntryListener mEntryListener = new NotificationEntryListener() {
        @Override
        public void onNotificationAdded(@NonNull NotificationEntry entry) {
            handleNotification(entry.notification, true);
        }

        @Override
        public void onPostEntryUpdated(@NonNull NotificationEntry entry) {
            handleNotification(entry.notification, false);
        }

        @Override
        public void onEntryRemoved(NotificationEntry entry,
                @Nullable NotificationVisibility visibility, boolean removedByUser) {
            if (entry == null || entry.notification == null) return;
            String key = entry.notification.getKey();
            boolean changed = false;
            if (key.equals(mAlertKey)) {
                clearAlert();
                changed = true;
            }
            if (key.equals(mOngoingKey)) {
                mOngoingKey = null;
                mOngoingTitle = null;
                mOngoingSub = null;
                mOngoingProgress = -1;
                mOngoingKind = 0;
                mOngoingIntent = null;
                changed = true;
            }
            if (changed) refreshState();
        }
    };

    public LumaDynamicIslandController(Context ctx, NotificationEntryManager entryManager) {
        mCtx = ctx;
        mWm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
        mMediaMgr = (MediaSessionManager) ctx.getSystemService(Context.MEDIA_SESSION_SERVICE);
        mKm = (KeyguardManager) ctx.getSystemService(Context.KEYGUARD_SERVICE);
        mPm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
        mDensity = ctx.getResources().getDisplayMetrics().density;
        mConfig = IosLiquidGlassEngine.get(ctx).getConfig();
        mConfig.addListener(this);
        mStatusBarHeightPx = resolveStatusBarHeightPx();
        mCutoutTopPx = resolveCutoutTopPx();

        mRoot = new FrameLayout(ctx);
        mRoot.setClipChildren(true);
        mRoot.setClipToPadding(false);

        mPillBg = new GradientDrawable();
        mPillBg.setColor(0xFF000000);
        mPillBg.setStroke(Math.max(1, Math.round(0.75f * mDensity)), 0x26FFFFFF);
        mPillBg.setCornerRadius(dp(14));

        mPill = new FrameLayout(ctx);
        mPill.setBackground(mPillBg);
        mPill.setClipToOutline(true);
        mPill.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), mCurRadius);
            }
        });
        mPill.setClickable(true);
        mPill.setFocusable(true);
        mPill.setContentDescription("Dynamic Island");

        FrameLayout.LayoutParams pillLp = new FrameLayout.LayoutParams(
                dp(168), dp(28), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        mRoot.addView(mPill, pillLp);

        mLp = new WindowManager.LayoutParams(
                dp(168), dp(28),
                WindowManager.LayoutParams.TYPE_STATUS_BAR_PANEL,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
                PixelFormat.TRANSLUCENT);
        mLp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        mLp.y = resolveTopAnchorPx(false);
        mLp.setTitle("Luma Dynamic Island");
        mLp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;

        mRoot.setOnApplyWindowInsetsListener((v, insets) -> {
            if (insets != null) {
                DisplayCutout cutout = insets.getDisplayCutout();
                int nextTop = (cutout != null) ? Math.max(0, cutout.getSafeInsetTop()) : 0;
                if (nextTop != mCutoutTopPx) {
                    mCutoutTopPx = nextTop;
                    mHandler.post(this::refreshState);
                }
            }
            return insets;
        });

        mRoot.setOnTouchListener((v, ev) -> {
            if (ev.getActionMasked() == MotionEvent.ACTION_OUTSIDE && mExpanded) {
                mExpanded = false;
                refreshState();
            }
            return false;
        });

        mPill.setOnTouchListener((v, ev) -> {
            int act = ev.getActionMasked();
            if (act == MotionEvent.ACTION_DOWN) {
                mTouchDownY = ev.getRawY();
            } else if (act == MotionEvent.ACTION_UP) {
                float dy = ev.getRawY() - mTouchDownY;
                if (dy < -dp(24)) {
                    if (mExpanded) {
                        mExpanded = false;
                    } else if (mAlertKey != null) {
                        clearAlert();
                    } else if (mChargingPulse) {
                        mChargingPulse = false;
                        mHandler.removeCallbacks(mEndChargePulse);
                    }
                    refreshState();
                    return true;
                }
            }
            return false;
        });
        mPill.setOnClickListener(v -> onPillTap());
        mPill.setOnLongClickListener(v -> {
            int mode = resolveMode();
            if (mode == MODE_MEDIA || mode == MODE_NOTIF) {
                v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                mExpanded = !mExpanded;
                refreshState();
                return true;
            }
            return false;
        });

        mRoot.setVisibility(View.GONE);
        try {
            mWm.addView(mRoot, mLp);
            mAttached = true;
        } catch (Throwable t) {
            Log.w(TAG, "Failed to add Dynamic Island window: " + t.getMessage());
        }

        if (entryManager != null) {
            entryManager.addNotificationEntryListener(mEntryListener);
        }
        registerSystemObservers();
        initMedia();
        refreshState();
    }

    public boolean isActiveForCharging() {
        return mAttached && mConfig.isIslandEnabled() && mScreenOn && !mShadeOpen && !mFullscreen
                && (mKm == null || !mKm.isKeyguardLocked())
                && mCtx.getResources().getConfiguration().orientation != Configuration.ORIENTATION_LANDSCAPE;
    }

    public void triggerChargingPulse(int batteryLevel) {
        mHandler.post(() -> {
            if (batteryLevel >= 0 && batteryLevel <= 100) {
                mBatteryPct = batteryLevel;
            }
            mChargingPulse = true;
            mHandler.removeCallbacks(mEndChargePulse);
            mHandler.postDelayed(mEndChargePulse, 2800L);
            refreshState();
        });
    }

    public void setFullscreen(boolean fullscreen) {
        if (mFullscreen == fullscreen) return;
        mFullscreen = fullscreen;
        if (fullscreen && mExpanded) mExpanded = false;
        refreshState();
    }

    private void registerSystemObservers() {
        try {
            IntentFilter batt = new IntentFilter(Intent.ACTION_BATTERY_CHANGED);
            mCtx.registerReceiver(new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                    int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                    int plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
                    if (level >= 0 && scale > 0) {
                        mBatteryPct = Math.round((level * 100f) / scale);
                    }
                    boolean isPlugged = plugged != 0;
                    if (mPluggedInit && isPlugged && !mLastPlugged) {
                        mChargingPulse = true;
                        mHandler.removeCallbacks(mEndChargePulse);
                        mHandler.postDelayed(mEndChargePulse, 2800L);
                        refreshState();
                    } else if (!isPlugged && mChargingPulse) {
                        mChargingPulse = false;
                        mHandler.removeCallbacks(mEndChargePulse);
                        refreshState();
                    }
                    mLastPlugged = isPlugged;
                    mPluggedInit = true;
                }
            }, batt);

            IntentFilter sys = new IntentFilter();
            sys.addAction(Intent.ACTION_SCREEN_ON);
            sys.addAction(Intent.ACTION_SCREEN_OFF);
            sys.addAction(Intent.ACTION_USER_PRESENT);
            sys.addAction(Intent.ACTION_CONFIGURATION_CHANGED);
            mCtx.registerReceiver(new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    String a = intent.getAction();
                    if (Intent.ACTION_SCREEN_OFF.equals(a)) {
                        mScreenOn = false;
                        mExpanded = false;
                    } else if (Intent.ACTION_SCREEN_ON.equals(a) || Intent.ACTION_USER_PRESENT.equals(a)) {
                        mScreenOn = true;
                    } else if (Intent.ACTION_CONFIGURATION_CHANGED.equals(a)) {
                        mStatusBarHeightPx = resolveStatusBarHeightPx();
                        if (mCtx.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE) {
                            mExpanded = false;
                        }
                    }
                    refreshState();
                }
            }, sys);
        } catch (Throwable ignored) {}
    }

    private void initMedia() {
        if (mMediaMgr == null) return;
        try {
            mMediaMgr.addOnActiveSessionsChangedListener(mSessionsListener, null, mHandler);
            selectMediaController(mMediaMgr.getActiveSessions(null));
        } catch (Throwable ignored) {}
    }

    private void selectMediaController(List<MediaController> list) {
        MediaController best = null;
        if (list != null) {
            for (MediaController mc : list) {
                if (mc == null) continue;
                PlaybackState st = mc.getPlaybackState();
                MediaMetadata meta = mc.getMetadata();
                boolean hasTitle = meta != null && !TextUtils.isEmpty(meta.getString(MediaMetadata.METADATA_KEY_TITLE));
                if (st != null && (st.getState() == PlaybackState.STATE_PLAYING
                        || st.getState() == PlaybackState.STATE_BUFFERING)) {
                    best = mc;
                    break;
                }
                if (hasTitle && best == null) best = mc;
            }
        }
        if (mActiveMedia != best) {
            if (mActiveMedia != null) {
                try { mActiveMedia.unregisterCallback(mMediaCb); } catch (Throwable ignored) {}
            }
            mActiveMedia = best;
            if (mActiveMedia != null) {
                try { mActiveMedia.registerCallback(mMediaCb, mHandler); } catch (Throwable ignored) {}
            }
        }
        syncMediaState();
    }

    private void syncMediaState() {
        if (mActiveMedia == null) {
            mMediaPlaying = false;
            mMediaTitle = "";
            mMediaArtist = "";
            mMediaArt = null;
            return;
        }
        PlaybackState st = mActiveMedia.getPlaybackState();
        mMediaPlaying = st != null && (st.getState() == PlaybackState.STATE_PLAYING
                || st.getState() == PlaybackState.STATE_BUFFERING);
        MediaMetadata meta = mActiveMedia.getMetadata();
        if (meta != null) {
            String t = meta.getString(MediaMetadata.METADATA_KEY_TITLE);
            String ar = meta.getString(MediaMetadata.METADATA_KEY_ARTIST);
            mMediaTitle = t != null ? t : "";
            mMediaArtist = ar != null ? ar : "";
            Bitmap art = meta.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
            if (art == null) art = meta.getBitmap(MediaMetadata.METADATA_KEY_ART);
            mMediaArt = art;
        } else {
            mMediaTitle = "";
            mMediaArtist = "";
            mMediaArt = null;
        }
    }

    public void setShadeExpanded(boolean expanded) {
        if (mShadeOpen == expanded) return;
        mShadeOpen = expanded;
        if (expanded && mExpanded) mExpanded = false;
        refreshState();
    }

    @Override
    public void onGlassConfigChanged(boolean blurChanged) {
        mHandler.post(this::refreshState);
    }

    private void handleNotification(StatusBarNotification sbn, boolean isNew) {
        if (sbn == null || sbn.getNotification() == null) return;
        String pkg = sbn.getPackageName();
        if ("android".equals(pkg) || "com.android.systemui".equals(pkg)) return;

        Notification n = sbn.getNotification();
        if ((n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return;

        Bundle extras = n.extras;
        if (extras == null) return;
        CharSequence titleCs = extras.getCharSequence(Notification.EXTRA_TITLE);
        CharSequence textCs = extras.getCharSequence(Notification.EXTRA_TEXT);
        String title = titleCs != null ? titleCs.toString().trim() : "";
        String text = textCs != null ? textCs.toString().trim() : "";
        if (title.isEmpty() && text.isEmpty()) return;

        boolean ongoing = (n.flags & Notification.FLAG_ONGOING_EVENT) != 0;
        int progMax = extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0);
        int progCur = extras.getInt(Notification.EXTRA_PROGRESS, 0);
        boolean hasChrono = extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false);
        boolean isCall = Notification.CATEGORY_CALL.equals(n.category);

        if (ongoing && (isCall || hasChrono || progMax > 0)) {
            mOngoingKey = sbn.getKey();
            mOngoingTitle = !title.isEmpty() ? title : text;
            mOngoingSub = text;
            mOngoingKind = isCall ? 3 : (hasChrono ? 1 : 2);
            mOngoingProgress = progMax > 0 ? Math.max(0, Math.min(100, (progCur * 100) / progMax)) : -1;
            mOngoingIntent = n.contentIntent;
            refreshState();
            return;
        }

        if (isNew && !ongoing && sbn.isClearable() && !mShadeOpen && !mFullscreen && mScreenOn
                && (mKm == null || !mKm.isKeyguardLocked())) {
            mAlertKey = sbn.getKey();
            mAlertPkg = pkg;
            mAlertTitle = !title.isEmpty() ? title : pkg;
            mAlertText = text;
            mAlertIntent = n.contentIntent;
            mAlertIcon = loadAppIcon(pkg);
            mHandler.removeCallbacks(mEndAlert);
            mHandler.postDelayed(mEndAlert, 4000L);
            refreshState();
        }
    }

    private void clearAlert() {
        mAlertKey = null;
        mAlertPkg = null;
        mAlertTitle = null;
        mAlertText = null;
        mAlertIcon = null;
        mAlertIntent = null;
    }

    private Drawable loadAppIcon(String pkg) {
        try {
            return mCtx.getPackageManager().getApplicationIcon(pkg);
        } catch (PackageManager.NameNotFoundException ignored) {
            return mCtx.getDrawable(R.drawable.ic_luma_island_notification);
        }
    }

    private void onPillTap() {
        int mode = resolveMode();
        if (mode == MODE_MEDIA) {
            if (mExpanded) {
                mExpanded = false;
                refreshState();
            } else if (mActiveMedia != null && mActiveMedia.getSessionActivity() != null) {
                try { mActiveMedia.getSessionActivity().send(); } catch (Throwable ignored) {}
            } else {
                mExpanded = true;
                refreshState();
            }
        } else if (mode == MODE_NOTIF) {
            PendingIntent pi = mAlertIntent;
            clearAlert();
            mExpanded = false;
            refreshState();
            if (pi != null) {
                try { pi.send(); } catch (Throwable ignored) {}
            }
        } else if (mode == MODE_ONGOING) {
            if (mOngoingIntent != null) {
                try { mOngoingIntent.send(); } catch (Throwable ignored) {}
            }
        } else if (mode == MODE_CHARGING) {
            mChargingPulse = false;
            mHandler.removeCallbacks(mEndChargePulse);
            refreshState();
        }
    }

    private int resolveMode() {
        if (!mAttached || !mConfig.isIslandEnabled() || !mScreenOn || mShadeOpen || mFullscreen) {
            return MODE_HIDDEN;
        }
        if (mKm != null && mKm.isKeyguardLocked()) return MODE_HIDDEN;
        if (mCtx.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE) {
            return MODE_HIDDEN;
        }
        if (mPm != null && !mPm.isInteractive()) return MODE_HIDDEN;

        if (mAlertKey != null) return MODE_NOTIF;
        if (mChargingPulse) return MODE_CHARGING;
        if (mMediaPlaying || (mExpanded && mActiveMedia != null && !mMediaTitle.isEmpty())) return MODE_MEDIA;
        if (mOngoingKey != null) return MODE_ONGOING;
        return MODE_HIDDEN;
    }

    private int resolveStatusBarHeightPx() {
        int sbId = mCtx.getResources().getIdentifier("status_bar_height", "dimen", "android");
        int sbH = sbId > 0 ? mCtx.getResources().getDimensionPixelSize(sbId) : dp(30);
        return Math.max(sbH, dp(24));
    }

    private int resolveCutoutTopPx() {
        try {
            if (mWm != null && mWm.getDefaultDisplay() != null) {
                DisplayCutout c = mWm.getDefaultDisplay().getCutout();
                if (c != null && c.getSafeInsetTop() > 0) {
                    return c.getSafeInsetTop();
                }
            }
        } catch (Throwable ignored) {}
        return 0;
    }

    private int resolveTopAnchorPx(boolean expanded) {
        // Anchor strictly below BOTH the physical DisplayCutout notch and SystemUI status bar
        // so the pill is never obscured by a camera cutout and never overlaps status bar icons.
        mStatusBarHeightPx = resolveStatusBarHeightPx();
        int dispCutout = resolveCutoutTopPx();
        if (dispCutout > mCutoutTopPx) mCutoutTopPx = dispCutout;
        int topClearance = Math.max(mStatusBarHeightPx, mCutoutTopPx);
        return topClearance + dp(expanded ? 8 : 6);
    }

    private void setWindowTouchable(boolean touchable) {
        int newFlags = touchable
                ? (mLp.flags & ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
                : (mLp.flags | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
        if (newFlags != mLp.flags) {
            mLp.flags = newFlags;
            if (mAttached) {
                try { mWm.updateViewLayout(mRoot, mLp); } catch (Throwable ignored) {}
            }
        }
    }

    private void updateWindowBounds(int winW, int winH, int winY, boolean touchable) {
        if (!mAttached) return;
        int newFlags = touchable
                ? (mLp.flags & ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
                : (mLp.flags | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
        boolean changed = (mLp.width != winW || mLp.height != winH || mLp.y != winY || mLp.flags != newFlags);
        mLp.width = winW;
        mLp.height = winH;
        mLp.y = winY;
        mLp.flags = newFlags;
        if (changed) {
            try {
                mWm.updateViewLayout(mRoot, mLp);
            } catch (Throwable ignored) {}
        }
    }

    private void applyPillSize(int w, int h, float r) {
        int safeW = Math.max(dp(48), w);
        int safeH = Math.max(dp(26), h);
        float safeR = Math.max(dp(13), Math.min(r, safeH / 2f));
        mCurW = safeW;
        mCurH = safeH;
        mCurRadius = safeR;
        mPillBg.setCornerRadius(safeR);
        ViewGroup.LayoutParams lp = mPill.getLayoutParams();
        if (lp == null || lp.width != safeW || lp.height != safeH) {
            FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(
                    safeW, safeH, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
            mPill.setLayoutParams(flp);
        }
        mPill.invalidateOutline();
    }

    private void refreshState() {
        if (!mAttached) return;
        int mode = resolveMode();
        if (mode == MODE_HIDDEN) {
            mExpanded = false;
            mLastMode = MODE_HIDDEN;
            mLastExpanded = false;
            mLastContentSig = "";
            if (mMorphAnim != null) {
                mMorphAnim.cancel();
                mMorphAnim = null;
            }
            setWindowTouchable(false);
            if (mRoot.getVisibility() != View.GONE && !mHiding) {
                mHiding = true;
                mRoot.animate().cancel();
                mRoot.animate().alpha(0f).scaleX(0.86f).scaleY(0.86f)
                        .setDuration(150L).setInterpolator(MORPH_INTERP)
                        .withEndAction(() -> {
                            mHiding = false;
                            if (resolveMode() == MODE_HIDDEN) {
                                mRoot.setVisibility(View.GONE);
                                mPill.removeAllViews();
                                updateWindowBounds(dp(1), dp(1), resolveTopAnchorPx(false), false);
                            }
                        }).start();
            } else if (mRoot.getVisibility() == View.GONE) {
                mHiding = false;
                updateWindowBounds(dp(1), dp(1), resolveTopAnchorPx(false), false);
            }
            return;
        }

        // Cancel any pending hide animation immediately so a new event is never wiped out.
        if (mHiding) {
            mHiding = false;
            mRoot.animate().cancel();
            mRoot.setAlpha(1f);
            mRoot.setScaleX(1f);
            mRoot.setScaleY(1f);
        }

        DisplayMetrics dm = new DisplayMetrics();
        if (mWm != null && mWm.getDefaultDisplay() != null) {
            mWm.getDefaultDisplay().getRealMetrics(dm);
        }
        int screenW = dm.widthPixels > 0 ? dm.widthPixels : dp(360);
        int maxExpandedW = Math.min(dp(344), Math.max(dp(260), screenW - dp(24)));
        // Safe horizontal corridor between left clock+icon (~92dp) and right alarm+signal+wifi+batt (~102dp).
        int maxStatusCorridorW = Math.max(dp(156), Math.min(dp(212), screenW - dp(196)));

        int targetW, targetH;
        float targetRadius;
        int targetY;
        String sig;

        if (mode == MODE_MEDIA) {
            if (mExpanded) {
                targetW = maxExpandedW;
                targetH = dp(146);
                targetRadius = dp(32);
                targetY = resolveTopAnchorPx(true);
            } else {
                targetW = Math.min(maxExpandedW, dp(204));
                targetH = dp(34);
                targetRadius = dp(17);
                targetY = resolveTopAnchorPx(false);
            }
            sig = "M|" + mExpanded + "|" + mMediaPlaying + "|" + mMediaTitle + "|" + mMediaArtist;
        } else if (mode == MODE_CHARGING) {
            targetW = Math.min(maxExpandedW, dp(208));
            targetH = dp(34);
            targetRadius = dp(17);
            targetY = resolveTopAnchorPx(false);
            sig = "C|" + mBatteryPct;
        } else if (mode == MODE_NOTIF) {
            if (mExpanded) {
                targetW = maxExpandedW;
                targetH = dp(132);
                targetRadius = dp(28);
                targetY = resolveTopAnchorPx(true);
            } else {
                targetW = Math.min(maxExpandedW, dp(264));
                targetH = dp(46);
                targetRadius = dp(23);
                targetY = resolveTopAnchorPx(false);
            }
            sig = "N|" + mExpanded + "|" + mAlertKey + "|" + mAlertTitle + "|" + mAlertText;
        } else {
            targetW = Math.min(maxExpandedW, dp(232));
            targetH = dp(34);
            targetRadius = dp(17);
            targetY = resolveTopAnchorPx(false);
            sig = "O|" + mOngoingKey + "|" + mOngoingKind + "|" + mOngoingProgress + "|" + mOngoingTitle;
        }

        boolean needRebuild = mode != mLastMode || mExpanded != mLastExpanded || !sig.equals(mLastContentSig);
        mLastMode = mode;
        mLastExpanded = mExpanded;
        mLastContentSig = sig;

        if (needRebuild) {
            rebuildContent(mode);
        }

        boolean wasGone = mRoot.getVisibility() != View.VISIBLE;
        if (wasGone) {
            if (mMorphAnim != null) {
                mMorphAnim.cancel();
                mMorphAnim = null;
            }
            updateWindowBounds(targetW, targetH, targetY, true);
            applyPillSize(targetW, targetH, targetRadius);
            mRoot.setVisibility(View.VISIBLE);
            mRoot.setPivotX(targetW / 2f);
            mRoot.setPivotY(0f);
            mRoot.setAlpha(0f);
            mRoot.setScaleX(0.84f);
            mRoot.setScaleY(0.84f);
            mRoot.animate().cancel();
            mRoot.animate().alpha(1f).scaleX(1f).scaleY(1f)
                    .setDuration(220L).setInterpolator(MORPH_INTERP).start();
        } else {
            mRoot.animate().cancel();
            mRoot.setAlpha(1f);
            mRoot.setScaleX(1f);
            mRoot.setScaleY(1f);
            animateMorph(targetW, targetH, targetRadius, targetY);
        }
    }

    private void animateMorph(int targetW, int targetH, float targetRadius, int targetY) {
        if (targetW == mCurW && targetH == mCurH
                && Math.abs(targetRadius - mCurRadius) < 0.5f && mLp.y == targetY) {
            updateWindowBounds(targetW, targetH, targetY, true);
            return;
        }
        if (mMorphAnim != null) {
            mMorphAnim.cancel();
            mMorphAnim = null;
        }
        final int startW = mCurW > 0 ? mCurW : targetW;
        final int startH = mCurH > 0 ? mCurH : targetH;
        final float startR = mCurRadius > 0f ? mCurRadius : targetRadius;

        // Resize the WindowManager surface ONCE to hold the max envelope during the morph,
        // animate mPill purely on GPU, then shrink the window ONCE on completion.
        int envelopeW = Math.max(startW, targetW);
        int envelopeH = Math.max(startH, targetH);
        updateWindowBounds(envelopeW, envelopeH, targetY, true);

        mMorphAnim = ValueAnimator.ofFloat(0f, 1f);
        mMorphAnim.setDuration(240L);
        mMorphAnim.setInterpolator(MORPH_INTERP);
        mMorphAnim.addUpdateListener(anim -> {
            float f = (Float) anim.getAnimatedValue();
            int w = Math.round(startW + (targetW - startW) * f);
            int h = Math.round(startH + (targetH - startH) * f);
            float r = startR + (targetRadius - startR) * f;
            applyPillSize(w, h, r);
        });
        mMorphAnim.addListener(new AnimatorListenerAdapter() {
            private boolean mCancelled = false;

            @Override
            public void onAnimationCancel(Animator animation) {
                mCancelled = true;
            }

            @Override
            public void onAnimationEnd(Animator animation) {
                if (mCancelled || resolveMode() == MODE_HIDDEN) return;
                applyPillSize(targetW, targetH, targetRadius);
                updateWindowBounds(targetW, targetH, targetY, true);
            }
        });
        mMorphAnim.start();
    }

    private void rebuildContent(int mode) {
        mPill.removeAllViews();
        if (mode == MODE_MEDIA) {
            if (mExpanded) buildExpandedMedia(); else buildCompactMedia();
        } else if (mode == MODE_CHARGING) {
            buildChargingPill();
        } else if (mode == MODE_NOTIF) {
            if (mExpanded) buildExpandedNotif(); else buildCompactNotif();
        } else if (mode == MODE_ONGOING) {
            buildOngoingPill();
        }
    }

    private void buildCompactMedia() {
        LinearLayout row = new LinearLayout(mCtx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(7), 0, dp(9), 0);

        ImageView art = new ImageView(mCtx);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        art.setClipToOutline(true);
        art.setOutlineProvider(roundRectOutline(dp(5)));
        if (mMediaArt != null && !mMediaArt.isRecycled()) {
            art.setImageBitmap(mMediaArt);
        } else {
            Drawable d = mCtx.getDrawable(R.drawable.ic_ios_cc_play);
            if (d != null) { d = d.mutate(); d.setColorFilter(0xFF30D158, PorterDuff.Mode.SRC_IN); }
            art.setImageDrawable(d);
        }
        row.addView(art, new LinearLayout.LayoutParams(dp(18), dp(18)));

        View spacer = new View(mCtx);
        row.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        LinearLayout bars = new LinearLayout(mCtx);
        bars.setOrientation(LinearLayout.HORIZONTAL);
        bars.setGravity(Gravity.CENTER_VERTICAL);
        int[] heights = {dp(6), dp(12), dp(8)};
        for (int h : heights) {
            View bar = new View(mCtx);
            GradientDrawable bd = new GradientDrawable();
            bd.setColor(mMediaPlaying ? 0xFF30D158 : 0xFFA1A1AA);
            bd.setCornerRadius(dp(1.5f));
            bar.setBackground(bd);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(2.4f), h);
            blp.leftMargin = dp(2f);
            bars.addView(bar, blp);
        }
        row.addView(bars);
        mPill.addView(row, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void buildExpandedMedia() {
        LinearLayout col = new LinearLayout(mCtx);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(16), dp(16), dp(16), dp(12));

        LinearLayout top = new LinearLayout(mCtx);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        ImageView art = new ImageView(mCtx);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        art.setClipToOutline(true);
        art.setOutlineProvider(roundRectOutline(dp(12)));
        if (mMediaArt != null && !mMediaArt.isRecycled()) {
            art.setImageBitmap(mMediaArt);
        } else {
            art.setBackgroundColor(0xFF1C1C1E);
            art.setImageResource(R.drawable.ic_ios_cc_play);
        }
        LinearLayout.LayoutParams artLp = new LinearLayout.LayoutParams(dp(48), dp(48));
        artLp.rightMargin = dp(12);
        top.addView(art, artLp);

        LinearLayout meta = new LinearLayout(mCtx);
        meta.setOrientation(LinearLayout.VERTICAL);
        TextView title = makeLabel(mMediaTitle.isEmpty() ? "Playing" : mMediaTitle, 14.5f, 0xFFFFFFFF, true);
        TextView artist = makeLabel(mMediaArtist, 12.5f, 0xC8FFFFFF, false);
        meta.addView(title);
        if (!mMediaArtist.isEmpty()) meta.addView(artist);
        top.addView(meta, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        col.addView(top);

        LinearLayout controls = new LinearLayout(mCtx);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        controls.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams ctrlLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
        ctrlLp.topMargin = dp(10);

        controls.addView(makeMediaBtn(R.drawable.ic_ios_cc_prev, "Previous track", () -> {
            if (mActiveMedia != null) mActiveMedia.getTransportControls().skipToPrevious();
        }));
        controls.addView(makeMediaBtn(mMediaPlaying ? R.drawable.ic_ios_cc_pause : R.drawable.ic_ios_cc_play,
                mMediaPlaying ? "Pause playback" : "Play media", () -> {
            if (mActiveMedia != null) {
                if (mMediaPlaying) mActiveMedia.getTransportControls().pause();
                else mActiveMedia.getTransportControls().play();
            }
        }));
        controls.addView(makeMediaBtn(R.drawable.ic_ios_cc_next, "Next track", () -> {
            if (mActiveMedia != null) mActiveMedia.getTransportControls().skipToNext();
        }));
        col.addView(controls, ctrlLp);

        mPill.addView(col, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private ImageView makeMediaBtn(int resId, String desc, Runnable action) {
        ImageView iv = new ImageView(mCtx);
        iv.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        iv.setContentDescription(desc);
        iv.setPadding(dp(12), dp(10), dp(12), dp(10));
        Drawable d = mCtx.getDrawable(resId);
        if (d != null) { d = d.mutate(); d.setColorFilter(0xFFFFFFFF, PorterDuff.Mode.SRC_IN); }
        iv.setImageDrawable(d);
        iv.setClickable(true);
        iv.setFocusable(true);
        iv.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            action.run();
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(56), dp(46));
        lp.leftMargin = dp(10);
        lp.rightMargin = dp(10);
        iv.setLayoutParams(lp);
        return iv;
    }

    private void buildChargingPill() {
        LinearLayout row = new LinearLayout(mCtx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), 0, dp(10), 0);

        TextView label = makeLabel("Charging", 11.5f, 0xFFFFFFFF, true);
        row.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView pct = makeLabel(mBatteryPct + "%", 11.5f, 0xFF30D158, true);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.rightMargin = dp(4);
        row.addView(pct, plp);

        ImageView bolt = new ImageView(mCtx);
        Drawable d = mCtx.getDrawable(R.drawable.ic_luma_island_bolt);
        if (d != null) { d = d.mutate(); d.setColorFilter(0xFF30D158, PorterDuff.Mode.SRC_IN); }
        bolt.setImageDrawable(d);
        bolt.setContentDescription("Charging");
        row.addView(bolt, new LinearLayout.LayoutParams(dp(13), dp(13)));

        mPill.addView(row, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void buildCompactNotif() {
        LinearLayout row = new LinearLayout(mCtx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), 0, dp(14), 0);

        ImageView icon = new ImageView(mCtx);
        icon.setScaleType(ImageView.ScaleType.CENTER_CROP);
        icon.setClipToOutline(true);
        icon.setOutlineProvider(roundRectOutline(dp(7)));
        if (mAlertIcon != null) icon.setImageDrawable(mAlertIcon);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(24), dp(24));
        ilp.rightMargin = dp(10);
        row.addView(icon, ilp);

        LinearLayout textCol = new LinearLayout(mCtx);
        textCol.setOrientation(LinearLayout.VERTICAL);
        textCol.addView(makeLabel(mAlertTitle != null ? mAlertTitle : "", 12.5f, 0xFFFFFFFF, true));
        if (!TextUtils.isEmpty(mAlertText)) {
            textCol.addView(makeLabel(mAlertText, 11.5f, 0xC8FFFFFF, false));
        }
        row.addView(textCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        mPill.addView(row, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void buildExpandedNotif() {
        LinearLayout col = new LinearLayout(mCtx);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(16), dp(14), dp(16), dp(12));

        LinearLayout top = new LinearLayout(mCtx);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        ImageView icon = new ImageView(mCtx);
        icon.setScaleType(ImageView.ScaleType.CENTER_CROP);
        icon.setClipToOutline(true);
        icon.setOutlineProvider(roundRectOutline(dp(10)));
        if (mAlertIcon != null) icon.setImageDrawable(mAlertIcon);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(36), dp(36));
        ilp.rightMargin = dp(12);
        top.addView(icon, ilp);

        LinearLayout textCol = new LinearLayout(mCtx);
        textCol.setOrientation(LinearLayout.VERTICAL);
        textCol.addView(makeLabel(mAlertTitle != null ? mAlertTitle : "", 14f, 0xFFFFFFFF, true));
        TextView body = new TextView(mCtx);
        body.setText(mAlertText != null ? mAlertText : "");
        body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        body.setTextColor(0xD8FFFFFF);
        body.setMaxLines(2);
        body.setEllipsize(TextUtils.TruncateAt.END);
        textCol.addView(body);
        top.addView(textCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        col.addView(top);

        LinearLayout btns = new LinearLayout(mCtx);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(40));
        blp.topMargin = dp(10);
        btns.addView(makeActionChip("Open", true, this::onPillTap));
        View gap = new View(mCtx);
        btns.addView(gap, new LinearLayout.LayoutParams(dp(8), 1));
        btns.addView(makeActionChip("Dismiss", false, () -> {
            clearAlert();
            mExpanded = false;
            refreshState();
        }));
        col.addView(btns, blp);

        mPill.addView(col, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private TextView makeActionChip(String text, boolean primary, Runnable onClick) {
        TextView tv = makeLabel(text, 13f, primary ? 0xFF111216 : 0xFFFFFFFF, true);
        tv.setGravity(Gravity.CENTER);
        tv.setContentDescription(text);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(primary ? 0xFFE8ECF2 : 0xFF26282E);
        bg.setCornerRadius(dp(14));
        tv.setBackground(bg);
        tv.setClickable(true);
        tv.setFocusable(true);
        tv.setOnClickListener(v -> onClick.run());
        tv.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        return tv;
    }

    private void buildOngoingPill() {
        LinearLayout row = new LinearLayout(mCtx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(9), 0, dp(10), 0);

        int iconRes = mOngoingKind == 1 ? R.drawable.ic_luma_island_clock
                : (mOngoingKind == 2 ? R.drawable.ic_luma_island_download : R.drawable.ic_luma_island_notification);
        int tint = mOngoingKind == 3 ? 0xFF30D158 : (mOngoingKind == 1 ? 0xFFFF9F0A : 0xFF0A84FF);
        ImageView iv = new ImageView(mCtx);
        Drawable d = mCtx.getDrawable(iconRes);
        if (d != null) { d = d.mutate(); d.setColorFilter(tint, PorterDuff.Mode.SRC_IN); }
        iv.setImageDrawable(d);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(15), dp(15));
        ilp.rightMargin = dp(6);
        row.addView(iv, ilp);

        TextView title = makeLabel(mOngoingTitle != null ? mOngoingTitle : "", 11.5f, 0xFFFFFFFF, true);
        row.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (mOngoingProgress >= 0) {
            TextView pct = makeLabel(mOngoingProgress + "%", 11.5f, tint, true);
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            plp.leftMargin = dp(6);
            row.addView(pct, plp);
        }
        mPill.addView(row, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private TextView makeLabel(String text, float sp, int color, boolean bold) {
        TextView tv = new TextView(mCtx);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTextColor(color);
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        tv.setIncludeFontPadding(false);
        tv.setTypeface(Typeface.create(bold ? "sans-serif-medium" : "sans-serif",
                bold ? Typeface.BOLD : Typeface.NORMAL));
        return tv;
    }

    private static ViewOutlineProvider roundRectOutline(final int radiusPx) {
        return new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radiusPx);
            }
        };
    }

    private int dp(float v) {
        return Math.round(v * mDensity);
    }
}

