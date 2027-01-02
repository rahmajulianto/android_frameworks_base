package com.android.systemui.qs.ios;

import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;

import com.android.keyguard.IosGlassClockView;
import com.android.systemui.Dependency;
import com.android.systemui.R;
import com.android.systemui.plugins.ActivityStarter;
import com.android.systemui.statusbar.NotificationShadeDepthController;
import com.android.systemui.statusbar.policy.ConfigurationController;

/**
 * Backdrop, clock and shortcuts of the Notification Center.
 *
 * The content is one sheet of glass that follows the finger. Whatever is running stays visible
 * through it, blurred and slightly dimmed, also once the sheet fills the screen. No wallpaper is
 * ever drawn over the app.
 * Distances are measured from the reference video at 1080 px / 420 dpi.
 */
public class IosNotificationCurtainView extends FrameLayout {
    private static final float CLOCK_TOP_DP = 61f;
    private static final float SHORTCUT_DP = 52f;
    private static final float SHORTCUT_SIDE_DP = 50.5f;
    private static final float SHORTCUT_BOTTOM_DP = 53.6f;
    // The two icons fill their 24 dp artwork differently; this gives both the measured size.
    private static final float FLASH_PADDING_DP = 10f;
    private static final float CAMERA_PADDING_DP = 12.7f;
    private static final float SHEET_CORNER_DP = 18f;
    private static final float HOME_BAR_WIDTH_DP = 148f;
    private static final float HOME_BAR_HEIGHT_DP = 5.3f;
    private static final float HOME_BAR_BOTTOM_DP = 6.9f;
    private static final float MAX_BRIGHT_VEIL = 0.34f;
    /** White share the light theme puts over a bright app. */
    private static final float MAX_BRIGHT_VEIL_LIGHT = 0.42f;
    private static final float SHEET_BLUR_DP = 18f;
    // Distance the glass edge travels past the screen edge when the sheet settles.
    private static final float SHEET_OVERSHOOT_DP = 14f;

    private final Context mCtx;
    private final IosLiquidGlassEngine mGlassEngine;
    private float mReveal;
    private boolean mGestureNav;

    private final Paint mVeilPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mEdgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mHomeBarPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF mSheetRect = new RectF();
    private final Path mSheetPath = new Path();
    private final float[] mSheetRadii = new float[8];

    private IosGlassClockView mCompactClock;
    private final ImageView mFlashBtn;
    private final ImageView mCamBtn;
    private final GradientDrawable mTorchOnBackground = new GradientDrawable();
    private final CameraManager mCamMgr;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private String mTorchId;
    private boolean mTorchOn;
    private boolean mTorchAvailable = true;
    private boolean mTorchRegistered;

    private final float[] mLum = new float[3];
    private float mBrightVeil;
    private boolean mStatusDark, mHeaderDark, mDateDark, mDigitDark, mFlashDark, mCamDark;
    private float mShortcutAlpha = 1f;
    private int mFlashInk;
    private int mCamInk;
    private boolean mInkDirty = true;
    private float mLastInkReveal = -1f;
    private boolean mDepthClearedForCurtain = false;

    /** Follows the real torch, including changes made by the QS tile or by other apps. */
    private final CameraManager.TorchCallback mTorchCallback = new CameraManager.TorchCallback() {
        @Override
        public void onTorchModeChanged(String cameraId, boolean enabled) {
            if (!cameraId.equals(mTorchId)) return;
            mTorchOn = enabled;
            mTorchAvailable = true;
            updateTorchButton();
        }

        @Override
        public void onTorchModeUnavailable(String cameraId) {
            if (!cameraId.equals(mTorchId)) return;
            mTorchOn = false;
            mTorchAvailable = false;
            updateTorchButton();
        }
    };

    private final ConfigurationController.ConfigurationListener mConfigListener =
            new ConfigurationController.ConfigurationListener() {
                @Override
                public void onDensityOrFontScaleChanged() {
                    // The clock keeps the density it was created with.
                    removeView(mCompactClock);
                    addClock();
                    updateLayoutForOrientation();
                }

                @Override
                public void onUiModeChanged() { mBackdropChanged.run(); }
            };

