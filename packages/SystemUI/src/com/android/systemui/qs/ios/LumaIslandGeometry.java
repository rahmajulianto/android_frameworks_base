package com.android.systemui.qs.ios;

import android.content.Context;
import android.graphics.Rect;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.DisplayCutout;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.TextView;

import com.android.systemui.R;
import com.android.systemui.statusbar.StatusBarIconView;
import com.android.systemui.statusbar.StatusIconDisplayable;

/**
 * Every size, distance and duration of the Dynamic Island, and the arithmetic that places it.
 * Tune the numbers here only. Lengths are dp and texts are sp, unless the name says otherwise.
 */
final class LumaIslandGeometry {
    // Capsule on the status bar row, split by the camera.
    // Measured in the reference video: 84 px high and attached to the top of the screen.
    static final float CAMERA_HEIGHT = 32f;
    static final float CAMERA_GAP = 8f;
    static final float STATUS_BAR_GAP = 4f;
    static final float MIN_ELASTIC_SIDE = 44f;
    static final float MAX_ELASTIC_SIDE = 118f;
    // Smallest total widths per event from the same video; longer content widens the capsule.
    static final float WIDTH_VOLUME = 197f;
    static final float WIDTH_LOCATION = 200f;
    static final float WIDTH_RADIO = 177f;
    static final float WIDTH_RINGER = 161f;
    static final float WIDTH_MEDIA = 109f;

    // Capsule below the status bar. Widths are the minimum; longer content widens the capsule.
    static final float BELOW_GAP = 5f;
    static final float BELOW_HEIGHT = 34f;
    static final float BELOW_MIN_WIDTH = 132f;
    static final float BELOW_MEDIA_WIDTH = 112f;
    static final float BELOW_VOLUME_SCREEN_SHARE = 0.39f;
    static final float MESSAGE_WIDTH = 264f;
    static final float MESSAGE_HEIGHT = 46f;

    // Compact content.
    static final float COMPACT_PAD = 10.5f;
    static final float COMPACT_PAD_BADGE = 5.7f;
    static final float COMPACT_CENTRE_GAP = 14f;
    static final float GLYPH = 18f;
    static final float BADGE = 22.5f;
    static final float BADGE_PAD = 4f;
    static final float PICTURE = 22f;
    static final float PICTURE_RADIUS = 5f;
    static final float RING = 20f;
    static final float LABEL_GAP = 4f;
    static final float COMPACT_TEXT = 14f;
    static final int MAX_TEXT_LENGTH = 22;
    static final float[] MEDIA_WAVE = {5f, 10f, 15f, 8f, 5f};
    /** Voice note bars from the reference app: 30, 14, 22, 16, 28 and 20 of 116. */
    static final float[] VOICE_WAVE = {15f, 7f, 11f, 8f, 14f, 10f};
    static final float WAVE_BAR = 2.4f;
    static final float WAVE_GAP = 2f;

    // Detail view.
    static final float DETAIL_GAP = 6f;
    static final float DETAIL_MAX_WIDTH = 375f;
    static final float DETAIL_SCREEN_MARGIN = 12f;
    static final float DETAIL_RADIUS = 28f;
    static final float DETAIL_PAD = 16f;
    static final float DETAIL_ICON = 42f;
    static final float DETAIL_ICON_PAD = 9f;
    static final float DETAIL_RING = 46f;
    static final float DETAIL_TITLE = 15f;
    static final float DETAIL_TEXT = 13f;
    static final float DETAIL_NUMBER = 24f;
    static final float DETAIL_BAR = 6f;
    static final float DETAIL_BUTTON = 40f;

    // Milliseconds.
    static final long MORPH_MS = 260;
    static final long ENTER_MS = 220;
    static final long EXIT_MS = 350;
    /** The capsule passes its final width by 8% at 0.3 s and rests at about 0.8 s. */
    static final long SPRING_MS = 800;
    static final float SPRING_ROOM = 0.1f;
    /** A new event first squeezes the capsule that is already there. */
    static final long SQUEEZE_MS = 110;
    static final float SQUEEZE = 0.8f;
    static final long CONTENT_FADE_MS = 140;
    /** Minimum life of an opened detail view of a timed capsule. */
    static final long DETAIL_MS = 8000;
    static final long AFTER_DETAIL_MS = 1200;

    /** Damped spring with the overshoot and peak time above. */
    static final android.view.animation.Interpolator SPRING = t -> {
        if (t >= 1f) return 1f;
        double time = t * SPRING_MS / 1000d;
        return (float) (1 - Math.exp(-8.43 * time)
                * (Math.cos(10.47 * time) + 0.805 * Math.sin(10.47 * time)));
    };

    /** Result of placing a capsule. Pixels, relative to the screen except {@link #pillTop}. */
    static final class Place {
        boolean camera;
        int width;
        int height;
        float radius;
        int windowX;
        int windowY;
        /** Distance between the window top and the capsule. */
        int pillTop;
        /** Empty strip in the middle that stays free for the camera. */
        int gap;
    }

    private final Context mContext;
    private final WindowManager mWindowManager;

