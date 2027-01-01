package com.android.systemui.qs.ios;

import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.TypedArray;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.Window;
import android.widget.Button;
import android.widget.Switch;
import android.widget.TextView;

import com.android.systemui.R;

/**
 * Look of an iOS 26 alert for every dialog of SystemUI: a glass card with capsule buttons. Only
 * colours, shapes and the placement of the buttons change; text, listeners, touch filtering and
 * window flags stay those of the dialog.
 */
public final class IosDialogGlass {
    private static final float CORNER_DP = 34f;
    private static final int INSET_X_DP = 24, INSET_Y_DP = 16;
    private static final int BLUE = 0xFF0066D6;

    private IosDialogGlass() {}

    /** Call before show(). */
    public static void apply(Dialog dialog) {
        dialog.create();
        apply(dialog.getWindow());
    }

    /** Call once the content of the window is in place. */
    public static void apply(Window window) {
        if (window == null) return;
        View decor = window.getDecorView();
        ViewGroup content = window.findViewById(android.R.id.content);
        if (content == null || content.getChildCount() == 0
                || decor.getTag(R.id.ios_window_glass) != null) {
            return;
        }
        Context context = window.getContext();
        float density = context.getResources().getDisplayMetrics().density;
        float corner = CORNER_DP * density;
        boolean light = hasDarkText(context);
        int x = Math.round(INSET_X_DP * density), y = Math.round(INSET_Y_DP * density);
        window.setBackgroundDrawable(new InsetDrawable(new IosGlassCard(context, CORNER_DP,
                light ? IosGlassCard.FILM_LIGHT : IosGlassCard.FILM_DARK), x, y, x, y));
        // A shadow would show through the card.
        window.setElevation(0f);

        View panel = content.getChildAt(0);
        panel.setBackground(null);
        panel.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(),
                        Math.min(corner, view.getHeight() / 2f));
            }
        });
        panel.setClipToOutline(true);

        int ink = light ? 0xF2000000 : 0xFFFFFFFF;
        View title = decor.findViewById(com.android.internal.R.id.alertTitle);
        if (title instanceof TextView) {
            ((TextView) title).setTextColor(ink);
            ((TextView) title).setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        }
        View message = decor.findViewById(android.R.id.message);
        if (message instanceof TextView) {
            ((TextView) message).setTextColor(light ? 0xD9000000 : 0xD9FFFFFF);
            ((TextView) message).setLinkTextColor(light ? 0xFF0058C4 : 0xFF8AB8FF);
            ((TextView) message).setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        }
        styleControls(panel);
        styleButtons(decor.findViewById(com.android.internal.R.id.buttonPanel), ink, light);

        IosWindowGlass glass = new IosWindowGlass(decor, g -> g.add(decor, corner));
        decor.setTag(R.id.ios_window_glass, glass);
    }

    /** The card has to match the text of the theme, which does not always follow night mode. */
    private static boolean hasDarkText(Context context) {
        TypedArray a = context.obtainStyledAttributes(new int[] {android.R.attr.textColorPrimary});
        int text = a.getColor(0, Color.BLACK);
        a.recycle();
        return Color.luminance(text) < 0.5f;
    }

    private static void styleControls(View view) {
        if (view instanceof Switch) {
            Switch toggle = (Switch) view;
            toggle.setThumbTintList(null);
            toggle.setTrackTintList(null);
            toggle.setThumbDrawable(view.getContext().getDrawable(R.drawable.ios_switch_thumb));
            toggle.setTrackDrawable(view.getContext().getDrawable(R.drawable.ios_switch_track));
            toggle.setSwitchMinWidth(0);
        } else if (view instanceof TextView && view.getClass() != Button.class) {
            // Secondary text of the theme is too faint on a translucent card.
            TextView text = (TextView) view;
            int alpha = Color.alpha(text.getCurrentTextColor());
            if (text.isEnabled() && alpha > 0 && alpha < 0xCC) {
                text.setTextColor(text.getTextColors().withAlpha(0xCC));
            }
        } else if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) styleControls(group.getChildAt(i));
        }
    }

    private static void styleButtons(View buttonPanel, int ink, boolean light) {
        if (!(buttonPanel instanceof ViewGroup)) return;
        ViewGroup panel = (ViewGroup) buttonPanel;
        ButtonRow row = new ButtonRow(panel.getContext());
        int visible = 0;
        for (int id : new int[] {android.R.id.button3, android.R.id.button2,
                android.R.id.button1}) {
            View button = panel.findViewById(id);
            if (!(button instanceof Button)) continue;
            if (button.getVisibility() == View.VISIBLE) visible++;
            ((ViewGroup) button.getParent()).removeView(button);
            row.addView(button);
        }
        if (row.getChildCount() == 0) return;
        // Choices weigh the same, so that no dialog pushes towards granting something.
        int fill = visible == 1 ? BLUE : light ? 0x1A000000 : 0x26FFFFFF;
        for (int i = 0; i < row.getChildCount(); i++) {
            styleCapsule((Button) row.getChildAt(i), fill, visible == 1 ? Color.WHITE : ink);
        }
        panel.removeAllViews();
        panel.addView(row, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    /** For a button which a dialog has in its own layout. */
    public static void styleButton(Button button, boolean primary) {
        boolean light = hasDarkText(button.getContext());
        styleCapsule(button, primary ? BLUE : light ? 0x1A000000 : 0x26FFFFFF,
                primary || !light ? Color.WHITE : 0xF2000000);
    }

    private static void styleCapsule(Button button, int fill, int ink) {
        float density = button.getResources().getDisplayMetrics().density;
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(24f * density);
        button.setBackgroundTintList(null);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33808080), shape, null));
        int side = Math.round(14f * density), edge = Math.round(8f * density);
        button.setPadding(side, edge, side, edge);
        button.setMinimumWidth(0);
        button.setMinWidth(0);
        button.setMinHeight(Math.round(48f * density));
        button.setGravity(Gravity.CENTER);
        button.setAllCaps(false);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setTextColor(new ColorStateList(
                new int[][] {{-android.R.attr.state_enabled}, {}},
                new int[] {ink & 0x00FFFFFF | 0x66000000, ink}));
    }

    /** Equal capsules side by side, or below each other when a label would not fit. */
    private static final class ButtonRow extends ViewGroup {
        private final int mGap, mSide, mTop, mBottom;
        private boolean mStacked;

        ButtonRow(Context context) {
            super(context);
            float density = context.getResources().getDisplayMetrics().density;
            mGap = Math.round(8f * density);
            mSide = Math.round(16f * density);
            mTop = Math.round(8f * density);
            mBottom = Math.round(16f * density);
            // The alert keeps this much for its buttons before it gives room to the content.
            setMinimumHeight(mTop + Math.round(48f * density) + mBottom);
        }

        @Override
        protected void onMeasure(int widthSpec, int heightSpec) {
            int any = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
            int count = 0, widest = 0;
            for (int i = 0; i < getChildCount(); i++) {
                View child = getChildAt(i);
                if (child.getVisibility() == GONE) continue;
                child.measure(any, any);
                widest = Math.max(widest, child.getMeasuredWidth());
                count++;
            }
            int gaps = mGap * Math.max(0, count - 1);
            int wanted = widest * count + gaps + 2 * mSide;
            int width = MeasureSpec.getMode(widthSpec) == MeasureSpec.UNSPECIFIED
                    ? wanted : MeasureSpec.getSize(widthSpec);
            mStacked = wanted > width;
            if (MeasureSpec.getMode(widthSpec) == MeasureSpec.AT_MOST) {
                width = Math.min(width, mStacked ? widest + 2 * mSide : wanted);
            }
            int cell = Math.max(0, mStacked || count == 0 ? width - 2 * mSide
                    : (width - 2 * mSide - gaps) / count);
            int height = 0;
            for (int i = 0; i < getChildCount(); i++) {
                View child = getChildAt(i);
                if (child.getVisibility() == GONE) continue;
                child.measure(MeasureSpec.makeMeasureSpec(cell, MeasureSpec.EXACTLY), any);
                height = mStacked ? height + child.getMeasuredHeight()
                        : Math.max(height, child.getMeasuredHeight());
            }
            if (mStacked) height += gaps;
            setMeasuredDimension(width, resolveSize(count == 0 ? 0 : mTop + height + mBottom,
                    heightSpec));
        }

        @Override
        protected void onLayout(boolean changed, int l, int t, int r, int b) {
            boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
            int count = getChildCount();
            int x = mSide, y = mTop;
            for (int i = 0; i < count; i++) {
                // The positive button is the last child: at the end of a row, on top of a stack.
                View child = getChildAt(mStacked || rtl ? count - 1 - i : i);
                if (child.getVisibility() == GONE) continue;
                child.layout(x, y, x + child.getMeasuredWidth(), y + child.getMeasuredHeight());
                if (mStacked) y += child.getMeasuredHeight() + mGap;
                else x += child.getMeasuredWidth() + mGap;
            }
        }

        @Override
        public boolean shouldDelayChildPressedState() { return false; }
    }
}
