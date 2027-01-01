package com.android.systemui.qs.ios;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.KeyguardManager;
import android.app.Notification;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.PixelFormat;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.os.UserHandle;
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.WindowManager;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.android.internal.graphics.ColorUtils;
import com.android.internal.statusbar.NotificationVisibility;
import com.android.systemui.Dependency;
import com.android.systemui.R;
import com.android.systemui.SysUiServiceProvider;
import com.android.systemui.statusbar.BlurUtils;
import com.android.systemui.statusbar.notification.NotificationEntryListener;
import com.android.systemui.statusbar.notification.NotificationEntryManager;
import com.android.systemui.statusbar.notification.NotificationInterruptionStateProvider;
import com.android.systemui.statusbar.notification.collection.NotificationEntry;
import com.android.systemui.statusbar.phone.StatusBar;
import com.android.systemui.statusbar.policy.HeadsUpManager;
import com.android.systemui.statusbar.policy.OnHeadsUpChangedListener;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * The Dynamic Island window: decides which capsule is on top, places it and handles touches.
 *
 * <p>The window is as small as the capsule, or as the larger of the two sizes while it morphs, so
 * a morph never needs a window update per frame. Sizes live in {@link LumaIslandGeometry},
 * content in {@link LumaIslandViews} and the sources of events in {@link LumaIslandMonitors} and
 * {@link LumaIslandNotifications}. Everything here runs on the main thread.
 */