    int screenWidth;
    int statusBarHeight;
    /** Camera cutout in screen coordinates; empty but centred if the display has none. */
    final Rect camera = new Rect();
    /** Free space between the clock and the status icons, or an empty range if unknown. */
    int freeLeft;
    int freeRight;

    LumaIslandGeometry(Context context, WindowManager windowManager) {
        mContext = context;
        mWindowManager = windowManager;
    }

    int dp(float value) {
        return Math.round(value * mContext.getResources().getDisplayMetrics().density);
    }

    /** Reads the display, the cutout and the real position of the status bar content. */
    void measure(View statusBarWindow) {
        Display display = mWindowManager.getDefaultDisplay();
        DisplayMetrics metrics = new DisplayMetrics();
        display.getRealMetrics(metrics);
        screenWidth = metrics.widthPixels;
        DisplayCutout cutout = display.getCutout();
        camera.setEmpty();
        if (cutout != null) camera.set(cutout.getBoundingRectTop());
        if (camera.isEmpty()) camera.set(screenWidth / 2, 0, screenWidth / 2, 0);
        int resource = mContext.getResources().getDimensionPixelSize(
                com.android.internal.R.dimen.status_bar_height);
        statusBarHeight = Math.max(resource, camera.bottom);

        freeLeft = 0;
        freeRight = 0;
        View bar = statusBarWindow == null ? null : statusBarWindow.findViewById(R.id.status_bar);
        if (bar == null || bar.getWidth() != screenWidth) return;
        freeRight = screenWidth;
        narrow(bar, new int[2]);
    }

    private void narrow(View view, int[] position) {
        if (view.getVisibility() != View.VISIBLE || view.getAlpha() == 0f || view.getWidth() == 0
                || view.getId() == R.id.notification_icon_area) {
            return;
        }
        boolean icon = view instanceof StatusIconDisplayable;
        if (icon) {
            StatusIconDisplayable state = (StatusIconDisplayable) view;
            if (!state.isIconVisible() || state.isIconBlocked()
                    || state.getVisibleState() == StatusBarIconView.STATE_HIDDEN) {
                return;
            }
        } else if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) narrow(group.getChildAt(i), position);
            return;
        } else if (view instanceof android.widget.Space || view.getWidth() > screenWidth / 2
                || view instanceof TextView && ((TextView) view).length() == 0) {
            return;
        }
        view.getLocationOnScreen(position);
        int left = position[0] + view.getPaddingLeft();
        int right = position[0] + view.getWidth() - view.getPaddingRight();
        if (left + right < 2 * camera.centerX()) {
            freeLeft = Math.max(freeLeft, right);
        } else {
            freeRight = Math.min(freeRight, left);
        }
    }

    /**
     * Widest content that fits on each side of the camera. The clock stays visible; status icons
     * on the other side are hidden while the capsule covers them.
     */
    int sideLimit() {
        return Math.min(camera.left - freeLeft, screenWidth - camera.right)
                - dp(CAMERA_GAP + STATUS_BAR_GAP);
    }

    /** Collects what the capsule covers between two screen positions. */
    void covered(View view, int left, int right, java.util.List<View> out) {
        if (view.getVisibility() != View.VISIBLE || view.getWidth() == 0) return;
        boolean whole = view instanceof StatusIconDisplayable
                || view.getId() == R.id.notification_icon_area;
        if (!whole && view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                covered(group.getChildAt(i), left, right, out);
            }
            return;
        }
        int[] position = new int[2];
        view.getLocationOnScreen(position);
        if (position[0] < right && position[0] + view.getWidth() > left) out.add(view);
    }

    /** Content width per side that gives the measured total width. */
    int sideFor(float totalDp) {
        return Math.max(0, (dp(totalDp) - camera.width()) / 2 - dp(CAMERA_GAP));
    }

    Place aroundCamera(int side) {
        Place p = new Place();
        p.camera = true;
        p.gap = camera.width() + 2 * dp(CAMERA_GAP);
        p.width = 2 * side + p.gap;
        p.height = Math.max(dp(CAMERA_HEIGHT), camera.bottom);
        p.radius = p.height / 2f;
        p.windowX = camera.centerX() - screenWidth / 2;
        p.pillTop = 0;
        return p;
    }

    Place below(int width, int height, float radius) {
        Place p = new Place();
        p.width = Math.min(width, screenWidth - 2 * dp(DETAIL_SCREEN_MARGIN));
        p.height = height;
        p.radius = radius;
        p.windowY = statusBarHeight + dp(BELOW_GAP);
        return p;
    }

    int detailWidth() {
        return Math.min(dp(DETAIL_MAX_WIDTH), screenWidth - 2 * dp(DETAIL_SCREEN_MARGIN));
    }

    /**
     * The detail view always stands below the status bar. The window keeps its current top, so
     * opening and closing only animates the capsule inside it.
     */
    Place detail(int height, int windowY) {
        Place p = below(detailWidth(), height, dp(DETAIL_RADIUS));
        p.windowY = windowY;
        p.pillTop = Math.max(0, statusBarHeight + dp(DETAIL_GAP) - windowY);
        return p;
    }
}
