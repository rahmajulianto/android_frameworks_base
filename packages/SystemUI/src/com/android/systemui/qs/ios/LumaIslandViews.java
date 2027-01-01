package com.android.systemui.qs.ios;

import static com.android.systemui.qs.ios.LumaCapsule.say;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.animation.Animation;
import android.view.animation.ScaleAnimation;
import android.widget.Chronometer;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.android.internal.graphics.ColorUtils;
import com.android.systemui.R;

/** Builds the compact and the detail content of a {@link LumaCapsule}. */
final class LumaIslandViews {
    private static final int BLACK = 0xff050507;
    private static final int SECONDARY = 0xd8ffffff;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;

    private final Context mContext;
    private final LumaIslandGeometry mSize;

    LumaIslandViews(Context context, LumaIslandGeometry size) {
        mContext = context;
        mSize = size;
    }

    private int dp(float value) {
        return mSize.dp(value);
    }

    /** The accent colour, lightened until it is readable as text on the black capsule. */
    static int readable(int accent) {
        int colour = accent | 0xff000000;
        for (int i = 0; i < 8 && ColorUtils.calculateContrast(colour, BLACK) < 4.5; i++) {
            colour = ColorUtils.blendARGB(colour, Color.WHITE, 0.14f);
        }
        return colour;
    }

    // ---- compact ----

    View left(LumaCapsule c, boolean shortened) {
        LinearLayout side = row();
        side.setPadding(dp(c.badge && c.picture == null ? LumaIslandGeometry.COMPACT_PAD_BADGE
                : LumaIslandGeometry.COMPACT_PAD - (c.picture == null ? 0 : 2)), 0, 0, 0);
        side.addView(icon(c, LumaIslandGeometry.GLYPH, LumaIslandGeometry.BADGE,
                LumaIslandGeometry.BADGE_PAD, LumaIslandGeometry.PICTURE,
                c.kind == LumaCapsule.MEDIA ? LumaIslandGeometry.PICTURE / 2f
                        : LumaIslandGeometry.PICTURE_RADIUS));
        if (c.left != null && !shortened) {
            TextView word = label(c.left, LumaIslandGeometry.COMPACT_TEXT, Color.WHITE, true);
            word.setPadding(dp(LumaIslandGeometry.LABEL_GAP), 0, 0, 0);
            side.addView(word);
        }
        return side;
    }

    View right(LumaCapsule c, boolean shortened) {
        LinearLayout side = row();
        side.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        side.setPadding(0, 0, dp(LumaIslandGeometry.COMPACT_PAD), 0);
        int colour = readable(c.accent);
        switch (c.rightKind) {
            case LumaCapsule.RIGHT_WAVE:
                addWave(side, c, c.kind == LumaCapsule.MEDIA ? Color.WHITE : colour);
                break;
            case LumaCapsule.RIGHT_RING:
                int ring = dp(LumaIslandGeometry.RING);
                side.addView(new Ring(mContext, c.level, colour, false),
                        new LinearLayout.LayoutParams(ring, ring));
                break;
            case LumaCapsule.RIGHT_CLOCK:
                side.addView(clock(c, LumaIslandGeometry.COMPACT_TEXT, colour));
                break;
            default:
                String text = shortened && c.rightShort != null ? c.rightShort : c.right;
                if (text.length() > LumaIslandGeometry.MAX_TEXT_LENGTH) {
                    text = text.substring(0, LumaIslandGeometry.MAX_TEXT_LENGTH - 1).trim()
                            + "\u2026";
                }
                side.addView(label(text, LumaIslandGeometry.COMPACT_TEXT, colour, true));
        }
        return side;
    }

    /** Joins the two halves around an empty strip of the given width. */
    View split(View left, View right, int side, int gap) {
        FrameLayout both = new FrameLayout(mContext);
        both.addView(left, new FrameLayout.LayoutParams(side, MATCH, Gravity.LEFT));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(side, MATCH, Gravity.LEFT);
        lp.leftMargin = side + gap;
        both.addView(right, lp);
        return both;
    }

    View joined(View left, View right) {
        LinearLayout both = row();
        both.addView(left, new LinearLayout.LayoutParams(WRAP, MATCH));
        both.addView(right, new LinearLayout.LayoutParams(0, MATCH, 1f));
        return both;
    }

