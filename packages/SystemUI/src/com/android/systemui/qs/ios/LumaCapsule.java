package com.android.systemui.qs.ios;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;

import java.util.ArrayList;
import java.util.List;

/** One item the island can show: what it looks like, what a tap does and how long it lives. */
final class LumaCapsule {
    /**
     * Direct feedback to a state change. Worthless once missed or covered; only one with a
     * {@link #validUntil} waits that long for the shade it was switched from to close.
     */
    static final int CONTROL = 0;
    /** A notification that just arrived. Survives being covered, not a lock or an open shade. */
    static final int MESSAGE = 1;
    /** A reminder. May wait for the phone to be unlocked until {@link #validUntil}. */
    static final int NOTICE = 2;
    /** Runs until its source ends. */
    static final int LIVE = 3;
    static final int MEDIA = 4;

    /** What stands right of the camera. */
    static final int RIGHT_TEXT = 0;
    static final int RIGHT_WAVE = 1;
    static final int RIGHT_RING = 2;
    static final int RIGHT_CLOCK = 3;

    static final class Action {
        final String label;
        final PendingIntent intent;

        Action(String label, PendingIntent intent) {
            this.label = label;
            this.intent = intent;
        }
    }

    final String key;
    final int kind;
    /** Switch in {@link LumaIslandSettings} that owns this capsule. */
    final String setting;

    int glyph;
    /** White glyph on an accent circle instead of a tinted glyph. */
    boolean badge;
    /** App icon, sender picture or cover; replaces the glyph. */
    Drawable picture;
    int accent;

    /** Optional word beside the icon, dropped first when space is short. */
    String left;
    int rightKind = RIGHT_TEXT;
    String right = "";
    /** Shorter replacement for {@link #right} when space is short. */
    String rightShort;
    /** The text may end in an ellipsis, because the detail view shows it in full. */
    boolean elastic;
    boolean playing;
    /** Calls stay in front of every other running activity. */
    boolean call;

    String title = "";
    String detail = "";
    /** Percentage for the ring, the detail bar and the large detail number, or -1. */
    int level = -1;
    boolean showBar;
    /** Current one of four delivery stages, 4 when delivered, or -1 for anything else. */
    int step = -1;
    long clockBase;
    boolean clockDown;

    PendingIntent intent;
    Intent panel;
    final List<Action> actions = new ArrayList<>();
    /** Shows an "OK" button that only closes the capsule. */
    boolean acknowledge;
    /** Keeps the capsule out of screenshots and screen recordings. */
    boolean secret;
    String sourcePackage;

    /** Visible time still left for timed capsules, 0 for the others. */
    long remainingMs;
    /** SystemClock.elapsedRealtime() after which the capsule is discarded, 0 for never. */
    long validUntil;
    /** SystemClock.elapsedRealtime() of the first appearance of this key. */
    long startedAt;
    /** The source is gone; the capsule only waits for a possible replacement. */
    boolean ending;
    Runnable onGone;

    LumaCapsule(String key, int kind, String setting) {
        this.key = key;
        this.kind = kind;
        this.setting = setting;
    }

    LumaCapsule icon(int glyph, boolean badge, int accent) {
        this.glyph = glyph;
        this.badge = badge;
        this.accent = accent;
        return this;
    }

    LumaCapsule text(String right, String title, String detail) {
        this.right = right;
        this.title = title;
        this.detail = detail;
        return this;
    }

    void setPicture(Context context, Bitmap bitmap) {
        picture = bitmap == null ? null
                : new android.graphics.drawable.BitmapDrawable(context.getResources(), bitmap);
    }

    /** Equal signatures mean that the views do not have to be rebuilt. */
    String signature() {
        // The package manager returns a new adaptive icon on every call, so the instance says
        // nothing; the same package has the same icon.
        String image = picture == null ? ""
                : picture instanceof android.graphics.drawable.BitmapDrawable
                ? String.valueOf(System.identityHashCode(
                        ((android.graphics.drawable.BitmapDrawable) picture).getBitmap()))
                : "icon:" + sourcePackage;
        // The buttons keep the intents they were built with.
        StringBuilder buttons = new StringBuilder();
        for (Action action : actions) {
            buttons.append(action.label).append(action.intent.hashCode()).append(',');
        }
        return key + '|' + glyph + '|' + badge + '|' + accent + '|' + left + '|' + rightKind + '|'
                + right + '|' + playing + '|' + title + '|' + detail + '|' + level + '|' + step
                + '|' + clockBase + '|' + buttons + '|' + image;
    }

    /** The interface language is Indonesian or, for every other locale, English. */
    static String say(Context context, String english, String indonesian) {
        String language = context.getResources().getConfiguration().getLocales().get(0)
                .getLanguage();
        return "in".equals(language) || "id".equals(language) ? indonesian : english;
    }
}
