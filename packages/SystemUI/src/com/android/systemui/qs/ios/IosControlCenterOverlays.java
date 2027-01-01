package com.android.systemui.qs.ios;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import com.android.systemui.R;

import java.util.List;


/**
 * Full-screen iOS 27 Liquid Glass modal overlays inside Control Center:
 * - Expanded Connectivity Sheet (7 full-width translucent glass pill rows)
 * - Expanded Brightness Overlay (wide vertical capsule + Dark Mode / Night Shift / Auto-Brightness)
 * - Expanded Volume Overlay (3 vertical sliders: Ringtone, Alarm, Media + Mute / Vibrate / Ring)
 * - Expanded Media Player Overlay
 * - iOS 27 Liquid Glass Tint Adjustment Sheet
 */
final class IosControlCenterOverlays extends FrameLayout {

    interface Host {
        boolean isAirplaneOn();
        void toggleAirplane();
        boolean isWifiOn();
        String getWifiSubtitle();
        void toggleWifi();
        void openWifiSettings();
        boolean isBluetoothOn();
        void toggleBluetooth();
        void openBluetoothSettings();
        boolean isMobileDataOn();
        void toggleMobileData();
        boolean isHotspotOn();
        void toggleHotspot();
        boolean isVpnActive();
        void openVpnSettings();
        boolean isLocationOn();
        void toggleLocation();
        void openLocationSettings();

        float getVolumeProgress();
        void setVolumeProgress(float p);
        float getRingVolumeProgress();
        void setRingVolumeProgress(float p);
        float getAlarmVolumeProgress();
        void setAlarmVolumeProgress(float p);
        int getRingerMode();
        void setRingerMode(int mode);

        float getBrightnessProgress();
        void setBrightnessProgress(float p);
        boolean isDarkModeOn();
        void toggleDarkMode();
        boolean isNightShiftOn();
        void toggleNightShift();
        boolean isAutoBrightnessOn();
        void toggleAutoBrightness();

        float getGlassTintLevel();
        void setGlassTintLevel(float v);

        String getMediaTitle();
        String getMediaArtist();
        Bitmap getMediaArt();
        boolean isMediaPlaying();
        void sendMediaPrev();
        void sendMediaPlayPause();
        void sendMediaNext();
        void openMediaOutput();

        void onOverlayVisibilityChanged(boolean visible);
        void onOverlayMoved();
    }

    private static final int GLASS_PILL_TINT = 0x26FFFFFF;
    private static final int GLASS_CIRCLE_TINT = 0x2AFFFFFF;
    private static final int INNER_CIRCLE_OFF = 0x2EFFFFFF;

    private final Context mCtx;
    private final Host mHost;
    private final IosLiquidGlassEngine mGlassEngine;
    private final FrameLayout mStage;
    private final android.graphics.Rect mSeen = new android.graphics.Rect();
    private final Typeface mSfMedium;
    private final Typeface mSfRegular;
    private boolean mShowing = false;
    private Runnable mRefresh;