    /** Two-line notification preview, only used below the status bar. */
    View message(LumaCapsule c) {
        LinearLayout row = row();
        row.setPadding(dp(10), 0, dp(14), 0);
        row.addView(icon(c, 20, 26, 5, 26, 7));
        LinearLayout text = column();
        text.setPadding(dp(10), 0, 0, 0);
        text.addView(label(c.title, 12.5f, readable(c.accent), true));
        if (!c.detail.isEmpty()) text.addView(label(c.detail, 11.5f, SECONDARY, false));
        row.addView(text, new LinearLayout.LayoutParams(0, WRAP, 1f));
        return row;
    }

    // ---- detail ----

    /**
     * @param dismiss closes the capsule
     * @param opened runs after one of the source notification's own actions was sent
     */
    View detail(LumaCapsule c, Runnable open, Runnable dismiss, Runnable opened) {
        LinearLayout column = column();
        int pad = dp(LumaIslandGeometry.DETAIL_PAD);
        column.setPadding(pad, pad, pad, pad);
        int colour = readable(c.accent);

        LinearLayout top = row();
        top.addView(icon(c, LumaIslandGeometry.DETAIL_ICON - 12, LumaIslandGeometry.DETAIL_ICON,
                LumaIslandGeometry.DETAIL_ICON_PAD, LumaIslandGeometry.DETAIL_ICON, 10));
        LinearLayout text = column();
        text.setPadding(dp(12), 0, dp(8), 0);
        text.addView(label(c.title, LumaIslandGeometry.DETAIL_TITLE, Color.WHITE, true));
        if (!c.detail.isEmpty()) {
            TextView body = label(c.detail, LumaIslandGeometry.DETAIL_TEXT, SECONDARY, false);
            body.setSingleLine(false);
            body.setMaxLines(3);
            text.addView(body);
        }
        top.addView(text, new LinearLayout.LayoutParams(0, WRAP, 1f));
        if (c.rightKind == LumaCapsule.RIGHT_RING && c.level >= 0) {
            int ring = dp(LumaIslandGeometry.DETAIL_RING);
            top.addView(new Ring(mContext, c.level, colour, true),
                    new LinearLayout.LayoutParams(ring, ring));
        } else if (c.rightKind == LumaCapsule.RIGHT_CLOCK) {
            top.addView(clock(c, LumaIslandGeometry.DETAIL_NUMBER, colour));
        } else if (c.rightKind == LumaCapsule.RIGHT_WAVE) {
            addWave(top, c, colour);
        } else if (c.level >= 0) {
            top.addView(label(c.level + "%", LumaIslandGeometry.DETAIL_NUMBER, colour, true));
        }
        column.addView(top);

        if (c.showBar && c.level >= 0) {
            column.addView(new Bar(mContext, c.level, colour),
                    below(dp(LumaIslandGeometry.DETAIL_BAR), 12));
        } else if (c.step >= 0) {
            column.addView(steps(c, colour), below(dp(18), 10));
        }

        LinearLayout buttons = row();
        for (LumaCapsule.Action action : c.actions) {
            addButton(buttons, action.label, false, () -> {
                send(action.intent);
                opened.run();
            });
        }
        if (c.kind == LumaCapsule.MESSAGE) {
            if (c.intent != null) addButton(buttons, say(mContext, "Open", "Buka"), true, open);
            addButton(buttons, say(mContext, "Dismiss", "Tutup"), false, dismiss);
        } else if (c.acknowledge) {
            addButton(buttons, say(mContext, "OK", "Oke"), true, dismiss);
        }
        if (buttons.getChildCount() > 0) {
            column.addView(buttons, below(dp(LumaIslandGeometry.DETAIL_BUTTON), 12));
        }
        return column;
    }

