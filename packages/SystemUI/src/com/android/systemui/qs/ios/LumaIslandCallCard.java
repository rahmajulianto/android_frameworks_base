package com.android.systemui.qs.ios;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.Chronometer;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Space;
import android.widget.TextView;

import com.android.systemui.R;

/**
 * The opened island of a call. Sizes in dp and sp were measured in a picture of iOS 26 with three
 * pixels per point.
 */
final class LumaIslandCallCard extends LinearLayout {
    static final float RADIUS = 50f;
    private static final float PAD = 20f;
    private static final float CIRCLE = 50f;
    private static final float ROW_GAP = 16.7f;
    private static final float BUTTON_GAP = 21f;
    private static final float TEXT_GAP = 11.3f;
    /** The text block stands a little lower than the middle of the picture. */
    private static final float TEXT_DROP = 11f;
    private static final float NAME_SP = 16f;
    private static final float TIME_SP = 15f;
    private static final float MONOGRAM = 23f;

    private static final int GREY_TEXT = 0xff8e8e93;
    private static final int GREY = 0xff2a2a2c;
    private static final int RED = 0xfffc3f41;
    private static final int GREEN = 0xff30d158;
    private static final int MONOGRAM_TOP = 0xff555166;
    private static final int MONOGRAM_BOTTOM = 0xff2c2249;

    interface Actions {
        void speaker();
        void mute();
        void more();
        void end();
        void answer();
        void decline();
        void info();
    }

    private final float mDensity;
    private ImageView mSpeaker;
    private ImageView mMute;

    LumaIslandCallCard(Context context, LumaCapsule c, LumaIslandCalls.Call call,
            Actions actions) {
        super(context);
        mDensity = context.getResources().getDisplayMetrics().density;
        setOrientation(VERTICAL);
        // The window is left to right for the camera; the card follows the language.
        setLayoutDirection(context.getResources().getConfiguration().getLayoutDirection());
        int pad = dp(PAD);
        setPadding(pad, pad, pad, pad);

        LinearLayout top = new LinearLayout(context);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(portrait(c, call), new LayoutParams(dp(CIRCLE), dp(CIRCLE)));
        LinearLayout text = new LinearLayout(context);
        text.setOrientation(VERTICAL);
        TextView name = new TextView(context);
        name.setText(c.title);
        style(name, NAME_SP, Color.WHITE, 600);
        LayoutParams textLp = new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        textLp.setMarginStart(dp(TEXT_GAP));
        textLp.setMarginEnd(dp(8));
        if (call.incoming) {
            // As in an iOS call banner: the small line stands above the name.
            if (!c.detail.isEmpty()) text.addView(small(c.detail));
            text.addView(name);
            top.addView(text, textLp);
            top.addView(button(R.drawable.ic_luma_call_end, RED, R.string.luma_call_decline,
                    actions::decline));
            View answer = button(R.drawable.ic_luma_call_answer, GREEN,
                    R.string.luma_call_answer, actions::answer);
            ((LayoutParams) answer.getLayoutParams()).setMarginStart(dp(14));
            top.addView(answer);
            addView(top);
            return;
        }
        text.addView(name);
        if (c.rightKind == LumaCapsule.RIGHT_CLOCK) text.addView(clock(c));
        else if (!c.detail.isEmpty()) text.addView(small(c.detail));
        if (text.getChildCount() > 1) text.setPadding(0, dp(TEXT_DROP), 0, 0);
        top.addView(text, textLp);
        if (call.info != null) {
            top.addView(button(R.drawable.ic_luma_call_info, Color.TRANSPARENT,
                    R.string.luma_call_info, actions::info));
        }
        addView(top);

        LinearLayout row = new LinearLayout(context);
        int count = (call.hasSpeaker() ? 1 : 0) + (call.canMute ? 1 : 0)
                + (c.intent != null ? 1 : 0) + (call.hasEnd() ? 1 : 0);
        boolean spread = count > 2;
        row.setGravity(Gravity.END);
        if (call.hasSpeaker()) {
            mSpeaker = button(R.drawable.ic_luma_call_speaker, GREY, R.string.luma_call_speaker,
                    actions::speaker);
            makeSwitch(mSpeaker);
            add(row, mSpeaker, spread);
        }
        if (call.canMute) {
            mMute = button(R.drawable.ic_luma_call_mic, GREY, R.string.luma_call_mute,
                    actions::mute);
            makeSwitch(mMute);
            add(row, mMute, spread);
        }
        if (c.intent != null) {
            add(row, button(R.drawable.ic_luma_call_more, GREY, R.string.luma_call_more,
                    actions::more), spread);
        }
        if (call.hasEnd()) {
            add(row, button(R.drawable.ic_luma_call_end, RED, R.string.luma_call_end,
                    actions::end), spread);
        }
        if (count > 0) {
            LayoutParams lp = new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(ROW_GAP);
            addView(row, lp);
        }
    }

    /** Shows the real state without new views, so that the accessibility focus stays. */
    void setAudio(boolean speakerOn, boolean muted) {
        if (mSpeaker != null && setOn(mSpeaker, speakerOn)) {
            mSpeaker.setBackground(circle(speakerOn ? Color.WHITE : GREY));
            mSpeaker.setColorFilter(speakerOn ? Color.BLACK : Color.WHITE);
        }
        if (mMute != null && setOn(mMute, muted)) {
            mMute.setImageResource(muted ? R.drawable.ic_luma_call_mic_off
                    : R.drawable.ic_luma_call_mic);
        }
    }