    IosControlCenterOverlays(Context ctx, Host host) {
        super(ctx);
        mCtx = ctx;
        mHost = host;
        mGlassEngine = IosLiquidGlassEngine.get(ctx);
        mSfMedium = Typeface.create("sans-serif-medium", Typeface.NORMAL);
        mSfRegular = Typeface.create("sans-serif", Typeface.NORMAL);

        setWillNotDraw(false);
        setVisibility(GONE);
        setClickable(true);
        setFocusable(true);
        setFocusableInTouchMode(true);

        mStage = new FrameLayout(ctx);
        addView(mStage, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        setOnClickListener(v -> dismiss());
    }

    @Override
    protected void onDraw(Canvas canvas) {
        mGlassEngine.drawBackdrop(canvas, getWidth(), getHeight(), 1f, 0.35f);
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        if (mShowing && (keyCode == KeyEvent.KEYCODE_ESCAPE || keyCode == KeyEvent.KEYCODE_BACK)) {
            dismiss();
            return true;
        }
        return super.onKeyUp(keyCode, event);
    }

    boolean isShowing() { return mShowing; }

    private void refreshLater(Runnable refresh, long delay) {
        if (mRefresh != null) removeCallbacks(mRefresh);
        mRefresh = refresh;
        postDelayed(refresh, delay);
    }

    void reset() {
        if (mRefresh != null) removeCallbacks(mRefresh);
        animate().cancel();
        mShowing = false;
        setVisibility(GONE);
        mStage.removeAllViews();
        mHost.onOverlayVisibilityChanged(false);
    }

    void dismiss() {
        if (mRefresh != null) removeCallbacks(mRefresh);
        if (!mShowing) return;
        mShowing = false;
        animate().alpha(0f).setDuration(150).setUpdateListener(a -> mHost.onOverlayMoved())
                .withEndAction(() -> {
            setVisibility(GONE);
            mStage.removeAllViews();
            mHost.onOverlayVisibilityChanged(false);
        }).start();
    }

    private void present(View content) {
        boolean refresh = mShowing;
        animate().cancel();
        mStage.removeAllViews();
        mStage.addView(content, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        mShowing = true;
        mHost.onOverlayVisibilityChanged(true);
        setVisibility(VISIBLE);
        requestFocus();
        invalidate();
        if (refresh) {
            setAlpha(1f);
            return;
        }
        setAlpha(0f);
        content.setScaleX(0.93f);
        content.setScaleY(0.93f);
        animate().alpha(1f).setDuration(170).start();
        content.animate().scaleX(1f).scaleY(1f).setDuration(210)
                .setUpdateListener(a -> mHost.onOverlayMoved()).withEndAction(() -> {
            if (mShowing && content.getParent() == mStage) mHost.onOverlayVisibilityChanged(true);
        }).start();
    }

    /** Every pill, card and slider of the overlay is a lens, like the controls it came from. */
    void addGlass(List<float[]> regions, float blurPx) { addGlass(mStage, regions, blurPx); }

    private void addGlass(View v, List<float[]> regions, float blurPx) {
        if (regions.size() >= 30 || v.getVisibility() != VISIBLE) return;
        int w = v.getWidth(), h = v.getHeight();
        boolean glass = v.getBackground() instanceof IosLiquidGlassDrawable;
        if ((glass || v instanceof IosVerticalSlider) && v.getGlobalVisibleRect(mSeen)
                && mSeen.height() >= h * 0.9f) {
            float[] region = IosWindowGlass.region(v, glass
                    ? ((IosLiquidGlassDrawable) v.getBackground()).cornerRadius(w, h)
                    : Math.min(w, h) / 2f, blurPx);
            if (region != null) regions.add(region);
        }
        if (v instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) v;
            for (int i = 0; i < group.getChildCount(); i++) {
                addGlass(group.getChildAt(i), regions, blurPx);
            }
        }
    }

    private void styleSeekBar(SeekBar bar) {
        bar.setProgressDrawable(mCtx.getDrawable(R.drawable.ios_seek_track));
        bar.setThumb(mCtx.getDrawable(R.drawable.ios_seek_thumb));
        // Half the thumb, which would otherwise be cut off at both ends.
        bar.setPadding(dp(19), bar.getPaddingTop(), dp(19), bar.getPaddingBottom());
        bar.setSplitTrack(false);
        bar.setBackground(null);
    }

    private int maxColumnWidth() {
        int sw = mCtx.getResources().getDisplayMetrics().widthPixels;
        return Math.min(sw - dp(44), dp(410));
    }

    // 1. Expanded Connectivity Overlay (7 full-width translucent pill rows)
    void showConnectivityOverlay() {
        ScrollView sv = new ScrollView(mCtx);
        sv.setOnScrollChangeListener((v, x, y, oldX, oldY) -> {
            if (mShowing) mHost.onOverlayMoved();
        });
        sv.setFillViewport(true);
        sv.setVerticalScrollBarEnabled(false);

        LinearLayout wrap = new LinearLayout(mCtx);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setGravity(Gravity.CENTER);
        wrap.setPadding(dp(22), dp(36), dp(22), dp(36));
        wrap.setOnClickListener(v -> dismiss());

        int colW = maxColumnWidth();
        LinearLayout stack = new LinearLayout(mCtx);
        stack.setOrientation(LinearLayout.VERTICAL);
        stack.setOnClickListener(v -> {});

        TextView heading = new TextView(mCtx);
        heading.setText("Connectivity");
        heading.setTextColor(0xF5FFFFFF);
        heading.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f);
        heading.setTypeface(mSfMedium);
        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        hLp.leftMargin = dp(6);
        hLp.bottomMargin = dp(14);
        stack.addView(heading, hLp);

        int gap = dp(10);
        int rowH = dp(64);

        boolean ap = mHost.isAirplaneOn();
        addConnRow(stack, R.drawable.ic_ios_cc_airplane, 0, "Airplane Mode",
                ap ? "On" : "Off", ap, IosGlassTheme.ORANGE_ACTIVE, rowH, 0,
                () -> { mHost.toggleAirplane(); refreshLater(this::showConnectivityOverlay, 240); },
                null);

        boolean wf = mHost.isWifiOn();
        addConnRow(stack, R.drawable.ic_ios_cc_wifi, 0, "Wi-Fi",
                mHost.getWifiSubtitle(), wf, IosGlassTheme.BLUE_ACTIVE, rowH, gap,
                () -> { mHost.toggleWifi(); refreshLater(this::showConnectivityOverlay, 300); },
                () -> { dismiss(); mHost.openWifiSettings(); });

        boolean md = mHost.isMobileDataOn();
        addConnRow(stack, R.drawable.ic_ios_signal_4, 0, "Mobile Data",
                md ? "On" : "Off", md, IosGlassTheme.GREEN_ACTIVE, rowH, gap,
                () -> { mHost.toggleMobileData(); refreshLater(this::showConnectivityOverlay, 300); },
                null);

        boolean bt = mHost.isBluetoothOn();
        addConnRow(stack, R.drawable.ic_ios_cc_bluetooth, 0, "Bluetooth",
                bt ? "On" : "Off", bt, IosGlassTheme.BLUE_ACTIVE, rowH, gap,
                () -> { mHost.toggleBluetooth(); refreshLater(this::showConnectivityOverlay, 300); },
                () -> { dismiss(); mHost.openBluetoothSettings(); });

        boolean hs = mHost.isHotspotOn();
        addConnRow(stack, R.drawable.ic_hotspot, 0, "Personal Hotspot",
                hs ? "On" : "Off", hs, IosGlassTheme.GREEN_ACTIVE, rowH, gap,
                () -> { dismiss(); mHost.toggleHotspot(); },
                () -> { dismiss(); mHost.toggleHotspot(); });

        boolean vpn = mHost.isVpnActive();
        addConnRow(stack, 0, IosGlassTheme.IC_SHIELD, "VPN",
                vpn ? "Connected" : "Off", vpn, IosGlassTheme.BLUE_ACTIVE, rowH, gap,
                () -> { dismiss(); mHost.openVpnSettings(); },
                () -> { dismiss(); mHost.openVpnSettings(); });

        boolean loc = mHost.isLocationOn();
        addConnRow(stack, R.drawable.ic_ios_cc_loc_arrow, 0, "Location",
                loc ? "On" : "Off", loc, IosGlassTheme.BLUE_ACTIVE, rowH, gap,
                () -> { mHost.toggleLocation(); refreshLater(this::showConnectivityOverlay, 240); },
                () -> { dismiss(); mHost.openLocationSettings(); });

        wrap.addView(stack, new LinearLayout.LayoutParams(colW, LayoutParams.WRAP_CONTENT));
        sv.addView(wrap);
        present(sv);
    }