    View player(LumaCapsule c, Runnable previous, Runnable toggle, Runnable next) {
        LinearLayout column = column();
        int pad = dp(LumaIslandGeometry.DETAIL_PAD);
        column.setPadding(pad, pad, pad, dp(12));
        LinearLayout top = row();
        top.addView(icon(c, 30, 48, 11, 48, 12));
        LinearLayout text = column();
        text.setPadding(dp(12), 0, 0, 0);
        text.addView(label(c.title, 14.5f, Color.WHITE, true));
        if (!c.detail.isEmpty()) text.addView(label(c.detail, 12.5f, readable(c.accent), false));
        top.addView(text, new LinearLayout.LayoutParams(0, WRAP, 1f));
        column.addView(top);

        LinearLayout controls = row();
        controls.setGravity(Gravity.CENTER);
        addMediaButton(controls, R.drawable.ic_ios_cc_prev,
                say(mContext, "Previous track", "Lagu sebelumnya"), previous);
        addMediaButton(controls, c.playing ? R.drawable.ic_ios_cc_pause
                : R.drawable.ic_ios_cc_play, c.playing ? say(mContext, "Pause", "Jeda")
                : say(mContext, "Play", "Putar"), toggle);
        addMediaButton(controls, R.drawable.ic_ios_cc_next,
                say(mContext, "Next track", "Lagu berikutnya"), next);
        column.addView(controls, below(dp(48), 10));
        return column;
    }

    static boolean send(android.app.PendingIntent intent) {
        if (intent == null) return false;
        try {
            intent.send();
            return true;
        } catch (android.app.PendingIntent.CanceledException e) {
            return false;
        }
    }

    // ---- pieces ----