    private final Runnable mBackdropChanged = () -> {
        mInkDirty = true;
        if (getVisibility() == VISIBLE) applyReveal();
    };

    public IosNotificationCurtainView(Context ctx) {
        super(ctx);
        mCtx = ctx;
        mGlassEngine = IosLiquidGlassEngine.get(ctx);
        mCamMgr = (CameraManager) ctx.getSystemService(Context.CAMERA_SERVICE);
        setWillNotDraw(false);
        setClickable(false);
        setClipChildren(false);

        mEdgePaint.setStyle(Paint.Style.STROKE);
        addClock();

        mTorchOnBackground.setShape(GradientDrawable.OVAL);
        mFlashBtn = makeShortcut(R.drawable.ic_ios_cc_flashlight, this::toggleTorch);
        addView(mFlashBtn, new LayoutParams(0, 0, Gravity.BOTTOM | Gravity.START));
        mCamBtn = makeShortcut(R.drawable.ic_ios_cc_camera, this::openCamera);
        mCamBtn.setContentDescription(ctx.getString(R.string.accessibility_camera_button));
        addView(mCamBtn, new LayoutParams(0, 0, Gravity.BOTTOM | Gravity.END));

        updateLayoutForOrientation();
        updateTorchButton();
        updateShortcutInk();
    }

    private void addClock() {
        mCompactClock = new IosGlassClockView(mCtx);
        mCompactClock.setLockedCompact(true);
        addView(mCompactClock, 0, new LayoutParams(LayoutParams.MATCH_PARENT,
                LayoutParams.WRAP_CONTENT, Gravity.TOP));
    }

    private void updateLayoutForOrientation() {
        boolean land = getResources().getConfiguration().orientation
                == Configuration.ORIENTATION_LANDSCAPE;
        LayoutParams clock = (LayoutParams) mCompactClock.getLayoutParams();
        clock.topMargin = getStatusBarHeight() + dp(land ? 2f : CLOCK_TOP_DP);
        mCompactClock.setLayoutParams(clock);
        placeShortcut(mFlashBtn, FLASH_PADDING_DP, land);
        placeShortcut(mCamBtn, CAMERA_PADDING_DP, land);
        mEdgePaint.setStrokeWidth(Math.max(1f, dp(0.7f)));
        float corner = dp(SHEET_CORNER_DP);
        for (int i = 4; i < 8; i++) mSheetRadii[i] = corner;
    }

    private void placeShortcut(ImageView button, float padding, boolean land) {
        LayoutParams lp = (LayoutParams) button.getLayoutParams();
        lp.width = lp.height = dp(SHORTCUT_DP);
        lp.setMarginStart(dp(SHORTCUT_SIDE_DP));
        lp.setMarginEnd(dp(SHORTCUT_SIDE_DP));
        lp.bottomMargin = dp(SHORTCUT_BOTTOM_DP);
        button.setLayoutParams(lp);
        int pad = dp(padding);
        button.setPadding(pad, pad, pad, pad);
        button.setVisibility(land ? GONE : VISIBLE);
    }