    private void addConnRow(LinearLayout parent, int iconRes, int fallbackGlyphId,
            String title, String sub, boolean active, int activeColor,
            int rowH, int topMargin, Runnable onClick, Runnable onLongClick) {
        LinearLayout pill = new LinearLayout(mCtx);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(dp(11), dp(8), dp(18), dp(8));
        pill.setClickable(true);
        pill.setFocusable(true);
        pill.setContentDescription(title + ", " + sub);

        IosLiquidGlassDrawable bg = new IosLiquidGlassDrawable(
                mCtx, IosLiquidGlassDrawable.MODE_LIVE_SCREEN, 32f, true, GLASS_PILL_TINT);
        bg.attachHost(pill);
        pill.setBackground(bg);
        IosGlassTheme.attachSpringPress(pill);

        FrameLayout circle = new FrameLayout(mCtx);
        GradientDrawable cBg = new GradientDrawable();
        cBg.setShape(GradientDrawable.OVAL);
        cBg.setColor(active ? activeColor : INNER_CIRCLE_OFF);
        circle.setBackground(cBg);

        ImageView iv = new ImageView(mCtx);
        if (iconRes != 0) {
            iv.setImageResource(iconRes);
            iv.setImageTintList(ColorStateList.valueOf(active ? Color.WHITE : 0xD8FFFFFF));
        } else {
            iv.setImageDrawable(new IosGlassTheme.GlyphDrawable(
                    fallbackGlyphId, active ? Color.WHITE : 0xD8FFFFFF));
        }
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        circle.addView(iv, new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER));
        pill.addView(circle, new LinearLayout.LayoutParams(dp(46), dp(46)));

