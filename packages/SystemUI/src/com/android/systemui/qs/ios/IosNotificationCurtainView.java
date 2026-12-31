package com.android.systemui.qs.ios;

import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;

import com.android.keyguard.IosGlassClockView;
import com.android.systemui.Dependency;
import com.android.systemui.R;
import com.android.systemui.plugins.ActivityStarter;

public class IosNotificationCurtainView extends FrameLayout {
    private final Context mCtx;
    private final float mDensity;
    private final IosLiquidGlassEngine mGlassEngine;
    private float mReveal;
    private final IosGlassClockView mCompactClock;
    private final ImageView mFlashBtn;
    private final ImageView mCamBtn;
    private final CameraManager mCamMgr;
    private String mTorchId;
    private boolean mTorchOn = false;

    public IosNotificationCurtainView(Context ctx) {
        super(ctx);
        mCtx = ctx;
        mDensity = ctx.getResources().getDisplayMetrics().density;
        mGlassEngine = IosLiquidGlassEngine.get(ctx);

        mCamMgr = (CameraManager) ctx.getSystemService(Context.CAMERA_SERVICE);
        findTorch();
        setWillNotDraw(false);
        setClickable(false);

        mCompactClock = new IosGlassClockView(ctx);
        mCompactClock.setLockedCompact(true);
        addView(mCompactClock, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.TOP));

        mFlashBtn = makeFramelessShortcut(R.drawable.ic_ios_cc_flashlight, "Flashlight", this::toggleTorch);
        LayoutParams flLp = new LayoutParams(dp(52), dp(52), Gravity.BOTTOM | Gravity.START);
        flLp.leftMargin = dp(42);
        flLp.bottomMargin = dp(52);
        addView(mFlashBtn, flLp);

        mCamBtn = makeFramelessShortcut(R.drawable.ic_ios_cc_camera, "Camera", this::openCamera);
        LayoutParams camLp = new LayoutParams(dp(52), dp(52), Gravity.BOTTOM | Gravity.END);
        camLp.rightMargin = dp(42);
        camLp.bottomMargin = dp(52);
        addView(mCamBtn, camLp);

        updateLayoutForOrientation();
    }

    private void updateLayoutForOrientation() {
        boolean land = mCtx.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        int sbH = getStatusBarHeight();
        LayoutParams clkLp = (LayoutParams) mCompactClock.getLayoutParams();
        clkLp.topMargin = land ? (sbH + dp(2)) : (sbH + dp(14));
        mCompactClock.setLayoutParams(clkLp);
        mFlashBtn.setVisibility(land ? GONE : VISIBLE);
        mCamBtn.setVisibility(land ? GONE : VISIBLE);
    }

    @Override
    protected void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        updateLayoutForOrientation();
    }

    private ImageView makeFramelessShortcut(int iconRes, String desc, Runnable action) {
        ImageView iv = new ImageView(mCtx);
        iv.setImageResource(iconRes);
        iv.setImageTintList(ColorStateList.valueOf(Color.WHITE));
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        iv.setContentDescription(desc);
        int pad = dp(11);
        iv.setPadding(pad, pad, pad, pad);
        GradientDrawable mask = new GradientDrawable();
        mask.setShape(GradientDrawable.OVAL);
        mask.setColor(Color.WHITE);
        iv.setBackground(new RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), null, mask));
        iv.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            action.run();
        });
        return iv;
    }

    private void findTorch() {
        if (mCamMgr == null) return;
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

    private void toggleTorch() {
        if (mCamMgr == null || mTorchId == null) return;
        try {
            mTorchOn = !mTorchOn;
            mCamMgr.setTorchMode(mTorchId, mTorchOn);
        } catch (Throwable ignored) {}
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

    private void updateShortcutInk() {
        boolean darkInk = mGlassEngine.useLightGlassStyle(true);
        int c = darkInk ? 0xE81C1C1E : Color.WHITE;
        mFlashBtn.setImageTintList(ColorStateList.valueOf(c));
        mCamBtn.setImageTintList(ColorStateList.valueOf(c));
    }

    public void prepareForOpen() {
        updateLayoutForOrientation();
        updateShortcutInk();
        mGlassEngine.onReady(() -> {
            updateShortcutInk();
            invalidate();
            mCompactClock.invalidate();
        });
        mCompactClock.refreshTime();
    }

    public void setReveal(float p) {
        mReveal = p;
        com.android.systemui.statusbar.NotificationShadeDepthController.get(mCtx)
                .setShadeExpansion(this, p);
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child.getVisibility() == GONE) continue;
            child.setTranslationY((p - 1f) * getHeight());
            child.setAlpha(p * p * (3f - 2f * p));
        }
        invalidate();
    }

    @Override
    protected void onDetachedFromWindow() {
        com.android.systemui.statusbar.NotificationShadeDepthController.get(mCtx).clearBlur(this);
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        mGlassEngine.drawBackdrop(canvas, getWidth(), getHeight(), mReveal);
    }

    private int getStatusBarHeight() {
        int id = mCtx.getResources().getIdentifier("status_bar_height", "dimen", "android");
        return id > 0 ? mCtx.getResources().getDimensionPixelSize(id) : dp(28);
    }

    private int dp(float v) { return Math.round(v * mDensity); }
}