public final class LumaDynamicIslandController
        implements LumaGlassConfig.Listener, LumaIslandMonitors.Host {
    private static final String TAG = "LumaDynamicIsland";
    private static final PathInterpolator MORPH = new PathInterpolator(0.22f, 1f, 0.36f, 1f);
    private static final int MAX_EVENTS = 4;
    private static final long DELIVERY_GRACE_MS = 5000;
    private static final int CALL_GREEN = 0xff30d158;

    private static LumaDynamicIslandController sInstance;

    private final Context mContext;
    private final WindowManager mWindowManager;
    private final KeyguardManager mKeyguard;
    private final PowerManager mPower;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final LumaGlassConfig mConfig;
    private final LumaIslandSettings mSettings;
    private final LumaIslandGeometry mSize;
    private final LumaIslandViews mViews;
    private final LumaIslandMonitors mMonitors;
    private final LumaIslandNotifications mClassifier;
    private final LumaIslandCalls mCalls;
    private final NotificationEntryManager mEntryManager;
    private final HeadsUpManager mHeadsUp;
    private final MediaSessionManager mSessions;

    private final FrameLayout mRoot;
    private final FrameLayout mPill;
    private final GradientDrawable mPillBackground = new GradientDrawable();
    private final BlurUtils mBlur;
    private final WindowManager.LayoutParams mLp;
    private boolean mAttached;

    // State of the phone.
    private boolean mScreenOn;
    private boolean mShadeOpen;
    private boolean mFullscreen;
    private boolean mVolumeDialogShowing;
    private boolean mIslandOn;
    private boolean mGlassOn;

    // Capsules. Events are timed and the newest is first; live activities end with their source.
    private final List<LumaCapsule> mEvents = new ArrayList<>();
    private final List<LumaCapsule> mLive = new ArrayList<>();
    private LumaCapsule mMedia;
    /** Key of the capsule the user opened. Bound to the key, so no other capsule opens with it. */
    private String mExpandedKey;
    private LumaCapsule mShown;
    /** Keys of the ringing calls whose heads-ups were replaced by the island, newest last. */
    private final List<String> mRinging = new ArrayList<>();
    private long mShownSince;
    private final Runnable mTick = this::tick;

    // What the window currently shows.
    private boolean mVisible;
    private LumaIslandGeometry.Place mPlace;
    private String mSignature = "";
    private String mContentKey = "";
    private LumaIslandCallCard mCallCard;
    private int mPillWidth;
    private int mPillHeight;
    private int mPillTop;
    private float mPillRadius;
    private ValueAnimator mMorph;
    private final List<View> mHiddenIcons = new ArrayList<>();

    // Touch.
    private float mDownX;
    private float mDownY;
    private long mDownTime;
    private boolean mSwiped;
    /** The user is pulling down the shade with a finger that started on the island. */
    private boolean mForwarding;

    private MediaController mController;

    private final MediaController.Callback mMediaCallback = new MediaController.Callback() {
        @Override
        public void onPlaybackStateChanged(@Nullable PlaybackState state) {
            selectMedia(activeSessions());
        }

        @Override
        public void onMetadataChanged(@Nullable MediaMetadata metadata) {
            selectMedia(activeSessions());
        }
    };

    /** The running controller, or null before the status bar was created. */
    public static LumaDynamicIslandController current() {
        return sInstance;
    }

    public LumaDynamicIslandController(Context context, NotificationEntryManager entryManager) {
        mContext = context;
        mWindowManager = context.getSystemService(WindowManager.class);
        mKeyguard = context.getSystemService(KeyguardManager.class);
        mPower = context.getSystemService(PowerManager.class);
        mSessions = context.getSystemService(MediaSessionManager.class);
        mScreenOn = mPower.isInteractive();
        mConfig = IosLiquidGlassEngine.get(context).getConfig();
        mSettings = new LumaIslandSettings(context, mHandler, this::onSettingsChanged);
        mSize = new LumaIslandGeometry(context, mWindowManager);
        mViews = new LumaIslandViews(context, mSize);
        mClassifier = new LumaIslandNotifications(context, mSettings);
        mCalls = new LumaIslandCalls(context, mHandler, this::refresh, this::updateCallCard);
        mMonitors = new LumaIslandMonitors(context, mHandler, mSettings, this);
        mEntryManager = entryManager;
        mHeadsUp = SysUiServiceProvider.getComponent(context, HeadsUpManager.class);
        mBlur = new BlurUtils(context);

        mPill = new FrameLayout(context);
        mPillBackground.setOrientation(GradientDrawable.Orientation.TL_BR);
        mPill.setBackground(mPillBackground);
        mPill.setClipToOutline(true);
        mPill.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), mPillRadius);
            }
        });
        mPill.setFocusable(true);
        mPill.setOnTouchListener(this::onPillTouch);
        mPill.setOnClickListener(v -> open());
        mPill.setOnLongClickListener(v -> onLongPress());
        mPill.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> updateBlur());

        mRoot = new FrameLayout(context);
        // Positions are physical: the camera does not move with the writing direction.
        mRoot.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        mRoot.addView(mPill, new FrameLayout.LayoutParams(1, 1,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        mRoot.setOnTouchListener((v, event) -> {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_OUTSIDE || action == MotionEvent.ACTION_DOWN) {
                // A ringing call stays, like the heads-up it replaces. Swiping up closes it.
                LumaCapsule ringing = ringing();
                if (ringing == null || !ringing.key.equals(mExpandedKey)) collapse();
            }
            return action == MotionEvent.ACTION_DOWN;
        });
        mRoot.setVisibility(View.GONE);

        mLp = new WindowManager.LayoutParams(1, 1,
                WindowManager.LayoutParams.TYPE_STATUS_BAR_PANEL,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
                PixelFormat.TRANSLUCENT);
        mLp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        mLp.setTitle("Luma Dynamic Island");
        mLp.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        try {
            mWindowManager.addView(mRoot, mLp);
            mAttached = true;
        } catch (RuntimeException e) {
            Log.w(TAG, "Cannot add the island window", e);
        }

        sInstance = this;
        mIslandOn = mConfig.isIslandEnabled();
        mGlassOn = IosLiquidGlassEngine.get(context).isNativeLiveBlurEnabled();
        mConfig.addListener(this);
        watchPhone();
        watchNotifications();
        watchMedia();
        mMonitors.start();
        mMonitors.setInUse(isInUse());
        rescan();
    }

    // ---- calls from the status bar and the volume dialog ----

    /** Whether the island takes the charging feedback instead of a full-screen animation. */
    public boolean isActiveForCharging() {
        return canShow() && mSettings.isOn(LumaIslandSettings.CHARGING);
    }

    public void triggerChargingPulse(int batteryLevel) {
        mHandler.post(() -> mMonitors.showCharging(batteryLevel));
    }

    /**
     * Whether a notification must not peek, because a ringing call is shown in the same place.
     * A heads-up of a call ranks above the others as well.
     */
    public boolean suppressesHeadsUp(NotificationEntry entry) {
        return mVisible && ringing() != null && !isUrgent(entry);
    }

    /**
     * Hands over the ringing calls that have a full-screen intent. The caller launches it, as it
     * does for the heads-ups that the island replaced.
     */
    public List<NotificationEntry> takeCallsToEscalate() {
        List<NotificationEntry> calls = new ArrayList<>();
        for (String key : new ArrayList<>(mRinging)) {
            NotificationEntry entry = mEntryManager.getNotificationData().get(key);
            if (!isIncoming(key) || entry == null || mHeadsUp.isAlerting(key)
                    || entry.notification.getNotification().fullScreenIntent == null) {
                continue;
            }
            calls.add(entry);
            mRinging.remove(key);
            if (key.equals(mExpandedKey)) mExpandedKey = null;
        }
        if (!calls.isEmpty()) mHandler.post(this::refresh);
        return calls;
    }

    public void setFullscreen(boolean fullscreen) {
        if (mFullscreen == fullscreen) return;
        mFullscreen = fullscreen;
        if (fullscreen && ringing() == null) mExpandedKey = null;
        refresh();
    }

    public void setShadeExpanded(boolean expanded) {
        if (mShadeOpen == expanded) return;
        mShadeOpen = expanded;
        if (expanded) {
            // Everything recent is visible in the shade, only reminders are still worth showing.
            if (ringing() == null) mExpandedKey = null;
            dropEvents(LumaCapsule.NOTICE);
        }
        refresh();
    }

    /** While the volume dialog is open it is the feedback; the island stays out of its way. */
    public void setVolumeDialogShowing(boolean showing) {
        mVolumeDialogShowing = showing;
        if (showing) remove(LumaIslandMonitors.KEY_VOLUME);
    }

    /**
     * Shows the volume of a stream in the island.
     *
     * @param onGone runs once when the capsule is gone; not called if this returns false
     * @return false if the island cannot show it, so that the caller has to
     */
    public boolean showVolume(int stream, Runnable onGone) {
        if (mVolumeDialogShowing || !canShow() || ringing() != null
                || !mSettings.isOn(LumaIslandSettings.VOLUME)
                || mExpandedKey != null
                && !mExpandedKey.equals(LumaIslandMonitors.KEY_VOLUME)) {
            return false;
        }
        LumaCapsule c = mMonitors.volume(stream);
        if (c == null) return false;
        c.onGone = onGone;
        post(c);
        return true;
    }

    @Override
    public void showVolume(int stream) {
        showVolume(stream, null);
    }

    @Override
    public void onGlassConfigChanged(boolean blurChanged) {
        mHandler.post(() -> {
            // The tint slider reports every step; most glass options do not concern the island.
            boolean island = mConfig.isIslandEnabled();
            boolean glass = IosLiquidGlassEngine.get(mContext).isNativeLiveBlurEnabled();
            boolean islandChanged = island != mIslandOn;
            boolean glassChanged = glass != mGlassOn;
            mIslandOn = island;
            mGlassOn = glass;
            if (islandChanged) {
                onSettingsChanged();
            } else if (glassChanged) {
                mSignature = "";
                refresh();
            }
        });
    }

    // ---- sources ----

    private void onSettingsChanged() {
        mMonitors.onSettingsChanged();
        for (LumaCapsule c : new ArrayList<>(mEvents)) {
            if (!mSettings.isOn(c.setting) || !mConfig.isIslandEnabled()) remove(c.key);
        }
        mSignature = "";
        selectMedia(activeSessions());
        rescan();
    }

    private void watchPhone() {
        IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_USER_PRESENT);
        filter.addAction(Intent.ACTION_CONFIGURATION_CHANGED);
        filter.addAction(Intent.ACTION_USER_SWITCHED);
        filter.addAction(Intent.ACTION_LOCALE_CHANGED);
        mContext.registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                switch (String.valueOf(intent.getAction())) {
                    case Intent.ACTION_SCREEN_OFF:
                        mScreenOn = false;
                        mExpandedKey = null;
                        // Codes and message texts do not survive the lock.
                        dropEvents(LumaCapsule.NOTICE);
                        break;
                    case Intent.ACTION_SCREEN_ON:
                    case Intent.ACTION_USER_PRESENT:
                        mScreenOn = true;
                        break;
                    case Intent.ACTION_USER_SWITCHED:
                        mExpandedKey = null;
                        dropEvents(-1);
                        mSettings.load();
                        mMonitors.onSettingsChanged();
                        selectMedia(activeSessions());
                        rescan();
                        break;
                    case Intent.ACTION_LOCALE_CHANGED:
                        rescan();
                        break;
                    default:
                        if (isLandscape() && ringing() == null) mExpandedKey = null;
                        mSignature = "";
                        break;
                }
                mMonitors.setInUse(isInUse());
                refresh();
            }
        }, filter, null, mHandler);
        if (mHeadsUp != null) {
            mHeadsUp.addListener(new OnHeadsUpChangedListener() {
                @Override
                public void onHeadsUpPinnedModeChanged(boolean inPinnedMode) {
                    if (inPinnedMode && ringing() == null) mExpandedKey = null;
                    refresh();
                }

                @Override
                public void onHeadsUpPinned(NotificationEntry entry) {
                    // The capsule of a new notification is created right after this.
                    mHandler.post(() -> {
                        takeOverRinging(entry);
                        refresh();
                    });
                }
            });
        }
        View window = statusBarWindow();
        if (window != null) {
            // The clock or an icon may grow into the capsule while it is shown.
            window.getViewTreeObserver().addOnGlobalLayoutListener(() -> {
                if (mVisible && mPlace != null && !mForwarding) refresh();
            });
        }
    }

    private void watchNotifications() {
        if (mEntryManager == null) return;
        mEntryManager.addNotificationEntryListener(new NotificationEntryListener() {
            @Override
            public void onNotificationAdded(@NonNull NotificationEntry entry) {
                onNotification(entry, true);
            }

            @Override
            public void onPostEntryUpdated(@NonNull NotificationEntry entry) {
                onNotification(entry, false);
            }

            @Override
            public void onEntryRemoved(NotificationEntry entry,
                    @Nullable NotificationVisibility visibility, boolean removedByUser) {
                if (entry == null) return;
                remove("message:" + entry.key);
                LumaCapsule live = find(entry.key);
                long grace = SystemClock.elapsedRealtime() + DELIVERY_GRACE_MS;
                if (live != null && LumaIslandNotifications.isDelivery(live) && !removedByUser) {
                    // Delivery apps replace their notification by removing it first.
                    live.validUntil = Math.min(live.validUntil, grace);
                    live.ending = true;
                    refresh();
                } else if (live == null || live.validUntil == 0 || removedByUser
                        || live.validUntil > grace) {
                    // A capsule that just says "Done" ends by itself.
                    remove(entry.key);
                }
            }
        });
    }

    private void onNotification(NotificationEntry entry, boolean isNew) {
        if (!mConfig.isIslandEnabled()) return;
        LumaCapsule known = find(entry.key);
        LumaCapsule live = classify(entry, known != null);
        if (live != null) {
            putLive(live, known);
            refresh();
            return;
        }
        if (known != null) remove(entry.key);
        LumaCapsule message = mClassifier.code(entry);
        if (message == null && isNew && canShow() && !willPeek(entry)) {
            message = mClassifier.alert(entry);
        }
        if (message != null) post(message);
    }

    private LumaCapsule classify(NotificationEntry entry, boolean known) {
        LumaIslandCalls.Call before = mCalls.get(entry.key);
        LumaCapsule c = mClassifier.live(entry, known);
        LumaIslandCalls.Call call = null;
        if (c != null) call = mCalls.update(entry, c);
        else mCalls.remove(entry.key);
        if (call != null) {
            c.call = true;
            c.accent = CALL_GREEN;
        }
        boolean wasRinging = before != null && before.incoming;
        boolean wasOpen = entry.key.equals(mExpandedKey);
        if (wasRinging && (call == null || !call.incoming) && wasOpen) {
            // Answered: the call screen opens, the island becomes small.
            mExpandedKey = null;
        }
        if (!isIncoming(entry.key)) stopRinging(entry.key, wasOpen);
        return c;
    }

    private boolean isIncoming(String key) {
        LumaIslandCalls.Call call = mCalls.get(key);
        return call != null && call.incoming;
    }

    /** The newest ringing call the island shows instead of a heads-up, or null. */
    private LumaCapsule ringing() {
        for (int i = mRinging.size() - 1; i >= 0; i--) {
            LumaCapsule c = isIncoming(mRinging.get(i)) ? find(mRinging.get(i)) : null;
            if (c != null) return c;
        }
        return null;
    }

    /** If the card of the call was open, the card of another call that still rings follows. */
    private void stopRinging(String key, boolean wasOpen) {
        if (!mRinging.remove(key) || !wasOpen) return;
        LumaCapsule next = ringing();
        if (next != null) mExpandedKey = next.key;
    }

    /** Calls and everything else that may open full screen, like alarms. */
    private static boolean isUrgent(NotificationEntry entry) {
        Notification n = entry.notification.getNotification();
        return n.fullScreenIntent != null || Notification.CATEGORY_CALL.equals(n.category);
    }

    /** Whether an urgent heads-up is on screen that is not the one with this key. */
    private boolean hasUrgentHeadsUp(@Nullable String exceptKey) {
        return mHeadsUp != null && mHeadsUp.getAllEntries().anyMatch(
                e -> e.isRowPinned() && !e.key.equals(exceptKey) && isUrgent(e));
    }

    /** Replaces the heads-up of an incoming call, if the card can do all that it offers. */
    private void takeOverRinging(NotificationEntry entry) {
        LumaIslandCalls.Call call = mCalls.get(entry.key);
        if (call == null || !call.complete || call.hidden || find(entry.key) == null
                || !mHeadsUp.isAlerting(entry.key) || !mAttached || !mConfig.isIslandEnabled()
                || !isInUse() || mShadeOpen) {
            return;
        }
        // It would hide the card, so the call keeps its place among the heads-ups.
        if (hasUrgentHeadsUp(entry.key)) return;
        boolean again = mRinging.contains(entry.key);
        // A full-screen app keeps the heads-up, unless the island already rings.
        if (mFullscreen && !again) return;
        if (!again) {
            mRinging.add(entry.key);
            mExpandedKey = entry.key;
        }
        mHeadsUp.removeNotification(entry.key, true /* releaseImmediately */);
        refresh();
        if (!again && mVisible) mPill.announceForAccessibility(mPill.getContentDescription());
    }

    /** A heads-up notification already announces itself over the same place. */
    private static boolean willPeek(NotificationEntry entry) {
        return Dependency.get(NotificationInterruptionStateProvider.class).shouldHeadsUp(entry);
    }

    private void putLive(LumaCapsule c, LumaCapsule known) {
        int index = known == null ? -1 : mLive.indexOf(known);
        if (index >= 0) {
            c.startedAt = known.startedAt;
            if (c.validUntil != 0 && known.validUntil != 0 && !known.ending
                    && known.right.equals(c.right)) {
                // Repeating the same state must not extend the life of the capsule forever.
                c.validUntil = Math.min(c.validUntil, known.validUntil);
            }
            mLive.set(index, c);
        } else {
            c.startedAt = SystemClock.elapsedRealtime();
            mLive.add(0, c);
        }
    }

    /** Rebuilds the running activities from the notifications that are there now. */
    private void rescan() {
        List<LumaCapsule> old = new ArrayList<>(mLive);
        mLive.clear();
        mCalls.clear();
        if (mConfig.isIslandEnabled() && mEntryManager != null) {
            for (NotificationEntry entry
                    : mEntryManager.getNotificationData().getActiveNotifications()) {
                LumaCapsule known = null;
                for (LumaCapsule c : old) {
                    if (c.key.equals(entry.key)) known = c;
                }
                LumaCapsule c = classify(entry, known != null);
                if (c == null) continue;
                putLive(c, null);
                if (known != null) c.startedAt = known.startedAt;
            }
        }
        refresh();
    }

    @Override
    public void onPackageAdded(String packageName) {
        for (LumaCapsule c : mLive) {
            if (!LumaIslandSettings.PLAY_STORE.equals(c.setting)) continue;
            try {
                PackageManager pm = mContext.getPackageManager();
                CharSequence label = pm.getApplicationLabel(
                        pm.getApplicationInfo(packageName, 0));
                if (!c.title.contentEquals(label)) continue;
            } catch (PackageManager.NameNotFoundException e) {
                return;
            }
            c.right = mClassifier.installedText();
            c.level = -1;
            c.validUntil = SystemClock.elapsedRealtime() + 2500;
            refresh();
            return;
        }
    }

    // ---- media ----

    private void watchMedia() {
        try {
            mSessions.addOnActiveSessionsChangedListener(this::selectMedia, null, mHandler);
        } catch (SecurityException e) {
            Log.w(TAG, "No access to media sessions", e);
            return;
        }
        selectMedia(activeSessions());
    }

    private List<MediaController> activeSessions() {
        try {
            return mSessions.getActiveSessions(null);
        } catch (SecurityException e) {
            return null;
        }
    }

    private static boolean isPlaying(MediaController controller) {
        PlaybackState state = controller.getPlaybackState();
        if (state == null) return false;
        switch (state.getState()) {
            case PlaybackState.STATE_PLAYING:
            case PlaybackState.STATE_BUFFERING:
            // Between two tracks the capsule must not blink.
            case PlaybackState.STATE_SKIPPING_TO_NEXT:
            case PlaybackState.STATE_SKIPPING_TO_PREVIOUS:
            case PlaybackState.STATE_SKIPPING_TO_QUEUE_ITEM:
                return true;
            default:
                return false;
        }
    }

    private void selectMedia(List<MediaController> controllers) {
        MediaController best = null;
        if (controllers != null) {
            for (MediaController c : controllers) {
                if (isPlaying(c)) {
                    best = c;
                    break;
                }
                // Keep the paused player, so that its opened controls stay usable.
                if (mController != null
                        && c.getSessionToken().equals(mController.getSessionToken())) {
                    best = c;
                }
            }
        }
        if (mController == null || best == null
                || !best.getSessionToken().equals(mController.getSessionToken())) {
            if (mController != null) mController.unregisterCallback(mMediaCallback);
            mController = best;
            if (best != null) best.registerCallback(mMediaCallback, mHandler);
        }
        updateMedia();
        refresh();
    }

    private void updateMedia() {
        LumaCapsule old = mMedia;
        mMedia = null;
        if (mController == null || !mSettings.isOn(LumaIslandSettings.MEDIA)
                || !mConfig.isIslandEnabled()) {
            return;
        }
        MediaMetadata data = mController.getMetadata();
        String title = data == null ? null : data.getString(MediaMetadata.METADATA_KEY_TITLE);
        String artist = data == null ? null : data.getString(MediaMetadata.METADATA_KEY_ARTIST);
        Bitmap art = data == null ? null
                : data.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
        if (art == null && data != null) art = data.getBitmap(MediaMetadata.METADATA_KEY_ART);
        LumaCapsule c = new LumaCapsule("media:" + mController.getPackageName(),
                LumaCapsule.MEDIA, LumaIslandSettings.MEDIA);
        // Every query returns a new copy of the cover; keep the one on screen if it is equal.
        if (art != null && old != null && old.picture instanceof BitmapDrawable) {
            Bitmap shown = ((BitmapDrawable) old.picture).getBitmap();
            if (shown.sameAs(art)) art = shown;
        }
        int accent = LumaIslandNotifications.strongest(art);
        c.icon(R.drawable.ic_ios_cc_play, false, accent != 0 ? accent : 0xffb083ff);
        c.text("", TextUtils.isEmpty(title)
                ? LumaCapsule.say(mContext, "Now playing", "Sedang diputar") : title,
                artist == null ? "" : artist);
        if (art != null && !art.isRecycled()) c.setPicture(mContext, art);
        c.rightKind = LumaCapsule.RIGHT_WAVE;
        c.playing = isPlaying(mController);
        c.intent = mController.getSessionActivity();
        c.sourcePackage = mController.getPackageName();
        c.startedAt = old != null && old.key.equals(c.key) && old.playing && c.playing
                ? old.startedAt : SystemClock.elapsedRealtime();
        mMedia = c;
    }

    // ---- which capsule is on top ----

    private boolean isLandscape() {
        return mContext.getResources().getConfiguration().orientation
                == Configuration.ORIENTATION_LANDSCAPE;
    }

    /** The screen is on and unlocked. */
    private boolean isInUse() {
        return mScreenOn && mPower.isInteractive() && !mKeyguard.isKeyguardLocked();
    }

    private boolean canShow() {
        return mAttached && mConfig.isIslandEnabled() && !mShadeOpen && !mFullscreen
                && !(mHeadsUp != null && mHeadsUp.hasPinnedHeadsUp())
                && isInUse();
    }

    @Override
    public void post(LumaCapsule c) {
        if (!mConfig.isIslandEnabled() || !mSettings.isOn(c.setting)) return;
        boolean canWait = c.kind == LumaCapsule.NOTICE
                || c.kind == LumaCapsule.MESSAGE && isInUse() && !mShadeOpen
                || waitsForShade(c);
        if (!canShow() && !canWait) return;
        // Feedback that stays hidden behind an open capsule or a ringing call is not kept.
        if (c.kind == LumaCapsule.CONTROL && (ringing() != null || mExpandedKey != null
                && !mExpandedKey.equals(c.key))) {
            return;
        }
        Runnable replaced = null;
        for (Iterator<LumaCapsule> i = mEvents.iterator(); i.hasNext(); ) {
            LumaCapsule old = i.next();
            if (old.key.equals(c.key)) {
                i.remove();
                if (old.onGone != null && old.onGone != c.onGone) {
                    // A repeated change without a listener keeps the one that still waits.
                    if (c.onGone == null) c.onGone = old.onGone;
                    else replaced = old.onGone;
                }
            } else if (old.kind == LumaCapsule.CONTROL) {
                i.remove();
                gone(old);
            }
        }
        if (c.key.equals(mExpandedKey)) {
            c.remainingMs = Math.max(c.remainingMs, LumaIslandGeometry.DETAIL_MS);
        }
        mEvents.add(0, c);
        while (mEvents.size() > MAX_EVENTS) gone(mEvents.remove(mEvents.size() - 1));
        if (replaced != null) replaced.run();
        refresh();
    }

    @Override
    public void remove(String key) {
        mCalls.remove(key);
        boolean wasOpen = key.equals(mExpandedKey);
        LumaCapsule c = find(key);
        if (c != null) {
            mEvents.remove(c);
            mLive.remove(c);
            gone(c);
        }
        stopRinging(key, wasOpen);
        if (c != null) refresh();
    }

    @Override
    public LumaCapsule find(String key) {
        for (LumaCapsule c : mEvents) if (c.key.equals(key)) return c;
        for (LumaCapsule c : mLive) if (c.key.equals(key)) return c;
        return null;
    }

    /** Call for every capsule that left the lists for good. */
    private void gone(LumaCapsule c) {
        if (c.key.equals(mExpandedKey)) mExpandedKey = null;
        Runnable callback = c.onGone;
        c.onGone = null;
        if (callback != null) callback.run();
    }

    /** A switch used in the open shade is confirmed once the shade closes, if that is soon. */
    private boolean waitsForShade(LumaCapsule c) {
        return c.kind == LumaCapsule.CONTROL && mShadeOpen && isInUse()
                && c.validUntil > SystemClock.elapsedRealtime();
    }

    private void dropEvents(int exceptKind) {
        for (LumaCapsule c : new ArrayList<>(mEvents)) {
            if (c.kind == exceptKind) continue;
            mEvents.remove(c);
            gone(c);
        }
    }

    private LumaCapsule top() {
        LumaCapsule ringing = ringing();
        if (!canShow()) {
            // A replaced heads-up of a call has to stay visible over full-screen apps and over
            // the heads-ups it ranked above.
            return ringing != null && mConfig.isIslandEnabled() && !mShadeOpen
                    && !hasUrgentHeadsUp(null) && isInUse() ? ringing : null;
        }
        if (mExpandedKey != null) {
            LumaCapsule open = mMedia != null && mMedia.key.equals(mExpandedKey) ? mMedia
                    : find(mExpandedKey);
            if (open != null) return open;
            mExpandedKey = null;
        }
        if (ringing != null) return ringing;
        if (!mEvents.isEmpty()) return mEvents.get(0);
        LumaCapsule best = mMedia != null && mMedia.playing ? mMedia : null;
        for (LumaCapsule c : mLive) {
            if (c.call) return c;
            // A voice message also opens a media session; its own capsule says more.
            boolean voice = best == mMedia && c.rightKind == LumaCapsule.RIGHT_WAVE
                    && best != null && TextUtils.equals(c.sourcePackage, best.sourcePackage);
            if (best == null || voice || c.startedAt > best.startedAt) best = c;
        }
        return best;
    }

    private void refresh() {
        if (!mAttached) return;
        LumaCapsule top = top();
        if (top == null || !isInUse()) {
            // Feedback that could not be seen is not repeated later.
            for (LumaCapsule c : new ArrayList<>(mEvents)) {
                if (c.kind == LumaCapsule.CONTROL && !waitsForShade(c)) {
                    mEvents.remove(c);
                    gone(c);
                }
            }
        }
        long now = SystemClock.elapsedRealtime();
        if (top != mShown) {
            if (mShown != null && mShown.remainingMs > 0) {
                // Time covered by another capsule does not count.
                mShown.remainingMs = Math.max(1, mShown.remainingMs - (now - mShownSince));
            }
            mShown = top;
            mShownSince = now;
        }
        scheduleTick(now);
        if (top == null) hide();
        else show(top);
    }

    private void scheduleTick(long now) {
        mHandler.removeCallbacks(mTick);
        long next = Long.MAX_VALUE;
        if (mShown != null && mShown.remainingMs > 0) next = mShownSince + mShown.remainingMs;
        for (LumaCapsule c : mEvents) {
            if (c.validUntil > 0 && c != mShown) next = Math.min(next, c.validUntil);
        }
        for (LumaCapsule c : mLive) if (c.validUntil > 0) next = Math.min(next, c.validUntil);
        if (next != Long.MAX_VALUE) mHandler.postDelayed(mTick, Math.max(0, next - now));
    }

    private void tick() {
        long now = SystemClock.elapsedRealtime();
        List<LumaCapsule> ended = new ArrayList<>();
        for (LumaCapsule c : mEvents) {
            if (c == mShown ? now - mShownSince >= c.remainingMs
                    : c.validUntil > 0 && now >= c.validUntil) {
                ended.add(c);
            }
        }
        for (LumaCapsule c : mLive) if (c.validUntil > 0 && now >= c.validUntil) ended.add(c);
        mEvents.removeAll(ended);
        mLive.removeAll(ended);
        for (LumaCapsule c : ended) gone(c);
        refresh();
    }

    // ---- drawing ----

    private void show(LumaCapsule c) {
        boolean expanded = c.key.equals(mExpandedKey);
        mSize.measure(statusBarWindow());
        LumaIslandCalls.Call call = mCalls.get(c.key);
        String signature = c.signature() + '|' + (call == null ? "" : call.signature())
                + '|' + expanded + '|' + mSettings.position + '|'
                + mSize.freeLeft + '|' + mSize.freeRight + '|' + mSize.camera;
        if (mVisible && signature.equals(mSignature)) return;
        mSignature = signature;

        int oldWindowY = mPlace == null ? -1 : mPlace.windowY;
        mCallCard = null;
        View content = expanded ? detail(c) : compact(c);
        LumaIslandGeometry.Place place = mPlace;
        boolean sameContent = mVisible && mContentKey.equals(c.key + expanded);
        mContentKey = c.key + expanded;
        paint(c, place.camera);
        mPill.removeAllViews();
        mPill.addView(content, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        describe(c);
        setStatusBarIconsHidden(place.camera);
        setSecret(c.secret);

        content.animate().cancel();
        if (!sameContent) {
            content.setAlpha(0f);
            content.animate().alpha(1f).setDuration(LumaIslandGeometry.CONTENT_FADE_MS)
                    .setStartDelay(place.camera && !mVisible ? 60 : 0).start();
        }
        if (mVisible && oldWindowY == place.windowY) {
            mRoot.animate().cancel();
            mRoot.setAlpha(1f);
            mRoot.setScaleX(1f);
            mRoot.setScaleY(1f);
            if (sameContent && mMorph == null && mPillWidth == place.width
                    && mPillHeight == place.height && mPillTop == place.pillTop
                    && mPillRadius == Math.min(place.radius, place.height / 2f)
                    && mLp.x == place.windowX) {
                // Only the content changed: no window update and no animation.
                updateBlur();
                return;
            }
            if (place.camera && !sameContent && !expanded && mPillHeight == place.height) {
                LumaIslandGeometry.Place squeezed = new LumaIslandGeometry.Place();
                squeezed.camera = true;
                squeezed.width = Math.max(place.gap, Math.round(
                        Math.min(mPillWidth, place.width) * LumaIslandGeometry.SQUEEZE));
                squeezed.height = place.height;
                squeezed.radius = place.radius;
                squeezed.windowX = place.windowX;
                squeezed.windowY = place.windowY;
                squeezed.pillTop = place.pillTop;
                morph(squeezed, LumaIslandGeometry.SQUEEZE_MS,
                        () -> morph(place, LumaIslandGeometry.SPRING_MS, null));
            } else {
                morph(place, place.camera || mCallCard != null
                        ? LumaIslandGeometry.SPRING_MS
                        : LumaIslandGeometry.MORPH_MS, null);
            }
            return;
        }
        enter(place);
    }

    private void enter(LumaIslandGeometry.Place place) {
        cancelMorph();
        mVisible = true;
        mRoot.animate().cancel();
        mRoot.setVisibility(View.VISIBLE);
        if (place.camera) {
            // Grows out of the camera.
            mRoot.setAlpha(1f);
            mRoot.setScaleX(1f);
            mRoot.setScaleY(1f);
            applyPill(place.gap, place.height, place.pillTop, place.radius);
            morph(place, LumaIslandGeometry.SPRING_MS, null);
            return;
        }
        applyPill(place.width, place.height, place.pillTop, place.radius);
        updateWindow(place, place.width, place.pillTop + place.height, true);
        mRoot.setPivotX(place.width / 2f);
        mRoot.setPivotY(0f);
        mRoot.setAlpha(0f);
        mRoot.setScaleX(0.84f);
        mRoot.setScaleY(0.84f);
        mRoot.animate().alpha(1f).scaleX(1f).scaleY(1f)
                .setDuration(LumaIslandGeometry.ENTER_MS).setInterpolator(MORPH)
                .withEndAction(this::updateBlur).start();
    }

    private void hide() {
        if (!mVisible) return;
        mVisible = false;
        mSignature = "";
        mContentKey = "";
        mBlur.applyBlurRegions(mRoot.getViewRootImpl(), null);
        mRoot.animate().cancel();
        setStatusBarIconsHidden(false);
        if (mShadeOpen || !isInUse()) {
            // Nothing of it may be seen on the lock screen, not even while it fades.
            cancelMorph();
            mRoot.setAlpha(0f);
            finishHide();
        } else if (mPlace != null && mPlace.camera) {
            LumaIslandGeometry.Place closed = new LumaIslandGeometry.Place();
            closed.camera = true;
            closed.width = mPlace.gap;
            closed.height = mPlace.height;
            closed.radius = mPlace.radius;
            closed.windowX = mPlace.windowX;
            closed.windowY = mPlace.windowY;
            closed.pillTop = mPlace.pillTop;
            if (mPill.getChildCount() > 0) {
                mPill.getChildAt(0).animate().alpha(0f).setStartDelay(0).setDuration(80).start();
            }
            morph(closed, LumaIslandGeometry.EXIT_MS, this::finishHide);
        } else {
            cancelMorph();
            mRoot.animate().alpha(0f).scaleX(0.86f).scaleY(0.86f)
                    .setDuration(LumaIslandGeometry.EXIT_MS).setInterpolator(MORPH)
                    .withEndAction(this::finishHide).start();
        }
    }

    private void finishHide() {
        // Removing the window now would cut off the finger that is pulling the shade down.
        if (mVisible || mForwarding) return;
        mRoot.setVisibility(View.GONE);
        mPill.removeAllViews();
        mCallCard = null;
        mPlace = null;
        setSecret(false);
        mLp.width = 1;
        mLp.height = 1;
        mLp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        updateLayout();
    }

    private View detail(LumaCapsule c) {
        View content;
        if (c.kind == LumaCapsule.MEDIA) {
            MediaController player = mController;
            content = mViews.player(c, () -> player.getTransportControls().skipToPrevious(),
                    () -> {
                        if (isPlaying(player)) player.getTransportControls().pause();
                        else player.getTransportControls().play();
                    }, () -> player.getTransportControls().skipToNext());
        } else if (mCalls.get(c.key) != null) {
            mCallCard = new LumaIslandCallCard(mContext, c, mCalls.get(c.key), callActions(c.key));
            updateCallCard();
            content = mCallCard;
        } else {
            content = mViews.detail(c, this::open, () -> {
                // An equal update may have replaced the capsule these views were built for.
                if (mShown != null) dismiss(mShown);
            }, this::collapse);
        }
        content.measure(
                View.MeasureSpec.makeMeasureSpec(mSize.detailWidth(), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.UNSPECIFIED);
        int windowY = mVisible && mPlace != null ? mPlace.windowY
                : mSize.statusBarHeight + mSize.dp(LumaIslandGeometry.BELOW_GAP);
        mPlace = mSize.detail(content.getMeasuredHeight(), windowY);
        if (mCallCard != null) mPlace.radius = mSize.dp(LumaIslandCallCard.RADIUS);
        return content;
    }

    private void updateCallCard() {
        if (mCallCard != null) mCallCard.setAudio(mCalls.isSpeakerOn(), mCalls.isMuted());
    }

    /** Looks the call up on every tap, because updates replace the intents behind the buttons. */
    private LumaIslandCallCard.Actions callActions(String key) {
        return new LumaIslandCallCard.Actions() {
            private LumaIslandCalls.Call call() {
                return isInUse() ? mCalls.get(key) : null;
            }

            @Override
            public void speaker() {
                LumaIslandCalls.Call call = call();
                if (call != null) mCalls.toggleSpeaker(call);
            }

            @Override
            public void mute() {
                LumaIslandCalls.Call call = call();
                if (call != null) mCalls.toggleMute(call);
                updateCallCard();
            }

            @Override
            public void more() {
                LumaCapsule c = call() == null ? null : find(key);
                if (c != null && LumaIslandViews.send(c.intent)) collapse();
            }

            @Override
            public void end() {
                LumaIslandCalls.Call call = call();
                if (call != null) mCalls.end(call);
            }

            @Override
            public void answer() {
                LumaIslandCalls.Call call = call();
                if (call != null) LumaIslandViews.send(call.answer);
            }

            @Override
            public void decline() {
                LumaIslandCalls.Call call = call();
                if (call != null) LumaIslandViews.send(call.decline);
            }

            @Override
            public void info() {
                LumaIslandCalls.Call call = call();
                if (call == null || call.info == null) return;
                mCalls.openInfo(call);
                collapse();
            }
        };
    }

    /** Builds the compact content and chooses between the camera row and below it. */
    private View compact(LumaCapsule c) {
        if (mSettings.position != LumaIslandSettings.POSITION_BELOW) {
            int limit = mSize.sideLimit();
            for (int attempt = 0; attempt < 2; attempt++) {
                boolean shortened = attempt == 1;
                if (shortened && c.left == null && c.rightShort == null) break;
                View left = mViews.left(c, shortened);
                View right = mViews.right(c, shortened);
                int side = Math.max(minimumSide(c), Math.max(width(left), width(right)));
                if (side <= limit && side <= mSize.dp(LumaIslandGeometry.MAX_ELASTIC_SIDE)) {
                    return aroundCamera(left, right, side);
                }
            }
            if ((c.elastic || mSettings.position == LumaIslandSettings.POSITION_CAMERA)
                    && limit >= mSize.dp(LumaIslandGeometry.MIN_ELASTIC_SIDE)) {
                return aroundCamera(mViews.left(c, true), mViews.right(c, true),
                        Math.min(limit, mSize.dp(LumaIslandGeometry.MAX_ELASTIC_SIDE)));
            }
        }
        if (c.kind == LumaCapsule.MESSAGE && !c.secret) {
            mPlace = mSize.below(mSize.dp(LumaIslandGeometry.MESSAGE_WIDTH),
                    mSize.dp(LumaIslandGeometry.MESSAGE_HEIGHT),
                    mSize.dp(LumaIslandGeometry.MESSAGE_HEIGHT) / 2f);
            return mViews.message(c);
        }
        View left = mViews.left(c, false);
        View right = mViews.right(c, false);
        int minimum = LumaIslandMonitors.KEY_VOLUME.equals(c.key)
                ? Math.round(mSize.screenWidth * LumaIslandGeometry.BELOW_VOLUME_SCREEN_SHARE)
                : mSize.dp(c.kind == LumaCapsule.MEDIA ? LumaIslandGeometry.BELOW_MEDIA_WIDTH
                        : LumaIslandGeometry.BELOW_MIN_WIDTH);
        int height = mSize.dp(LumaIslandGeometry.BELOW_HEIGHT);
        mPlace = mSize.below(Math.max(minimum, width(left) + width(right)
                + mSize.dp(LumaIslandGeometry.COMPACT_CENTRE_GAP)), height, height / 2f);
        return mViews.joined(left, right);
    }

    private int minimumSide(LumaCapsule c) {
        float total;
        if (c.kind == LumaCapsule.MEDIA) {
            total = LumaIslandGeometry.WIDTH_MEDIA;
        } else if (LumaIslandMonitors.KEY_VOLUME.equals(c.key)) {
            total = LumaIslandGeometry.WIDTH_VOLUME;
        } else if (c.glyph == R.drawable.ic_luma_location) {
            total = LumaIslandGeometry.WIDTH_LOCATION;
        } else if (c.glyph == R.drawable.ic_luma_ring || c.glyph == R.drawable.ic_luma_silent
                || c.glyph == R.drawable.ic_luma_vibrate) {
            total = LumaIslandGeometry.WIDTH_RINGER;
        } else if (c.badge && c.picture == null) {
            total = LumaIslandGeometry.WIDTH_RADIO;
        } else {
            return 0;
        }
        return mSize.sideFor(total);
    }

    private View aroundCamera(View left, View right, int side) {
        mPlace = mSize.aroundCamera(side);
        return mViews.split(left, right, side, mPlace.gap);
    }

    private static int width(View view) {
        view.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        return view.getMeasuredWidth();
    }

    private void paint(LumaCapsule c, boolean camera) {
        int accent = LumaIslandViews.readable(c.accent);
        if (camera || mCallCard != null) {
            // Plain black, so that the camera disappears in it. Calls are black in iOS as well.
            mPillBackground.setColors(new int[] {Color.BLACK, Color.BLACK});
            mPillBackground.setStroke(0, Color.TRANSPARENT);
            return;
        }
        boolean glass = IosLiquidGlassEngine.get(mContext).isNativeLiveBlurEnabled();
        if (c.key.equals(mExpandedKey)) {
            // Black at the camera, clearing to blurred glass at the bottom.
            mPillBackground.setOrientation(GradientDrawable.Orientation.TOP_BOTTOM);
            mPillBackground.setColors(new int[] {Color.BLACK, glass ? 0xf0050507 : 0xff050507,
                    glass ? 0xa814161c : 0xff14161c});
            mPillBackground.setStroke(Math.max(1, mSize.dp(0.5f)), 0x24ffffff);
            return;
        }
        mPillBackground.setOrientation(GradientDrawable.Orientation.TL_BR);
        int edge = ColorUtils.blendARGB(0xff07080e, accent, 0.16f);
        mPillBackground.setColors(new int[] {glass ? edge & 0xdbffffff : edge,
                glass ? 0xe4090a0e : 0xff090a0e, glass ? edge & 0xcaffffff : edge});
        mPillBackground.setStroke(Math.max(1, mSize.dp(0.75f)), accent & 0x48ffffff);
    }

    private void describe(LumaCapsule c) {
        StringBuilder text = new StringBuilder(c.title);
        if (!c.right.isEmpty() && !c.right.equals(c.title)) text.append(", ").append(c.right);
        if (!c.detail.isEmpty() && c.kind != LumaCapsule.LIVE) {
            text.append(", ").append(c.detail);
        }
        mPill.setAccessibilityLiveRegion(c.kind == LumaCapsule.LIVE || c.kind == LumaCapsule.MEDIA
                ? View.ACCESSIBILITY_LIVE_REGION_NONE : View.ACCESSIBILITY_LIVE_REGION_POLITE);
        mPill.setContentDescription(text);
    }

    private void morph(LumaIslandGeometry.Place to, long duration, Runnable end) {
        cancelMorph();
        int width = mPillWidth;
        int height = mPillHeight;
        int top = mPillTop;
        float radius = mPillRadius;
        boolean spring = duration == LumaIslandGeometry.SPRING_MS;
        int room = spring ? Math.round(Math.abs(to.width - width)
                * LumaIslandGeometry.SPRING_ROOM) + 2 : 0;
        updateWindow(to, Math.max(width, to.width) + room,
                Math.max(top + height, to.pillTop + to.height), end == null);
        ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(duration);
        animator.setInterpolator(spring ? LumaIslandGeometry.SPRING : MORPH);
        animator.addUpdateListener(a -> {
            float f = a.getAnimatedFraction();
            float still = Math.min(1f, f);
            applyPill(Math.round(width + (to.width - width) * f),
                    Math.round(height + (to.height - height) * still),
                    Math.round(top + (to.pillTop - top) * still),
                    radius + (to.radius - radius) * still);
        });
        animator.addListener(new AnimatorListenerAdapter() {
            private boolean mCancelled;

            @Override
            public void onAnimationCancel(Animator animation) {
                mCancelled = true;
            }

            @Override
            public void onAnimationEnd(Animator animation) {
                if (mCancelled) return;
                mMorph = null;
                applyPill(to.width, to.height, to.pillTop, to.radius);
                if (end != null) {
                    end.run();
                } else {
                    updateWindow(to, to.width, to.pillTop + to.height, true);
                    updateBlur();
                }
            }
        });
        mMorph = animator;
        animator.start();
    }

    private void cancelMorph() {
        if (mMorph == null) return;
        mMorph.cancel();
        mMorph = null;
    }

    private void applyPill(int width, int height, int top, float radius) {
        mPillWidth = width;
        mPillHeight = height;
        mPillTop = top;
        mPillRadius = Math.min(radius, height / 2f);
        mPillBackground.setCornerRadius(mPillRadius);
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) mPill.getLayoutParams();
        if (lp.width != width || lp.height != height || lp.topMargin != top) {
            lp.width = width;
            lp.height = height;
            lp.topMargin = top;
            mPill.setLayoutParams(lp);
        }
        mPill.invalidateOutline();
    }

    private void updateWindow(LumaIslandGeometry.Place place, int width, int height,
            boolean touchable) {
        int flags = touchable || mForwarding
                ? mLp.flags & ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                : mLp.flags | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        if (mLp.width == width && mLp.height == height && mLp.x == place.windowX
                && mLp.y == place.windowY && mLp.flags == flags) {
            return;
        }
        mLp.width = width;
        mLp.height = height;
        mLp.x = place.windowX;
        mLp.y = place.windowY;
        mLp.flags = flags;
        updateLayout();
    }

    private void setSecret(boolean secret) {
        int flags = secret ? mLp.flags | WindowManager.LayoutParams.FLAG_SECURE
                : mLp.flags & ~WindowManager.LayoutParams.FLAG_SECURE;
        if (flags == mLp.flags) return;
        mLp.flags = flags;
        updateLayout();
    }

    private void updateLayout() {
        try {
            mWindowManager.updateViewLayout(mRoot, mLp);
        } catch (RuntimeException e) {
            Log.w(TAG, "Cannot update the island window", e);
        }
    }

    private void updateBlur() {
        // Only the final bounds are blurred: a region ignores the scale of the entry animation.
        if (!mVisible || mPlace == null || mPill.getWidth() <= 0
                || mRoot.getScaleX() != 1f || mRoot.getScaleY() != 1f) {
            return;
        }
        boolean glass = !mPlace.camera && mCallCard == null
                && IosLiquidGlassEngine.get(mContext).isNativeLiveBlurEnabled();
        mBlur.applyBlurRegions(mRoot.getViewRootImpl(),
                glass ? new float[][] {BlurUtils.region(mPill, mPillRadius)} : null);
    }

    private View statusBarWindow() {
        StatusBar bar = SysUiServiceProvider.getComponent(mContext, StatusBar.class);
        return bar == null ? null : bar.getStatusBarWindow();
    }

    /** Hides exactly the status bar content that the capsule covers, and brings it back. */
    private void setStatusBarIconsHidden(boolean hidden) {
        List<View> covered = new ArrayList<>();
        View window = hidden ? statusBarWindow() : null;
        View bar = window == null ? null : window.findViewById(R.id.status_bar);
        if (bar != null && mPlace != null) {
            int centre = mSize.camera.centerX();
            int half = mPlace.width / 2 + mSize.dp(LumaIslandGeometry.STATUS_BAR_GAP);
            mSize.covered(bar, centre - half, centre + half, covered);
        }
        // The transition alpha belongs to nobody else here, so icon updates do not undo it.
        for (View view : mHiddenIcons) {
            if (!covered.contains(view)) view.setTransitionAlpha(1f);
        }
        for (View view : covered) view.setTransitionAlpha(0f);
        mHiddenIcons.clear();
        mHiddenIcons.addAll(covered);
    }

    // ---- touch ----

    private boolean onPillTouch(View view, MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                mDownX = event.getRawX();
                mDownY = event.getRawY();
                mDownTime = event.getDownTime();
                mSwiped = false;
                return false;
            case MotionEvent.ACTION_MOVE:
                if (mForwarding) {
                    forward(event.getAction(), event.getRawX(), event.getRawY(),
                            event.getEventTime());
                    return true;
                }
                if (mSwiped) return true;
                float dy = event.getRawY() - mDownY;
                if (Math.abs(dy) < ViewConfiguration.get(mContext).getScaledTouchSlop()
                        || Math.abs(dy) < Math.abs(event.getRawX() - mDownX)) {
                    return false;
                }
                mSwiped = true;
                view.cancelLongPress();
                view.setPressed(false);
                if (dy < 0) {
                    onSwipeUp();
                } else if (mPlace != null && mPlace.camera) {
                    // The capsule covers the status bar here: hand the pull to the shade.
                    mForwarding = true;
                    forward(MotionEvent.ACTION_DOWN, mDownX, mDownY, mDownTime);
                    forward(event.getAction(), event.getRawX(), event.getRawY(),
                            event.getEventTime());
                } else if (mExpandedKey == null) {
                    onLongPress();
                }
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (mForwarding) {
                    forward(event.getAction(), event.getRawX(), event.getRawY(),
                            event.getEventTime());
                    mForwarding = false;
                    finishHide();
                }
                return mSwiped;
            default:
                return mSwiped;
        }
    }

    private void forward(int action, float x, float y, long time) {
        View window = statusBarWindow();
        if (window == null) return;
        MotionEvent event = MotionEvent.obtain(mDownTime, time, action, x, y, 0);
        event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        window.dispatchTouchEvent(event);
        event.recycle();
    }

    private void onSwipeUp() {
        LumaCapsule c = mShown;
        if (c == null) return;
        if (mExpandedKey != null) collapse();
        else if (mEvents.contains(c)) dismiss(c);
    }

    /** Opens the source of the capsule on top. */
    private void open() {
        LumaCapsule c = mShown;
        if (c == null) return;
        if (c == ringing() && mExpandedKey == null) {
            // Back to the buttons that the replaced heads-up offered.
            onLongPress();
            return;
        }
        boolean opened = LumaIslandViews.send(c.intent);
        if (!opened && c.panel != null) {
            mContext.startActivityAsUser(
                    c.panel.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), UserHandle.CURRENT);
            opened = true;
        }
        if (mEvents.contains(c)) {
            dismiss(c);
        } else if (opened) {
            collapse();
        } else {
            onLongPress();
        }
    }

    private boolean onLongPress() {
        LumaCapsule c = mShown;
        if (c == null) return false;
        mPill.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        if (mExpandedKey != null) {
            collapse();
            return true;
        }
        mExpandedKey = c.key;
        if (c.remainingMs > 0) {
            c.remainingMs = LumaIslandGeometry.DETAIL_MS;
            mShownSince = SystemClock.elapsedRealtime();
        }
        refresh();
        return true;
    }

    private void collapse() {
        if (mExpandedKey == null) return;
        LumaCapsule c = mShown;
        mExpandedKey = null;
        if (c != null && c.remainingMs > 0) {
            c.remainingMs = LumaIslandGeometry.AFTER_DETAIL_MS;
            mShownSince = SystemClock.elapsedRealtime();
        }
        refresh();
    }

    private void dismiss(LumaCapsule c) {
        mExpandedKey = null;
        mEvents.remove(c);
        gone(c);
        refresh();
    }
}