    private ImageView icon(LumaCapsule c, float glyph, float badge, float badgePad, float picture,
            float radius) {
        ImageView view = new ImageView(mContext);
        float size;
        if (c.picture != null) {
            size = picture;
            // Icons from the package manager are shared; the view must not change their bounds.
            Drawable.ConstantState state = c.picture.getConstantState();
            view.setImageDrawable(state != null ? state.newDrawable() : c.picture);
            view.setScaleType(ImageView.ScaleType.CENTER_CROP);
            view.setClipToOutline(true);
            view.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View v, Outline outline) {
                    outline.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(radius));
                }
            });
        } else if (c.badge) {
            size = badge;
            GradientDrawable circle = new GradientDrawable();
            circle.setShape(GradientDrawable.OVAL);
            circle.setColor(c.accent);
            view.setBackground(circle);
            view.setPadding(dp(badgePad), dp(badgePad), dp(badgePad), dp(badgePad));
            view.setImageResource(c.glyph);
            view.setColorFilter(Color.WHITE);
        } else {
            size = glyph;
            view.setImageResource(c.glyph);
            view.setColorFilter(readable(c.accent));
        }
        view.setLayoutParams(new LinearLayout.LayoutParams(dp(size), dp(size)));
        return view;
    }

    private void addWave(LinearLayout parent, LumaCapsule c, int colour) {
        boolean media = c.kind == LumaCapsule.MEDIA;
        float[] heights = media ? LumaIslandGeometry.MEDIA_WAVE : LumaIslandGeometry.VOICE_WAVE;
        LinearLayout bars = row();
        for (float height : heights) {
            View bar = new View(mContext);
            GradientDrawable shape = new GradientDrawable();
            shape.setColor(c.playing ? colour : 0xffa1a1aa);
            shape.setCornerRadius(dp(1.5f));
            bar.setBackground(shape);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    dp(LumaIslandGeometry.WAVE_BAR), dp(height));
            lp.leftMargin = dp(LumaIslandGeometry.WAVE_GAP);
            bars.addView(bar, lp);
            if (c.playing && android.animation.ValueAnimator.areAnimatorsEnabled()) {
                ScaleAnimation wave = new ScaleAnimation(1, 1, 0.35f, 1f, 0, dp(height) / 2f);
                wave.setRepeatMode(Animation.REVERSE);
                wave.setRepeatCount(Animation.INFINITE);
                wave.setDuration(290 + 66 * bars.getChildCount());
                bar.startAnimation(wave);
            }
        }
        parent.addView(bars);
    }

    private Chronometer clock(LumaCapsule c, float size, int colour) {
        Chronometer clock = new Chronometer(mContext);
        style(clock, size, colour, true);
        clock.setFontFeatureSettings("tnum");
        clock.setCountDown(c.clockDown);
        clock.setBase(c.clockBase);
        clock.start();
        return clock;
    }

    private View steps(LumaCapsule c, int colour) {
        LinearLayout row = row();
        for (int i = 0; i < 4; i++) {
            if (i == c.step) {
                ImageView marker = new ImageView(mContext);
                marker.setImageResource(R.drawable.ic_luma_moped);
                marker.setColorFilter(colour);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(18), dp(18));
                lp.rightMargin = dp(4);
                row.addView(marker, lp);
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(4), 1f);
            lp.rightMargin = i < 3 ? dp(4) : 0;
            row.addView(new Bar(mContext, i < c.step ? 100 : 0, colour), lp);
        }
        return row;
    }

    private void addButton(LinearLayout parent, String text, boolean primary, Runnable action) {
        TextView button = label(text, 13f, primary ? 0xff111216 : Color.WHITE, true);
        button.setGravity(Gravity.CENTER);
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(primary ? 0xffe8ecf2 : 0xff26282e);
        shape.setCornerRadius(dp(14));
        button.setBackground(shape);
        button.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, MATCH, 1f);
        if (parent.getChildCount() > 0) lp.leftMargin = dp(8);
        parent.addView(button, lp);
    }

    private void addMediaButton(LinearLayout parent, int icon, String description,
            Runnable action) {
        ImageView button = new ImageView(mContext);
        button.setContentDescription(description);
        button.setPadding(dp(12), dp(10), dp(12), dp(10));
        button.setImageResource(icon);
        button.setColorFilter(Color.WHITE);
        button.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            action.run();
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(56), dp(48));
        lp.leftMargin = lp.rightMargin = dp(10);
        parent.addView(button, lp);
    }

    private LinearLayout row() {
        LinearLayout row = new LinearLayout(mContext);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    private LinearLayout column() {
        LinearLayout column = new LinearLayout(mContext);
        column.setOrientation(LinearLayout.VERTICAL);
        return column;
    }

    private LinearLayout.LayoutParams below(int height, float margin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, height);
        lp.topMargin = dp(margin);
        return lp;
    }

    private TextView label(String text, float size, int colour, boolean bold) {
        TextView view = new TextView(mContext);
        view.setText(text);
        style(view, size, colour, bold);
        return view;
    }

    private static void style(TextView view, float size, int colour, boolean bold) {
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
        view.setTextColor(colour);
        view.setSingleLine(true);
        view.setEllipsize(TextUtils.TruncateAt.END);
        view.setIncludeFontPadding(false);
        view.setTypeface(Typeface.create(bold ? "sans-serif-medium" : "sans-serif",
                Typeface.NORMAL));
    }

    private static final class Bar extends View {
        private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int mLevel;
        private final int mColour;

        Bar(Context context, int level, int colour) {
            super(context);
            mLevel = level;
            mColour = colour;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float r = getHeight() / 2f;
            mPaint.setColor(ColorUtils.setAlphaComponent(mColour, 64));
            canvas.drawRoundRect(0, 0, getWidth(), getHeight(), r, r, mPaint);
            if (mLevel <= 0) return;
            mPaint.setColor(mColour);
            canvas.drawRoundRect(0, 0, Math.max(2 * r, getWidth() * mLevel / 100f), getHeight(),
                    r, r, mPaint);
        }
    }

    private static final class Ring extends View {
        private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int mLevel;
        private final int mColour;
        private final boolean mNumber;

        Ring(Context context, int level, int colour, boolean number) {
            super(context);
            mLevel = level;
            mColour = colour;
            mNumber = number;
            mPaint.setStrokeCap(Paint.Cap.ROUND);
            mPaint.setTextAlign(Paint.Align.CENTER);
            mPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float size = Math.min(getWidth(), getHeight());
            float stroke = size * 0.14f;
            float inset = stroke / 2f;
            mPaint.setStyle(Paint.Style.STROKE);
            mPaint.setStrokeWidth(stroke);
            mPaint.setColor(ColorUtils.setAlphaComponent(mColour, 72));
            canvas.drawArc(inset, inset, size - inset, size - inset, 0, 360, false, mPaint);
            mPaint.setColor(mColour);
            canvas.drawArc(inset, inset, size - inset, size - inset, -90,
                    Math.max(14f, mLevel * 3.6f), false, mPaint);
            if (!mNumber) return;
            mPaint.setStyle(Paint.Style.FILL);
            mPaint.setColor(Color.WHITE);
            mPaint.setTextSize(size * 0.32f);
            canvas.drawText(String.valueOf(mLevel), size / 2f,
                    size / 2f - (mPaint.ascent() + mPaint.descent()) / 2f, mPaint);
        }
    }
}