    private static boolean setOn(ImageView button, boolean on) {
        if (button.isActivated() == on) return false;
        button.setActivated(on);
        button.sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_CLICKED);
        return true;
    }

    private static void makeSwitch(View button) {
        button.setAccessibilityDelegate(new AccessibilityDelegate() {
            @Override
            public void onInitializeAccessibilityNodeInfo(View host,
                    AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(android.widget.Switch.class.getName());
                info.setCheckable(true);
                info.setChecked(host.isActivated());
            }

            @Override
            public void onInitializeAccessibilityEvent(View host, AccessibilityEvent event) {
                super.onInitializeAccessibilityEvent(host, event);
                event.setClassName(android.widget.Switch.class.getName());
                event.setChecked(host.isActivated());
            }
        });
    }

    private int dp(float value) {
        return Math.round(value * mDensity);
    }

    private void add(LinearLayout row, View button, boolean spread) {
        if (row.getChildCount() > 0) {
            row.addView(new Space(getContext()), spread ? new LayoutParams(0, 1, 1f)
                    : new LayoutParams(dp(BUTTON_GAP), 1));
        }
        row.addView(button);
    }

    private ImageView button(int icon, int colour, int label, Runnable action) {
        ImageView button = new ImageView(getContext());
        button.setImageResource(icon);
        button.setBackground(circle(colour));
        button.setContentDescription(getContext().getString(label));
        button.setAccessibilityDelegate(new AccessibilityDelegate() {
            @Override
            public void onInitializeAccessibilityNodeInfo(View host,
                    AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(Button.class.getName());
            }
        });
        button.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            action.run();
        });
        button.setLayoutParams(new LayoutParams(dp(CIRCLE), dp(CIRCLE)));
        return button;
    }

    private static Drawable circle(int colour) {
        GradientDrawable mask = new GradientDrawable();
        mask.setShape(GradientDrawable.OVAL);
        mask.setColor(Color.WHITE);
        GradientDrawable fill = null;
        if (colour != Color.TRANSPARENT) {
            fill = new GradientDrawable();
            fill.setShape(GradientDrawable.OVAL);
            fill.setColor(colour);
        }
        return new RippleDrawable(ColorStateList.valueOf(
                colour == Color.WHITE ? 0x33000000 : 0x33ffffff), fill, mask);
    }

    private View portrait(LumaCapsule c, LumaIslandCalls.Call call) {
        if (call.photo != null) {
            ImageView photo = new ImageView(getContext());
            photo.setImageBitmap(call.photo);
            photo.setScaleType(ImageView.ScaleType.CENTER_CROP);
            photo.setClipToOutline(true);
            photo.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View v, Outline outline) {
                    outline.setOval(0, 0, v.getWidth(), v.getHeight());
                }
            });
            return photo;
        }
        GradientDrawable circle = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[] {MONOGRAM_TOP, MONOGRAM_BOTTOM});
        circle.setShape(GradientDrawable.OVAL);
        String initials = call.hidden ? "" : initials(c.title);
        if (initials.isEmpty()) {
            ImageView person = new ImageView(getContext());
            person.setImageResource(R.drawable.ic_luma_call_person);
            person.setBackground(circle);
            return person;
        }
        TextView monogram = new TextView(getContext());
        monogram.setText(initials);
        style(monogram, 0, Color.WHITE, 700);
        // Not sp: the letters have to fit into the circle.
        monogram.setTextSize(TypedValue.COMPLEX_UNIT_PX, MONOGRAM * mDensity);
        monogram.setEllipsize(null);
        monogram.setGravity(Gravity.CENTER);
        monogram.setBackground(circle);
        monogram.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        return monogram;
    }

    /** First letters of the first and the last word, or nothing for a number. */
    static String initials(String name) {
        String[] words = name.trim().split("\\s+");
        String first = initial(words[0]);
        if (first.isEmpty() || words.length == 1) return first;
        return first + initial(words[words.length - 1]);
    }

    private static String initial(String word) {
        if (word.isEmpty()) return "";
        int letter = word.codePointAt(0);
        return Character.isLetter(letter)
                ? new String(Character.toChars(Character.toUpperCase(letter))) : "";
    }

    private TextView small(String text) {
        TextView view = new TextView(getContext());
        view.setText(text);
        style(view, TIME_SP, GREY_TEXT, 400);
        return view;
    }

    private Chronometer clock(LumaCapsule c) {
        Chronometer clock = new Chronometer(getContext());
        style(clock, TIME_SP, GREY_TEXT, 400);
        clock.setFontFeatureSettings("tnum");
        clock.setCountDown(c.clockDown);
        clock.setOnChronometerTickListener(v -> {
            // "9:41" instead of "09:41".
            CharSequence time = v.getText();
            if (time.length() == 5 && time.charAt(0) == '0') v.setText(time.subSequence(1, 5));
        });
        clock.setBase(c.clockBase);
        clock.start();
        return clock;
    }

    private static void style(TextView view, float sp, int colour, int weight) {
        if (sp > 0) view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        view.setTextColor(colour);
        view.setSingleLine(true);
        view.setEllipsize(TextUtils.TruncateAt.END);
        view.setIncludeFontPadding(false);
        view.setTypeface(Typeface.create(Typeface.create("sans-serif", Typeface.NORMAL), weight,
                false));
        view.setTextAlignment(TEXT_ALIGNMENT_VIEW_START);
    }
}