        LinearLayout txt = new LinearLayout(mCtx);
        txt.setOrientation(LinearLayout.VERTICAL);
        txt.setPadding(dp(14), 0, 0, 0);

        TextView tvTitle = new TextView(mCtx);
        tvTitle.setText(title);
        tvTitle.setTextColor(0xF5FFFFFF);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        tvTitle.setTypeface(mSfMedium);
        tvTitle.setSingleLine(true);
        tvTitle.setEllipsize(TextUtils.TruncateAt.END);
        txt.addView(tvTitle);

        TextView tvSub = new TextView(mCtx);
        tvSub.setText(sub);
        tvSub.setTextColor(0xA6FFFFFF);
        tvSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tvSub.setTypeface(mSfRegular);
        tvSub.setSingleLine(true);
        tvSub.setEllipsize(TextUtils.TruncateAt.END);
        txt.addView(tvSub);

        pill.addView(txt, new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        pill.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            if (onClick != null) onClick.run();
        });
        if (onLongClick != null) {
            pill.setOnLongClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                onLongClick.run();
                return true;
            });
        }

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, rowH);
        lp.topMargin = topMargin;
        parent.addView(pill, lp);
    }

    // 2. Expanded Brightness Overlay (wide vertical white capsule + 3 round toggles)
    void showBrightnessOverlay() {
        LinearLayout wrap = new LinearLayout(mCtx);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setGravity(Gravity.CENTER);
        wrap.setPadding(dp(24), dp(32), dp(24), dp(32));
        wrap.setOnClickListener(v -> dismiss());

        boolean land = mCtx.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        int sliderW = dp(land ? 86 : 112);
        int sliderH = dp(land ? 186 : 254);

        IosVerticalSlider bigSlider = new IosVerticalSlider(mCtx, R.drawable.ic_ios_cc_brightness);
        bigSlider.setIconColors(0xFFF5B400, 0xFFF5B400);
        bigSlider.setContentDescription("Brightness");
        bigSlider.setProgress(mHost.getBrightnessProgress());
        bigSlider.setOnChangeListener(new IosVerticalSlider.OnChangeListener() {
            @Override public void onProgressChanged(float p, boolean fromUser) {
                if (fromUser) mHost.setBrightnessProgress(p);
            }
            @Override public void onLongPress() {}
        });
        wrap.addView(bigSlider, new LinearLayout.LayoutParams(sliderW, sliderH));

        LinearLayout toggles = new LinearLayout(mCtx);
        toggles.setOrientation(LinearLayout.HORIZONTAL);
        toggles.setGravity(Gravity.CENTER);
        toggles.setOnClickListener(v -> {});
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        tLp.topMargin = dp(land ? 18 : 28);

        int btnSz = dp(land ? 56 : 64);
        int gap = dp(land ? 20 : 24);

        toggles.addView(buildCircleToggle(
                0, IosGlassTheme.IC_DARK_MODE, "Dark Mode", mHost.isDarkModeOn(),
                0xF8FFFFFF, 0xFF14161A,
                () -> { mHost.toggleDarkMode(); refreshLater(this::showBrightnessOverlay, 260); }),
                circleLp(btnSz, 0));

        toggles.addView(buildCircleToggle(
                0, IosGlassTheme.IC_NIGHT_SHIFT, "Night Shift", mHost.isNightShiftOn(),
                IosGlassTheme.ORANGE_ACTIVE, Color.WHITE,
                () -> { mHost.toggleNightShift(); refreshLater(this::showBrightnessOverlay, 180); }),
                circleLp(btnSz, gap));

        toggles.addView(buildCircleToggle(
                0, IosGlassTheme.IC_TRUE_TONE, "Auto-Brightness", mHost.isAutoBrightnessOn(),
                IosGlassTheme.BLUE_ACTIVE, Color.WHITE,
                () -> { mHost.toggleAutoBrightness(); refreshLater(this::showBrightnessOverlay, 180); }),
                circleLp(btnSz, gap));

        wrap.addView(toggles, tLp);
        present(wrap);
    }

    // 3. Expanded Volume Overlay (3 vertical sliders: Ring, Alarm, Media + 3 ringer circles)
    void showVolumeOverlay() {
        LinearLayout wrap = new LinearLayout(mCtx);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setGravity(Gravity.CENTER);
        wrap.setPadding(dp(20), dp(28), dp(20), dp(28));
        wrap.setOnClickListener(v -> dismiss());

        boolean land = mCtx.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        int sliderW = dp(land ? 64 : 74);
        int sliderH = dp(land ? 178 : 246);
        int sliderGap = dp(land ? 14 : 16);

        LinearLayout sliders = new LinearLayout(mCtx);
        sliders.setOrientation(LinearLayout.HORIZONTAL);
        sliders.setGravity(Gravity.CENTER);
        sliders.setOnClickListener(v -> {});

        IosVerticalSlider ringSlider = new IosVerticalSlider(mCtx, R.drawable.ic_volume_ringer);
        ringSlider.setIconColors(0xFF34C759, 0xFF34C759);
        ringSlider.setContentDescription("Ringtone Volume");
        ringSlider.setProgress(mHost.getRingVolumeProgress());
        ringSlider.setOnChangeListener(new IosVerticalSlider.OnChangeListener() {
            @Override public void onProgressChanged(float p, boolean fromUser) {
                if (fromUser) mHost.setRingVolumeProgress(p);
            }
            @Override public void onLongPress() {}
        });
        sliders.addView(ringSlider, sliderLp(sliderW, sliderH, 0));

        IosVerticalSlider alarmSlider = new IosVerticalSlider(mCtx, R.drawable.ic_volume_alarm);
        alarmSlider.setIconColors(0xFFAF52DE, 0xFFAF52DE);
        alarmSlider.setContentDescription("Alarm Volume");
        alarmSlider.setProgress(mHost.getAlarmVolumeProgress());
        alarmSlider.setOnChangeListener(new IosVerticalSlider.OnChangeListener() {
            @Override public void onProgressChanged(float p, boolean fromUser) {
                if (fromUser) mHost.setAlarmVolumeProgress(p);
            }
            @Override public void onLongPress() {}
        });
        sliders.addView(alarmSlider, sliderLp(sliderW, sliderH, sliderGap));

        IosVerticalSlider mediaSlider = new IosVerticalSlider(mCtx, R.drawable.ic_volume_media);
        mediaSlider.setIconColors(0xFF0A84FF, 0xFF0A84FF);
        mediaSlider.setContentDescription("Media Volume");
        mediaSlider.setProgress(mHost.getVolumeProgress());
        mediaSlider.setOnChangeListener(new IosVerticalSlider.OnChangeListener() {
            @Override public void onProgressChanged(float p, boolean fromUser) {
                if (fromUser) mHost.setVolumeProgress(p);
            }
            @Override public void onLongPress() {}
        });
        sliders.addView(mediaSlider, sliderLp(sliderW, sliderH, sliderGap));

        wrap.addView(sliders, new LinearLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));

        int ringer = mHost.getRingerMode();
        LinearLayout toggles = new LinearLayout(mCtx);
        toggles.setOrientation(LinearLayout.HORIZONTAL);
        toggles.setGravity(Gravity.CENTER);
        toggles.setOnClickListener(v -> {});
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        tLp.topMargin = dp(land ? 16 : 24);

        int btnSz = dp(land ? 56 : 64);
        int gap = dp(land ? 18 : 22);

        toggles.addView(buildCircleToggle(
                R.drawable.ic_volume_ringer_mute, 0, "Mute",
                ringer == AudioManager.RINGER_MODE_SILENT,
                0xF8FFFFFF, 0xFF14161A,
                () -> { mHost.setRingerMode(AudioManager.RINGER_MODE_SILENT); refreshLater(this::showVolumeOverlay, 120); }),
                circleLp(btnSz, 0));

        toggles.addView(buildCircleToggle(
                R.drawable.ic_volume_ringer_vibrate, 0, "Vibrate",
                ringer == AudioManager.RINGER_MODE_VIBRATE,
                0xF8FFFFFF, 0xFF14161A,
                () -> { mHost.setRingerMode(AudioManager.RINGER_MODE_VIBRATE); refreshLater(this::showVolumeOverlay, 120); }),
                circleLp(btnSz, gap));

        toggles.addView(buildCircleToggle(
                R.drawable.ic_volume_ringer, 0, "Ring",
                ringer == AudioManager.RINGER_MODE_NORMAL,
                0xF8FFFFFF, 0xFF14161A,
                () -> { mHost.setRingerMode(AudioManager.RINGER_MODE_NORMAL); refreshLater(this::showVolumeOverlay, 120); }),
                circleLp(btnSz, gap));

        wrap.addView(toggles, tLp);
        present(wrap);
    }

    private LinearLayout.LayoutParams sliderLp(int w, int h, int leftMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, h);
        lp.leftMargin = leftMargin;
        return lp;
    }

    private LinearLayout.LayoutParams circleLp(int sz, int leftMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(sz, sz);
        lp.leftMargin = leftMargin;
        return lp;
    }

    private View buildCircleToggle(int iconRes, int glyphId, String desc, boolean on,
            int activeBg, int activeIconColor, Runnable onClick) {
        FrameLayout circle = new FrameLayout(mCtx);
        circle.setClickable(true);
        circle.setFocusable(true);
        circle.setContentDescription(desc);

        IosLiquidGlassDrawable bg = new IosLiquidGlassDrawable(
                mCtx, IosLiquidGlassDrawable.MODE_LIVE_SCREEN, 32f, true,
                on ? activeBg : GLASS_CIRCLE_TINT);
        bg.setTintColor(on ? activeBg : GLASS_CIRCLE_TINT, on);
        bg.attachHost(circle);
        circle.setBackground(bg);

        ImageView iv = new ImageView(mCtx);
        if (iconRes != 0) {
            iv.setImageResource(iconRes);
            iv.setImageTintList(ColorStateList.valueOf(on ? activeIconColor : 0xF5FFFFFF));
        } else {
            iv.setImageDrawable(new IosGlassTheme.GlyphDrawable(
                    glyphId, on ? activeIconColor : 0xF5FFFFFF));
        }
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        circle.addView(iv, new FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER));
        IosGlassTheme.attachSpringPress(circle);
        circle.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            onClick.run();
        });
        return circle;
    }

    // 4. Expanded Media Player Overlay
    void showMediaOverlay() {
        LinearLayout wrap = new LinearLayout(mCtx);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setGravity(Gravity.CENTER);
        wrap.setPadding(dp(24), dp(36), dp(24), dp(36));
        wrap.setOnClickListener(v -> dismiss());

        int colW = maxColumnWidth();
        LinearLayout card = new LinearLayout(mCtx);
        int height = mCtx.getResources().getDisplayMetrics().heightPixels;
        boolean tall = height > colW + dp(240);
        card.setOrientation(tall ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        card.setPadding(dp(16), dp(16), dp(16), dp(16));
        IosLiquidGlassDrawable cardBg = new IosLiquidGlassDrawable(
                mCtx, IosLiquidGlassDrawable.MODE_LIVE_SCREEN, 28f, false, GLASS_PILL_TINT);
        cardBg.attachHost(card);
        card.setBackground(cardBg);
        card.setOnClickListener(v -> {});

        FrameLayout artBox = new FrameLayout(mCtx);
        GradientDrawable artBg = new GradientDrawable();
        artBg.setColor(0x40FFFFFF);
        artBg.setCornerRadius(dp(18));
        artBox.setBackground(artBg);
        artBox.setClipToOutline(true);

        ImageView artIv = new ImageView(mCtx);
        Bitmap art = mHost.getMediaArt();
        if (art != null) {
            artIv.setImageBitmap(art);
            artIv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            artBox.addView(artIv, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        } else {
            artIv.setImageDrawable(new IosGlassTheme.GlyphDrawable(IosGlassTheme.IC_MUSIC, 0xCCFFFFFF));
            artBox.addView(artIv, new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.CENTER));
        }
        int artSize = tall ? colW - dp(32) : dp(116);
        card.addView(artBox, new LinearLayout.LayoutParams(artSize, artSize));

        LinearLayout right = new LinearLayout(mCtx);
        right.setOrientation(LinearLayout.VERTICAL);
        right.setPadding(tall ? 0 : dp(14), tall ? dp(14) : dp(2), dp(2), dp(2));

        LinearLayout topRow = new LinearLayout(mCtx);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout metaCol = new LinearLayout(mCtx);
        metaCol.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(mCtx);
        title.setText(mHost.getMediaTitle());
        title.setTextColor(0xF5FFFFFF);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        title.setTypeface(mSfMedium);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        metaCol.addView(title);

        String artistStr = mHost.getMediaArtist();
        if (!TextUtils.isEmpty(artistStr)) {
            TextView artist = new TextView(mCtx);
            artist.setText(artistStr);
            artist.setTextColor(0xA6FFFFFF);
            artist.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            artist.setSingleLine(true);
            artist.setEllipsize(TextUtils.TruncateAt.END);
            metaCol.addView(artist);
        }
        topRow.addView(metaCol, new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

        ImageView outBtn = new ImageView(mCtx);
        outBtn.setImageResource(R.drawable.ic_ios_cc_media_output);
        outBtn.setImageTintList(ColorStateList.valueOf(0xE0FFFFFF));
        outBtn.setPadding(dp(4), dp(4), dp(4), dp(4));
        outBtn.setContentDescription("Media output");
        outBtn.setOnClickListener(v -> { dismiss(); mHost.openMediaOutput(); });
        topRow.addView(outBtn, new LinearLayout.LayoutParams(dp(30), dp(30)));
        right.addView(topRow, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        right.addView(new View(mCtx), new LinearLayout.LayoutParams(1, 0, 1f));

        LinearLayout controls = new LinearLayout(mCtx);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        controls.setGravity(Gravity.CENTER_VERTICAL);
        controls.addView(makeMediaBtn(R.drawable.ic_ios_cc_prev, 0xCCFFFFFF, "Previous", mHost::sendMediaPrev),
                new LinearLayout.LayoutParams(0, dp(42), 1f));
        controls.addView(makeMediaBtn(
                mHost.isMediaPlaying() ? R.drawable.ic_ios_cc_pause : R.drawable.ic_ios_cc_play,
                0xF5FFFFFF, "Play or pause",
                () -> { mHost.sendMediaPlayPause(); refreshLater(this::showMediaOverlay, 200); }),
                new LinearLayout.LayoutParams(0, dp(42), 1f));
        controls.addView(makeMediaBtn(R.drawable.ic_ios_cc_next, 0xCCFFFFFF, "Next", mHost::sendMediaNext),
                new LinearLayout.LayoutParams(0, dp(42), 1f));
        right.addView(controls, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        card.addView(right, tall
                ? new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(116))
                : new LinearLayout.LayoutParams(0, dp(116), 1f));
        if (tall) {
            SeekBar volume = new SeekBar(mCtx);
            volume.setContentDescription("Media volume");
            volume.setMax(100);
            volume.setProgress(Math.round(mHost.getVolumeProgress() * 100));
            styleSeekBar(volume);
            volume.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar bar, int progress, boolean user) {
                    if (user) mHost.setVolumeProgress(progress / 100f);
                }
                @Override public void onStartTrackingTouch(SeekBar bar) {}
                @Override public void onStopTrackingTouch(SeekBar bar) {}
            });
            card.addView(volume, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(48)));
        }
        wrap.addView(card, new LinearLayout.LayoutParams(colW, LayoutParams.WRAP_CONTENT));
        present(wrap);
    }

    private View makeMediaBtn(int iconRes, int color, String desc, Runnable action) {
        FrameLayout fl = new FrameLayout(mCtx);
        fl.setClickable(true);
        fl.setFocusable(true);
        fl.setContentDescription(desc);
        ImageView iv = new ImageView(mCtx);
        iv.setImageResource(iconRes);
        iv.setImageTintList(ColorStateList.valueOf(color));
        fl.addView(iv, new FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER));
        IosGlassTheme.attachSpringPress(fl);
        fl.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            action.run();
        });
        return fl;
    }

    // 5. iOS 27 Liquid Glass Tint Slider Sheet (Clear <-> Default <-> Tinted)
    void showGlassTintOverlay() {
        LinearLayout wrap = new LinearLayout(mCtx);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setGravity(Gravity.CENTER);
        wrap.setPadding(dp(24), dp(40), dp(24), dp(40));
        wrap.setOnClickListener(v -> dismiss());

        int colW = maxColumnWidth();
        LinearLayout sheet = new LinearLayout(mCtx);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setPadding(dp(20), dp(20), dp(20), dp(20));
        IosLiquidGlassDrawable bg = new IosLiquidGlassDrawable(
                mCtx, IosLiquidGlassDrawable.MODE_LIVE_SCREEN, 28f, false, GLASS_PILL_TINT);
        bg.attachHost(sheet);
        sheet.setBackground(bg);
        sheet.setOnClickListener(v -> {});

        TextView title = new TextView(mCtx);
        title.setText("Liquid Glass");
        title.setTextColor(0xF5FFFFFF);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17.5f);
        title.setTypeface(mSfMedium);
        sheet.addView(title);

        TextView sub = new TextView(mCtx);
        sub.setText("Atur kejernihan dan difusi permukaan kaca.");
        sub.setTextColor(0xA6FFFFFF);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        sLp.topMargin = dp(4);
        sLp.bottomMargin = dp(16);
        sheet.addView(sub, sLp);

        SeekBar sb = new SeekBar(mCtx);
        styleSeekBar(sb);
        sb.setMax(100);
        sb.setProgress(Math.round(mHost.getGlassTintLevel() * 100f));
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser) {
                    mHost.setGlassTintLevel(progress / 100f);
                    invalidate();
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        sheet.addView(sb, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        LinearLayout ends = new LinearLayout(mCtx);
        ends.setOrientation(LinearLayout.HORIZONTAL);
        TextView l = new TextView(mCtx);
        l.setText("Clear");
        l.setTextColor(0xB8FFFFFF);
        l.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        TextView m = new TextView(mCtx);
        m.setText("Default");
        m.setTextColor(0xF5FFFFFF);
        m.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        m.setGravity(Gravity.CENTER);
        TextView r = new TextView(mCtx);
        r.setText("Tinted");
        r.setTextColor(0xB8FFFFFF);
        r.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        r.setGravity(Gravity.END);
        ends.addView(l, new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        ends.addView(m, new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        ends.addView(r, new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams eLp = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        eLp.topMargin = dp(6);
        sheet.addView(ends, eLp);

        wrap.addView(sheet, new LinearLayout.LayoutParams(colW, LayoutParams.WRAP_CONTENT));
        present(wrap);
    }

    private int dp(float v) { return IosGlassTheme.dp(mCtx, v); }
}