    @Override
    protected void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        updateLayoutForOrientation();
        if (getVisibility() == VISIBLE) mGlassEngine.ensureWallpaperAsync(mBackdropChanged);
    }

    /** Plain glyph without a disc, as in the reference. */
    private ImageView makeShortcut(int iconRes, Runnable action) {
        ImageView iv = new ImageView(mCtx);
        iv.setImageResource(iconRes);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        iv.setOnTouchListener((v, event) -> {
            int type = event.getActionMasked();
            if (type == MotionEvent.ACTION_DOWN) {
                v.setAlpha(0.55f);
            } else if (type == MotionEvent.ACTION_UP || type == MotionEvent.ACTION_CANCEL) {
                v.setAlpha(1f);
            }
            return false;
        });
        iv.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            action.run();
        });
        return iv;
    }

    private void findTorch() {
        if (mCamMgr == null || mTorchId != null) return;
        try {
            for (String id : mCamMgr.getCameraIdList()) {
                CameraCharacteristics cc = mCamMgr.getCameraCharacteristics(id);
                if (Boolean.TRUE.equals(cc.get(CameraCharacteristics.FLASH_INFO_AVAILABLE))
                        && Integer.valueOf(CameraCharacteristics.LENS_FACING_BACK)
                                .equals(cc.get(CameraCharacteristics.LENS_FACING))) {
                    mTorchId = id;
                    break;
                }
            }
        } catch (Throwable ignored) {}
    }

    /** The camera service may start after this view, so this is tried again on every open. */
    private void registerTorch() {
        findTorch();
        if (mTorchRegistered || mTorchId == null || !isAttachedToWindow()) return;
        try {
            // Reports the current state right after registering.
            mCamMgr.registerTorchCallback(mTorchCallback, mHandler);
            mTorchRegistered = true;
        } catch (Throwable ignored) {}
    }

    private void toggleTorch() {
        registerTorch();
        if (mTorchId == null || !mTorchAvailable) return;
        try {
            // The button changes when the callback confirms the new state.
            mCamMgr.setTorchMode(mTorchId, !mTorchOn);
        } catch (Throwable ignored) {}
    }

    private void updateTorchButton() {
        mFlashBtn.setSelected(mTorchOn);
        mFlashBtn.setImageAlpha(mTorchAvailable ? 255 : 110);
        mFlashBtn.setBackground(mTorchOn ? mTorchOnBackground : null);
        // Setting a background may replace the padding.
        int pad = dp(FLASH_PADDING_DP);
        mFlashBtn.setPadding(pad, pad, pad, pad);
        mFlashBtn.setContentDescription(mCtx.getString(!mTorchAvailable
                ? R.string.accessibility_quick_settings_flashlight_unavailable
                : mTorchOn ? R.string.accessibility_quick_settings_flashlight_on
                : R.string.accessibility_quick_settings_flashlight_off));
        updateShortcutInk();
    }

    private void openCamera() {
        Intent i = new Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            ActivityStarter s = Dependency.get(ActivityStarter.class);
            if (s != null) { s.postStartActivityDismissingKeyguard(i, 0); return; }
        } catch (Throwable ignored) {}
        try { mCtx.startActivity(i); } catch (Throwable ignored) {}
    }

    private static int ink(boolean dark) { return dark ? 0xF01C1C1E : Color.WHITE; }

    private void updateShortcutInk() {
        // While the torch is on, the glyph sits on a filled disc in the opposite tone.
        int flash = ink(mTorchOn != mFlashDark);
        if (flash != mFlashInk) {
            mFlashInk = flash;
            mFlashBtn.setImageTintList(ColorStateList.valueOf(flash));
            mTorchOnBackground.setColor(ink(mFlashDark));
        }
        int cam = ink(mCamDark);
        if (cam != mCamInk) {
            mCamInk = cam;
            mCamBtn.setImageTintList(ColorStateList.valueOf(cam));
        }
    }

    /** Cards may reach the lower corners; the shortcuts step aside while one covers them. */
    public void setCardsBottom(float y) {
        if (mFlashBtn.getVisibility() != VISIBLE) return;
        float top = mFlashBtn.getTop() + mFlashBtn.getTranslationY();
        float alpha = 1f - smooth(-dp(4f), dp(20f), y - top);
        if (alpha == mShortcutAlpha) return;
        mShortcutAlpha = alpha;
        for (ImageView button : new ImageView[] {mFlashBtn, mCamBtn}) {
            button.setTransitionAlpha(alpha);
            button.setClickable(alpha > 0.5f);
        }
    }

    public void prepareForOpen() {
        updateLayoutForOrientation();
        if (!mTorchRegistered) mHandler.post(this::registerTorch);
        mGestureNav = getResources().getInteger(
                com.android.internal.R.integer.config_navBarInteractionMode) == 2;
        mInkDirty = true;
        mLastInkReveal = -1f;
        if (!mGlassEngine.isFastTranslucentMode()) {
            mGlassEngine.onReady(mBackdropChanged);
            if (!mGlassEngine.isNativeLiveBlurEnabled()) {
                mGlassEngine.ensureWallpaperAsync(mBackdropChanged);
            }
        } else {
            mGlassEngine.onReady(null);
            mBrightVeil = 0f;
            mDateDark = false;
            mDigitDark = false;
            mHeaderDark = false;
            mStatusDark = false;
            mFlashDark = false;
            mCamDark = false;
            mGlassEngine.setCurtainVeil(0f);
            mGlassEngine.setCurtainInk(false, false);
            mCompactClock.setPanelBackdrop(false, false, 0.22f, 0f);
            updateShortcutInk();
        }
        mCompactClock.refreshTime();
    }

    public float getReveal() { return mReveal; }

    public void setReveal(float p) {
        mReveal = p;
        applyReveal();
    }

    /** True when text over the status bar area should be dark. */
    public boolean isStatusInkDark() { return mStatusDark; }

    public boolean isHeaderInkDark() { return mHeaderDark; }

    /** Dark ink is for the light theme over something bright; everything else stays white. */
    private boolean darkInk(float l, float t, float r, float b, boolean current) {
        mGlassEngine.sampleBackdrop(l, t, r, b, mLum);
        return !mGlassEngine.isSystemDarkMode()
                && IosLiquidGlassEngine.prefersDarkInk(mLum, current);
    }

    private int sheetHeight() {
        // Before the window has grown to full size the view is still small or not laid out.
        return Math.max(getHeight(), mGlassEngine.getScreenHeight());
    }

    private void applyReveal() {
        float p = mReveal;
        boolean active = p > 0f;
        // The blur covers only the sheet, see getSheetRegion(). The app below its edge stays sharp.
        if (active != mDepthClearedForCurtain) {
            mDepthClearedForCurtain = active;
            NotificationShadeDepthController.get(mCtx).setShadeExpansion(this, 0f);
        }
        mGlassEngine.setCurtainState(active, 0f);

        float offset = (p - 1f) * sheetHeight();
        mCompactClock.setTranslationY(offset);
        mFlashBtn.setTranslationY(offset);
        mCamBtn.setTranslationY(offset);
        if (active && (mInkDirty || p >= 0.995f && mLastInkReveal < 0.995f
                || Math.abs(p - mLastInkReveal) >= 0.18f)) {
            mInkDirty = false;
            mLastInkReveal = p;
            updateInk(offset);
        }
        invalidate();
    }

    /**
     * The dark theme keeps white ink and dims a bright app a little. The light theme brightens the
     * sheet instead and turns the ink dark wherever the backdrop is bright.
     */
    private void updateInk(float offset) {
        int w = getWidth();
        if (w <= 0) return;
        if (mGlassEngine.isFastTranslucentMode()) {
            // Match Control Center smoked dark translucent glass with crisp white ink in both themes.
            mBrightVeil = 0f;
            mGlassEngine.setCurtainVeil(0f);
            mDigitDark = false;
            mDateDark = false;
            mHeaderDark = false;
            mStatusDark = false;
            mFlashDark = false;
            mCamDark = false;
            mCompactClock.setPanelBackdrop(false, false, 0.22f, 0f);
            mGlassEngine.setCurtainInk(false, false);
            updateShortcutInk();
            return;
        }
        mGlassEngine.setCurtainVeil(0f);
        mGlassEngine.sampleBackdrop(0f, 0f, w, sheetHeight(), mLum);
        float bright = Math.max(0f, Math.min(1f, (mLum[2] - 0.12f) / 0.45f));
        mBrightVeil = (mGlassEngine.isSystemDarkMode() ? MAX_BRIGHT_VEIL : MAX_BRIGHT_VEIL_LIGHT) * bright;
        mGlassEngine.setCurtainVeil(mBrightVeil);

        float d = getResources().getDisplayMetrics().density;
        float digitTop = mCompactClock.getTop() + offset + IosGlassClockView.PANEL_DIGIT_TOP_DP * d;
        mGlassEngine.sampleBackdrop(w * 0.13f, digitTop, w * 0.87f,
                digitTop + IosGlassClockView.PANEL_DIGIT_HEIGHT_DP * d, mLum);
        float digitBack = 0.5f * (mLum[2] + mLum[1]);
        mDigitDark = !mGlassEngine.isSystemDarkMode()
                && IosLiquidGlassEngine.prefersDarkInk(mLum, mDigitDark);
        mDateDark = darkInk(w * 0.3f, digitTop - 60f * d, w * 0.7f, digitTop - 10f * d, mDateDark);
        mCompactClock.setPanelBackdrop(mDateDark, mDigitDark, digitBack, 0f);
        float headerTop = mCompactClock.getBottom() + offset;
        mHeaderDark = darkInk(0f, headerTop - 20f * d, w, headerTop + 50f * d, mHeaderDark);
        mStatusDark = darkInk(0f, 0f, w, 30f * d, mStatusDark);
        float flashTop = mFlashBtn.getTop() + offset;
        mFlashDark = darkInk(mFlashBtn.getLeft(), flashTop, mFlashBtn.getRight(),
                flashTop + mFlashBtn.getHeight(), mFlashDark);
        float camTop = mCamBtn.getTop() + offset;
        mCamDark = darkInk(mCamBtn.getLeft(), camTop, mCamBtn.getRight(),
                camTop + mCamBtn.getHeight(), mCamDark);
        mGlassEngine.setCurtainInk(mHeaderDark, mStatusDark);
        updateShortcutInk();
    }

    private static float smooth(float from, float to, float p) {
        float t = Math.max(0f, Math.min(1f, (p - from) / (to - from)));
        return t * t * (3f - 2f * t);
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        if (changed) applyReveal();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (!mTorchRegistered) mHandler.post(this::registerTorch);
        Dependency.get(ConfigurationController.class).addCallback(mConfigListener);
    }

    @Override
    protected void onDetachedFromWindow() {
        if (mTorchRegistered) {
            try { mCamMgr.unregisterTorchCallback(mTorchCallback); } catch (Throwable ignored) {}
            mTorchRegistered = false;
        }
        Dependency.get(ConfigurationController.class).removeCallback(mConfigListener);
        mGlassEngine.setCurtainState(false, 0f);
        NotificationShadeDepthController.get(mCtx).clearBlur(this);
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        float p = mReveal;
        if (w <= 0 || h <= 0 || p <= 0f) return;

        boolean moving = p < 0.999f;
        float bottom = p * h;
        float cornerR = moving ? Math.min(dp(SHEET_CORNER_DP) * (1f - settle()), bottom * 0.22f) : 0f;
        // Shift top edge up by -cornerR so top corners sit outside the viewport and Skia uses its
        // fast GPU RRect shader instead of CPU SW Path Mask rasterization on every drag frame.
        float rrectTop = Math.min(-cornerR, bottom - 2f * cornerR);

        boolean fastTranslucent = mGlassEngine.isFastTranslucentMode();
        if (!mGlassEngine.isNativeLiveBlurEnabled() && !fastTranslucent) {
            int save = canvas.save();
            if (moving) {
                for (int i = 4; i < 8; i++) mSheetRadii[i] = cornerR;
                mSheetRect.set(0f, Math.min(0f, bottom - 2f * dp(SHEET_CORNER_DP)), w, bottom);
                mSheetPath.rewind();
                mSheetPath.addRoundRect(mSheetRect, mSheetRadii, Path.Direction.CW);
                canvas.clipPath(mSheetPath);
            }
            mGlassEngine.drawBackdrop(canvas, w, h, 1f);
            canvas.restoreToCount(save);
        }
        if (fastTranslucent) {
            // Use the exact same dark smoked translucent glass backdrop as Control Center.
            if (moving) {
                mGlassEngine.drawBackdropRoundRect(canvas, 0f, rrectTop, w, bottom, cornerR, w, h, 1f);
            } else {
                mGlassEngine.drawBackdrop(canvas, w, h, 1f);
            }
        } else {
            float veil = 1f - (1f - mGlassEngine.sheetVeil()) * (1f - mBrightVeil);
            int tone = mGlassEngine.isSystemDarkMode() ? 14 : 244;
            mVeilPaint.setColor(Color.argb(Math.round(255f * veil), tone, tone, tone));
            if (moving) {
                if (cornerR > 0.5f) canvas.drawRoundRect(0f, rrectTop, w, bottom, cornerR, cornerR, mVeilPaint);
                else canvas.drawRect(0f, 0f, w, bottom, mVeilPaint);
            } else {
                canvas.drawRect(0f, 0f, w, h, mVeilPaint);
            }
        }
        if (!moving) return;

        // The edge fades out where it would meet the edge of the screen.
        float edge = Math.min(smooth(0f, 0.06f, p), 1f - smooth(0.94f, 0.999f, p));
        if (edge > 0.004f) {
            mEdgePaint.setColor(Color.argb(Math.round(32f * edge), 255, 255, 255));
            if (cornerR > 0.5f) canvas.drawRoundRect(0f, rrectTop, w, bottom, cornerR, cornerR, mEdgePaint);
            else canvas.drawRect(0f, 0f, w, bottom, mEdgePaint);
        }
        if (mGestureNav && edge > 0f) {
            float barW = dp(HOME_BAR_WIDTH_DP), barH = dp(HOME_BAR_HEIGHT_DP);
            float y = bottom - dp(HOME_BAR_BOTTOM_DP);
            mHomeBarPaint.setColor(Color.WHITE);
            mHomeBarPaint.setAlpha(Math.round(255f * edge));
            canvas.drawRoundRect((w - barW) * 0.5f, y - barH * 0.5f, (w + barW) * 0.5f,
                    y + barH * 0.5f, barH * 0.5f, barH * 0.5f, mHomeBarPaint);
        }
    }

    /** 0 while the sheet hangs in the screen, 1 once its edge has met the edge of the screen. */
    private float settle() { return settle(mReveal); }

    private static float settle(float p) { return smooth(0.94f, 0.999f, p); }

    /**
     * The pane of glass for the compositor: {blur radius, alpha, left, top, right, bottom, four
     * corner radii}. When the sheet settles, its bright rim moves off the screen.
     */
    public void getSheetRegion(float[] out) { sheetRegion(out, this, mReveal); }

    /** Region of a sheet that fills {@code view}, in window coordinates. Shared by both panels. */
    static void sheetRegion(float[] out, View view, float p) {
        float density = view.getResources().getDisplayMetrics().density;
        float settle = settle(p);
        float over = SHEET_OVERSHOOT_DP * density * settle;
        float corner = SHEET_CORNER_DP * density;
        float bottom = p * view.getHeight();
        // Beside a camera cutout in landscape the panel does not start at the window edge.
        int[] place = new int[2];
        view.getLocationInWindow(place);
        float right = place[0] + view.getWidth();
        View root = view.getRootView();
        boolean wide = root != null && root.getWidth() > root.getHeight();
        out[0] = Math.round(SHEET_BLUR_DP * density);
        out[1] = 1f;
        out[2] = (wide ? 0f : place[0]) - over;
        out[3] = Math.round(place[1] + Math.min(0f, bottom - 2f * corner)
                - SHEET_OVERSHOOT_DP * density);
        out[4] = (wide ? root.getWidth() : right) + over;
        out[5] = Math.round(place[1] + bottom + over);
        out[6] = out[7] = 0f;
        out[8] = out[9] = Math.min(corner * (1f - settle), Math.max(0f, bottom) * 0.22f);
    }

    /** Outline of the same sheet in the coordinates of its view. */
    static void sheetPath(Path out, View view, float p) {
        float corner = SHEET_CORNER_DP * view.getResources().getDisplayMetrics().density;
        float bottom = p * view.getHeight();
        float r = corner * (1f - settle(p));
        out.rewind();
        out.addRoundRect(new RectF(0f, Math.min(0f, bottom - 2f * corner), view.getWidth(), bottom),
                new float[] {0f, 0f, 0f, 0f, r, r, r, r}, Path.Direction.CW);
    }

    private int getStatusBarHeight() {
        return getResources().getDimensionPixelSize(com.android.internal.R.dimen.status_bar_height);
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
