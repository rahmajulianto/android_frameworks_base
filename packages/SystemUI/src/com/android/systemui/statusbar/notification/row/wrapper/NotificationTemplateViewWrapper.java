/*
 * Copyright (C) 2014 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License
 */

package com.android.systemui.statusbar.notification.row.wrapper;

import static com.android.systemui.statusbar.notification.row.ExpandableNotificationRow.DEFAULT_HEADER_VISIBLE_AMOUNT;

import android.app.Notification;
import android.app.PendingIntent;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.graphics.drawable.RippleDrawable;
import android.service.notification.StatusBarNotification;
import android.text.TextUtils;
import android.text.format.DateUtils;
import android.util.ArraySet;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.Button;
import android.widget.Chronometer;
import android.widget.DateTimeView;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.android.internal.util.ContrastColorUtil;
import com.android.internal.widget.EmphasizedNotificationButton;
import com.android.internal.widget.ImageFloatingTextView;
import com.android.internal.widget.MessagingGroup;
import com.android.internal.widget.MessagingLayout;
import com.android.internal.widget.NotificationActionListLayout;
import com.android.systemui.Dependency;
import com.android.systemui.R;
import com.android.systemui.UiOffloadThread;
import com.android.systemui.statusbar.CrossFadeHelper;
import com.android.systemui.statusbar.TransformableView;
import com.android.systemui.statusbar.ViewTransformationHelper;
import com.android.systemui.statusbar.notification.ImageTransformState;
import com.android.systemui.statusbar.notification.TransformState;
import com.android.systemui.statusbar.notification.row.ExpandableNotificationRow;
import com.android.systemui.statusbar.notification.row.HybridNotificationView;

import java.util.ArrayList;

/**
 * Wraps a notification view inflated from a template.
 */
public class NotificationTemplateViewWrapper extends NotificationHeaderViewWrapper {

    private final int mFullHeaderTranslation;
    protected ImageView mPicture;
    private ProgressBar mProgressBar;
    private TextView mTitle;
    private TextView mText;
    protected View mActionsContainer;
    private ImageView mReplyAction;
    private Rect mTmpRect = new Rect();

    private int mContentHeight;
    private int mMinHeightHint;
    private NotificationActionListLayout mActions;
    private ArraySet<PendingIntent> mCancelledPendingIntents = new ArraySet<>();
    private UiOffloadThread mUiOffloadThread;
    private View mRemoteInputHistory;
    private float mHeaderTranslation;
    private final IosCard mCard = new IosCard();

    protected NotificationTemplateViewWrapper(Context ctx, View view,
            ExpandableNotificationRow row) {
        super(ctx, view, row);
        mTransformationHelper.setCustomTransformation(
                new ViewTransformationHelper.CustomTransformation() {
                    @Override
                    public boolean transformTo(TransformState ownState,
                            TransformableView notification, final float transformationAmount) {
                        if (!(notification instanceof HybridNotificationView)) {
                            return false;
                        }
                        TransformState otherState = notification.getCurrentState(
                                TRANSFORMING_VIEW_TITLE);
                        final View text = ownState.getTransformedView();
                        CrossFadeHelper.fadeOut(text, transformationAmount);
                        if (otherState != null) {
                            ownState.transformViewVerticalTo(otherState, this,
                                    transformationAmount);
                            otherState.recycle();
                        }
                        return true;
                    }

                    @Override
                    public boolean customTransformTarget(TransformState ownState,
                            TransformState otherState) {
                        float endY = getTransformationY(ownState, otherState);
                        ownState.setTransformationEndY(endY);
                        return true;
                    }

                    @Override
                    public boolean transformFrom(TransformState ownState,
                            TransformableView notification, float transformationAmount) {
                        if (!(notification instanceof HybridNotificationView)) {
                            return false;
                        }
                        TransformState otherState = notification.getCurrentState(
                                TRANSFORMING_VIEW_TITLE);
                        final View text = ownState.getTransformedView();
                        CrossFadeHelper.fadeIn(text, transformationAmount);
                        if (otherState != null) {
                            ownState.transformViewVerticalFrom(otherState, this,
                                    transformationAmount);
                            otherState.recycle();
                        }
                        return true;
                    }

                    @Override
                    public boolean initTransformation(TransformState ownState,
                            TransformState otherState) {
                        float startY = getTransformationY(ownState, otherState);
                        ownState.setTransformationStartY(startY);
                        return true;
                    }

                    private float getTransformationY(TransformState ownState,
                            TransformState otherState) {
                        int[] otherStablePosition = otherState.getLaidOutLocationOnScreen();
                        int[] ownStablePosition = ownState.getLaidOutLocationOnScreen();
                        return (otherStablePosition[1]
                                + otherState.getTransformedView().getHeight()
                                - ownStablePosition[1]) * 0.33f;
                    }

                }, TRANSFORMING_VIEW_TEXT);
        mFullHeaderTranslation = ctx.getResources().getDimensionPixelSize(
                com.android.internal.R.dimen.notification_content_margin)
                - ctx.getResources().getDimensionPixelSize(
                com.android.internal.R.dimen.notification_content_margin_top);
    }

    private void resolveTemplateViews(StatusBarNotification notification) {
        mPicture = (ImageView) mView.findViewById(com.android.internal.R.id.right_icon);
        if (mPicture != null) {
            mPicture.setTag(ImageTransformState.ICON_TAG,
                    notification.getNotification().getLargeIcon());
        }
        mTitle = (TextView) mView.findViewById(com.android.internal.R.id.title);
        mText = (TextView) mView.findViewById(com.android.internal.R.id.text);
        final View progress = mView.findViewById(com.android.internal.R.id.progress);
        if (progress instanceof ProgressBar) {
            mProgressBar = (ProgressBar) progress;
        } else {
            // It's still a viewstub
            mProgressBar = null;
        }
        mActionsContainer = mView.findViewById(com.android.internal.R.id.actions_container);
        mActions = mView.findViewById(com.android.internal.R.id.actions);
        mReplyAction = mView.findViewById(com.android.internal.R.id.reply_icon_action);
        mRemoteInputHistory = mView.findViewById(
                com.android.internal.R.id.notification_material_reply_container);
        styleActions();
        updatePendingIntentCancellations();
    }

    /** Ordinary actions are capsules on the glass card; emphasized ones have their own colour. */
    private void styleActions() {
        if (mActions == null) return;
        // The context of the content view has the resources of the posting app.
        Context context = mRow.getContext();
        int padding = Math.round(16f * context.getResources().getDisplayMetrics().density);
        for (int i = 0; i < mActions.getChildCount(); i++) {
            View action = mActions.getChildAt(i);
            if (!(action instanceof Button) || action instanceof EmphasizedNotificationButton
                    || !action.isEnabled()) {
                continue;
            }
            Drawable capsule = context.getDrawable(R.drawable.notification_action_capsule);
            // Animated ripples of the hardware renderer ignore the clipping of the card.
            ((RippleDrawable) capsule).setForceSoftware(true);
            action.setBackground(capsule);
            action.setPaddingRelative(padding, 0, padding, 0);
            ((Button) action).setTextColor(context.getColor(R.color.smart_reply_button_text));
        }
    }

    private void updatePendingIntentCancellations() {
        if (mActions != null) {
            int numActions = mActions.getChildCount();
            for (int i = 0; i < numActions; i++) {
                Button action = (Button) mActions.getChildAt(i);
                performOnPendingIntentCancellation(action, () -> {
                    if (action.isEnabled()) {
                        action.setEnabled(false);
                        // The visual appearance doesn't look disabled enough yet, let's add the
                        // alpha as well. Since Alpha doesn't play nicely right now with the
                        // transformation, we rather blend it manually with the background color.
                        ColorStateList textColors = action.getTextColors();
                        int[] colors = textColors.getColors();
                        int[] newColors = new int[colors.length];
                        float disabledAlpha = mView.getResources().getFloat(
                                com.android.internal.R.dimen.notification_action_disabled_alpha);
                        for (int j = 0; j < colors.length; j++) {
                            int color = colors[j];
                            color = blendColorWithBackground(color, disabledAlpha);
                            newColors[j] = color;
                        }
                        ColorStateList newColorStateList = new ColorStateList(
                                textColors.getStates(), newColors);
                        action.setTextColor(newColorStateList);
                    }
                });
            }
        }
        if (mReplyAction != null) {
            // Let's reset the view on update, assuming the new pending intent isn't cancelled
            // anymore. The color filter automatically resets when it's updated.
            mReplyAction.setEnabled(true);
            performOnPendingIntentCancellation(mReplyAction, () -> {
                if (mReplyAction != null && mReplyAction.isEnabled()) {
                    mReplyAction.setEnabled(false);
                    // The visual appearance doesn't look disabled enough yet, let's add the
                    // alpha as well. Since Alpha doesn't play nicely right now with the
                    // transformation, we rather blend it manually with the background color.
                    Drawable drawable = mReplyAction.getDrawable().mutate();
                    PorterDuffColorFilter colorFilter =
                            (PorterDuffColorFilter) drawable.getColorFilter();
                    float disabledAlpha = mView.getResources().getFloat(
                            com.android.internal.R.dimen.notification_action_disabled_alpha);
                    if (colorFilter != null) {
                        int color = colorFilter.getColor();
                        color = blendColorWithBackground(color, disabledAlpha);
                        drawable.mutate().setColorFilter(color, colorFilter.getMode());
                    } else {
                        mReplyAction.setAlpha(disabledAlpha);
                    }
                }
            });
        }
    }

    private int blendColorWithBackground(int color, float alpha) {
        // alpha doesn't go well for color filters, so let's blend it manually
        return ContrastColorUtil.compositeColors(Color.argb((int) (alpha * 255),
                Color.red(color), Color.green(color), Color.blue(color)), resolveBackgroundColor());
    }

    private void performOnPendingIntentCancellation(View view, Runnable cancellationRunnable) {
        PendingIntent pendingIntent = (PendingIntent) view.getTag(
                com.android.internal.R.id.pending_intent_tag);
        if (pendingIntent == null) {
            return;
        }
        if (mCancelledPendingIntents.contains(pendingIntent)) {
            cancellationRunnable.run();
        } else {
            PendingIntent.CancelListener listener = (PendingIntent intent) -> {
                mView.post(() -> {
                    mCancelledPendingIntents.add(pendingIntent);
                    cancellationRunnable.run();
                });
            };
            if (mUiOffloadThread == null) {
                mUiOffloadThread = Dependency.get(UiOffloadThread.class);
            }
            if (view.isAttachedToWindow()) {
                mUiOffloadThread.submit(() -> pendingIntent.registerCancelListener(listener));
            }
            view.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override
                public void onViewAttachedToWindow(View v) {
                    mUiOffloadThread.submit(() -> pendingIntent.registerCancelListener(listener));
                }

                @Override
                public void onViewDetachedFromWindow(View v) {
                    mUiOffloadThread.submit(() -> pendingIntent.unregisterCancelListener(listener));
                }
            });
        }
    }

    @Override
    public boolean disallowSingleClick(float x, float y) {
        if (mReplyAction != null && mReplyAction.getVisibility() == View.VISIBLE) {
            if (isOnView(mReplyAction, x, y) || isOnView(mPicture, x, y)) {
                return true;
            }
        }
        return super.disallowSingleClick(x, y);
    }

    private boolean isOnView(View view, float x, float y) {
        View searchView = (View) view.getParent();
        while (searchView != null && !(searchView instanceof ExpandableNotificationRow)) {
            searchView.getHitRect(mTmpRect);
            x -= mTmpRect.left;
            y -= mTmpRect.top;
            searchView = (View) searchView.getParent();
        }
        view.getHitRect(mTmpRect);
        return mTmpRect.contains((int) x,(int) y);
    }

    @Override
    public void onContentUpdated(ExpandableNotificationRow row) {
        // Reinspect the notification. Before the super call, because the super call also updates
        // the transformation types and we need to have our values set by then.
        resolveTemplateViews(row.getStatusBarNotification());
        // Before the super call as well, so that the added views take part in transformations.
        mCard.update(row);
        super.onContentUpdated(row);
        mCard.hideHeader();
        if (row.getHeaderVisibleAmount() != DEFAULT_HEADER_VISIBLE_AMOUNT) {
            setHeaderVisibleAmount(row.getHeaderVisibleAmount());
        }
    }

    @Override
    protected void updateTransformedTypes() {
        // This also clears the existing types
        super.updateTransformedTypes();
        if (mTitle != null) {
            mTransformationHelper.addTransformedView(TransformableView.TRANSFORMING_VIEW_TITLE,
                    mTitle);
        }
        if (mText != null) {
            mTransformationHelper.addTransformedView(TransformableView.TRANSFORMING_VIEW_TEXT,
                    mText);
        }
        if (mPicture != null) {
            mTransformationHelper.addTransformedView(TransformableView.TRANSFORMING_VIEW_IMAGE,
                    mPicture);
        }
        if (mProgressBar != null) {
            mTransformationHelper.addTransformedView(TransformableView.TRANSFORMING_VIEW_PROGRESS,
                    mProgressBar);
        }
    }

    @Override
    public void setContentHeight(int contentHeight, int minHeightHint) {
        super.setContentHeight(contentHeight, minHeightHint);

        mContentHeight = contentHeight;
        mMinHeightHint = minHeightHint;
        updateActionOffset();
    }

    @Override
    public boolean shouldClipToRounding(boolean topRounded, boolean bottomRounded) {
        if (super.shouldClipToRounding(topRounded, bottomRounded)) {
            return true;
        }
        return bottomRounded && mActionsContainer != null
                && mActionsContainer.getVisibility() != View.GONE;
    }

    private void updateActionOffset() {
        if (mActionsContainer != null) {
            // We should never push the actions higher than they are in the headsup view.
            int constrainedContentHeight = Math.max(mContentHeight, mMinHeightHint);

            // We also need to compensate for any header translation, since we're always at the end.
            mActionsContainer.setTranslationY(constrainedContentHeight - mView.getHeight()
                    - getHeaderTranslation(false /* forceNoHeader */));
        }
    }

    @Override
    public int getHeaderTranslation(boolean forceNoHeader) {
        // The card layout keeps no room for a header, so nothing moves when the header fades.
        if (mCard.mActive) return 0;
        return forceNoHeader ? mFullHeaderTranslation : (int) mHeaderTranslation;
    }

    @Override
    public void setHeaderVisibleAmount(float headerVisibleAmount) {
        super.setHeaderVisibleAmount(headerVisibleAmount);
        mNotificationHeader.setAlpha(headerVisibleAmount);
        mHeaderTranslation = mCard.mActive ? 0f
                : (1.0f - headerVisibleAmount) * mFullHeaderTranslation;
        mView.setTranslationY(mHeaderTranslation);
    }

    @Override
    public int getExtraMeasureHeight() {
        int extra = 0;
        if (mActions != null) {
            extra = mActions.getExtraMeasureHeight();
        }
        if (mRemoteInputHistory != null && mRemoteInputHistory.getVisibility() != View.GONE) {
            extra += mRow.getContext().getResources().getDimensionPixelSize(
                    R.dimen.remote_input_history_extra_height);
        }
        return extra + super.getExtraMeasureHeight();
    }

    private static final int CARD_AVATAR_ID = View.generateViewId();
    private static final int CARD_TIME_ID = View.generateViewId();
    private static final int CARD_TITLE_ID = View.generateViewId();

    /**
     * Rearranges an inflated framework template into the card of the reference: picture on the
     * left with the app icon as a badge, bold title and age on the first line, text below.
     * Everything shown is taken from the views of this template, so a redacted version stays
     * redacted. Templates without a title, media and custom views keep their own layout.
     */
    private final class IosCard {
        private static final float TEXT_START_DP = 72.4f, TEXT_END_DP = 19.8f;
        private static final float TOP_DP = 17f, PICTURE_DP = 42f, PICTURE_START_DP = 16.4f;
        private static final float BADGE_DP = 17f, BADGE_OVER_X_DP = 4f, BADGE_OVER_Y_DP = 2f;
        private static final float SIDE_PICTURE_TOP_DP = 35f, TIME_GAP_DP = 12f;
        private static final int TEXT_LINES = 3;

        private boolean isNight() {
            return (mView.getResources().getConfiguration().uiMode
                    & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                    == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        }

        private int timeColor() { return isNight() ? 0x99FFFFFF : 0x99000000; }

        private int textColor() { return isNight() ? 0xEBFFFFFF : 0xE6000000; }

        private boolean mActive;
        private FrameLayout mPictureFrame;
        private ImageView mAvatar, mBadge;
        private AgeView mAge;
        private Chronometer mCounter;
        private TextView mConversationTitle;

        private int dp(float v) {
            return Math.round(v * mView.getResources().getDisplayMetrics().density);
        }

        private View find(int id) { return mView.findViewById(id); }

        private boolean fits() {
            Object tag = mView.getTag();
            if (mNotificationHeader == null
                    || find(com.android.internal.R.id.notification_main_column) == null) {
                return false;
            }
            if (mView instanceof MessagingLayout) return true;
            if (!"base".equals(tag) && !"bigText".equals(tag) && !"big".equals(tag)
                    && !"inbox".equals(tag) && !"bigPicture".equals(tag)) return false;
            return mTitle != null && mTitle.getVisibility() == View.VISIBLE
                    && !TextUtils.isEmpty(mTitle.getText());
        }

        void update(ExpandableNotificationRow row) {
            boolean fits = fits();
            if (!fits && !mActive) return;
            boolean was = mActive;
            mActive = fits;
            ensureViews();
            if (!fits) {
                if (was) restore();
                return;
            }
            Notification n = row.getStatusBarNotification().getNotification();
            boolean contracted = "base".equals(mView.getTag());
            bindPicture(row, n, contracted);
            bindTime(row.getStatusBarNotification());
            placeText(contracted, n);
            limitFirstLine();
        }

        private void ensureViews() {
            if (mPictureFrame != null) return;
            Context ctx = mView.getContext();
            ViewGroup parent = (ViewGroup) mNotificationHeader.getParent();
            mPictureFrame = new FrameLayout(ctx);
            mPictureFrame.setId(CARD_AVATAR_ID);
            mAvatar = new ImageView(ctx);
            mAvatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
            mAvatar.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setOval(0, 0, view.getWidth(), view.getHeight());
                }
            });
            mPictureFrame.addView(mAvatar, new FrameLayout.LayoutParams(dp(PICTURE_DP),
                    dp(PICTURE_DP), Gravity.TOP | Gravity.START));
            mBadge = new ImageView(ctx);
            mPictureFrame.addView(mBadge, new FrameLayout.LayoutParams(dp(BADGE_DP), dp(BADGE_DP),
                    Gravity.BOTTOM | Gravity.END));
            mPictureFrame.setImportantForAccessibility(
                    View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    dp(PICTURE_DP + BADGE_OVER_X_DP), dp(PICTURE_DP + BADGE_OVER_Y_DP),
                    Gravity.TOP | Gravity.START);
            lp.setMarginStart(dp(PICTURE_START_DP));
            parent.addView(mPictureFrame, lp);

            mAge = new AgeView(ctx);
            mAge.setId(CARD_TIME_ID);
            mAge.setShowRelativeTime(true);
            addTimeView(parent, mAge);
            mCounter = new Chronometer(ctx);
            addTimeView(parent, mCounter);
            // The age grows with time and the privacy icons of the header come and go.
            View.OnLayoutChangeListener follow = (v, l, t, r, b, ol, ot, or, ob) -> {
                if (!mActive) return;
                float shift = 0f;
                View ops = find(com.android.internal.R.id.app_ops);
                if (ops != null && ops.getVisibility() == View.VISIBLE && ops.getWidth() > 0
                        && mNotificationHeader.getVisibility() == View.VISIBLE) {
                    shift = mView.isLayoutRtl() ? ops.getWidth() : -ops.getWidth();
                }
                mAge.setTranslationX(shift);
                mCounter.setTranslationX(shift);
                if (r - l != or - ol) v.post(this::limitFirstLine);
            };
            mAge.addOnLayoutChangeListener(follow);
            mCounter.addOnLayoutChangeListener(follow);
            mNotificationHeader.addOnLayoutChangeListener(follow);
        }

        private void addTimeView(ViewGroup parent, TextView view) {
            view.setSingleLine(true);
            view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            view.setTextColor(timeColor());
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP | Gravity.END);
            lp.topMargin = dp(TOP_DP);
            lp.setMarginEnd(dp(TEXT_END_DP));
            parent.addView(view, lp);
        }

        private void bindPicture(ExpandableNotificationRow row, Notification n,
                boolean contracted) {
            Drawable app = null;
            try {
                app = mView.getContext().getPackageManager().getApplicationIcon(
                        row.getStatusBarNotification().getPackageName());
            } catch (PackageManager.NameNotFoundException e) {
                Icon small = n.getSmallIcon();
                if (small != null) app = small.loadDrawable(mView.getContext());
            }
            Drawable person = null;
            boolean side = false;
            if (mView instanceof MessagingLayout) {
                ArrayList<MessagingGroup> groups =
                        ((MessagingLayout) mView).getMessagingGroups();
                for (int i = 0; i < groups.size(); i++) {
                    View avatar = groups.get(i).getAvatar();
                    if (avatar instanceof ImageView
                            && ((ImageView) avatar).getDrawable() != null) {
                        person = ((ImageView) avatar).getDrawable();
                    }
                    avatar.setVisibility(View.GONE);
                }
            }
            View holder = find(com.android.internal.R.id.right_icon_container);
            if (mPicture != null && mPicture.getVisibility() == View.VISIBLE
                    && mPicture.getDrawable() != null) {
                if (mView instanceof MessagingLayout || isPersonal(n)) {
                    person = mPicture.getDrawable();
                } else {
                    side = true;
                }
            }
            if (holder != null) {
                holder.setVisibility(side ? View.VISIBLE : View.GONE);
                ViewGroup.MarginLayoutParams lp =
                        (ViewGroup.MarginLayoutParams) holder.getLayoutParams();
                lp.topMargin = dp(side ? SIDE_PICTURE_TOP_DP : 0f);
                holder.setLayoutParams(lp);
            }
            if (person != null && person.getConstantState() != null) {
                // The same drawable cannot have bounds in two views.
                person = person.getConstantState().newDrawable(mView.getResources());
            }
            mAvatar.setImageDrawable(person != null ? person : app);
            mAvatar.setClipToOutline(person != null);
            mBadge.setVisibility(person != null ? View.VISIBLE : View.GONE);
            mBadge.setImageDrawable(person != null && app != null && app.getConstantState() != null
                    ? app.getConstantState().newDrawable(mView.getResources()) : null);
            mPictureFrame.setVisibility(View.VISIBLE);
            FrameLayout.LayoutParams lp =
                    (FrameLayout.LayoutParams) mPictureFrame.getLayoutParams();
            lp.gravity = Gravity.START | (contracted ? Gravity.CENTER_VERTICAL : Gravity.TOP);
            lp.topMargin = contracted ? 0 : dp(TOP_DP);
            mPictureFrame.setLayoutParams(lp);
            setSideRoom(side);
        }

        /** A picture of a person belongs on the left, any other picture stays on the right. */
        private boolean isPersonal(Notification n) {
            return Notification.CATEGORY_MESSAGE.equals(n.category)
                    || Notification.CATEGORY_CALL.equals(n.category)
                    || Notification.CATEGORY_SOCIAL.equals(n.category)
                    || Notification.CATEGORY_EMAIL.equals(n.category);
        }

        private void setSideRoom(boolean side) {
            View big = find(com.android.internal.R.id.big_text);
            for (View v : new View[] {mText, big}) {
                if (!(v instanceof ImageFloatingTextView)) continue;
                ((ImageFloatingTextView) v).setNumIndentLines(side ? TEXT_LINES : 0);
            }
        }

        private void bindTime(StatusBarNotification sbn) {
            Notification n = sbn.getNotification();
            boolean counter = n.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER);
            View source = find(com.android.internal.R.id.chronometer);
            counter &= source instanceof Chronometer && source.getVisibility() == View.VISIBLE;
            mCounter.setVisibility(counter ? View.VISIBLE : View.GONE);
            if (counter) {
                mCounter.setCountDown(((Chronometer) source).isCountDown());
                mCounter.setBase(((Chronometer) source).getBase());
                mCounter.start();
            } else {
                mCounter.stop();
            }
            // Cards always tell their age; running tasks only when the app asks for it.
            boolean age = !counter && (n.showsTime() || !sbn.isOngoing());
            if (age) mAge.setWhen(n.showsTime() ? n.when : sbn.getPostTime());
            mAge.setVisibility(age ? View.VISIBLE : View.GONE);
        }

        private void placeText(boolean contracted, Notification n) {
            View column = find(com.android.internal.R.id.notification_main_column);
            View target = find(com.android.internal.R.id.notification_action_list_margin_target);
            // The outer view carries the top margin except in the two base templates.
            boolean base = contracted || "big".equals(mView.getTag());
            setTopMargin(base || target == null ? column : target, dp(TOP_DP));
            boolean padded = "bigText".equals(mView.getTag()) || "inbox".equals(mView.getTag());
            int start = dp(TEXT_START_DP), end = dp(TEXT_END_DP);
            ViewGroup.MarginLayoutParams lp =
                    (ViewGroup.MarginLayoutParams) column.getLayoutParams();
            if (padded) {
                column.setPaddingRelative(start, column.getPaddingTop(), end,
                        column.getPaddingBottom());
            } else {
                lp.setMarginStart(start);
                lp.setMarginEnd(end);
            }
            if (contracted) lp.bottomMargin = dp(TOP_DP);
            column.setLayoutParams(lp);
            if (mTitle != null) {
                mTitle.setEllipsize(TextUtils.TruncateAt.END);
                setBold(mTitle);
                mTitle.setTextColor(isNight() ? Color.WHITE : Color.BLACK);
            }
            if (mText != null) mText.setTextColor(textColor());
            View big = find(com.android.internal.R.id.big_text);
            if (big instanceof TextView) ((TextView) big).setTextColor(textColor());
            if (contracted && mText != null) {
                mText.setSingleLine(false);
                mText.setMaxLines(TEXT_LINES);
                mText.setEllipsize(TextUtils.TruncateAt.END);
            }
            if (mView instanceof MessagingLayout) bindConversationTitle((ViewGroup) column, n);
        }

        private void setBold(TextView view) {
            view.setTypeface(Typeface.create(Typeface.create("sans-serif", Typeface.NORMAL),
                    Typeface.BOLD));
        }

        private void setTopMargin(View view, int top) {
            ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) view.getLayoutParams();
            lp.topMargin = top;
            view.setLayoutParams(lp);
        }

        /** The name of a group chat is part of the header that this layout hides. */
        private void bindConversationTitle(ViewGroup column, Notification n) {
            TextView source = (TextView) find(com.android.internal.R.id.header_text);
            CharSequence title = n.extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE);
            if (TextUtils.isEmpty(title) && source != null
                    && source.getVisibility() == View.VISIBLE) title = source.getText();
            boolean show = !TextUtils.isEmpty(title);
            if (mConversationTitle == null) {
                if (!show) return;
                mConversationTitle = new TextView(mView.getContext());
                mConversationTitle.setId(CARD_TITLE_ID);
                mConversationTitle.setSingleLine(true);
                mConversationTitle.setEllipsize(TextUtils.TruncateAt.END);
                mConversationTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
                mConversationTitle.setTextColor(isNight() ? Color.WHITE : Color.BLACK);
                setBold(mConversationTitle);
                column.addView(mConversationTitle, 0, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            mConversationTitle.setText(title);
            mConversationTitle.setVisibility(show ? View.VISIBLE : View.GONE);
        }

        /** Keeps the title, or the name of the sender, clear of the age on the same line. */
        private void limitFirstLine() {
            if (!mActive) return;
            TextView time = mAge.getVisibility() == View.VISIBLE ? mAge
                    : mCounter.getVisibility() == View.VISIBLE ? mCounter : null;
            int room = 0;
            if (time != null) {
                time.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
                room = time.getMeasuredWidth() + dp(TIME_GAP_DP);
            }
            View ops = find(com.android.internal.R.id.app_ops);
            if (ops != null && ops.getVisibility() == View.VISIBLE) room += ops.getWidth();
            View line = find(com.android.internal.R.id.line1);
            if (line != null) {
                ViewGroup.MarginLayoutParams lp =
                        (ViewGroup.MarginLayoutParams) line.getLayoutParams();
                if (lp.getMarginEnd() != room) {
                    lp.setMarginEnd(room);
                    line.setLayoutParams(lp);
                }
            }
            if (!(mView instanceof MessagingLayout)) return;
            int width = mView.getWidth() > 0 ? mView.getWidth()
                    : mView.getResources().getDisplayMetrics().widthPixels - dp(20f);
            int max = Math.max(dp(60f), width - dp(TEXT_START_DP) - dp(TEXT_END_DP) - room);
            if (mConversationTitle != null) mConversationTitle.setMaxWidth(max);
            ArrayList<MessagingGroup> groups = ((MessagingLayout) mView).getMessagingGroups();
            for (int i = 0; i < groups.size(); i++) {
                View name = groups.get(i).getSenderView();
                if (name instanceof TextView) {
                    ((TextView) name).setMaxWidth(max);
                    setBold((TextView) name);
                }
                ViewGroup messages = groups.get(i).getMessageContainer();
                for (int m = 0; m < messages.getChildCount(); m++) {
                    View text = messages.getChildAt(m);
                    if (text instanceof TextView) ((TextView) text).setTextColor(textColor());
                }
            }
        }

        /**
         * Makes the content of the header invisible but keeps the header itself, because it
         * handles the taps that expand a card and shows the privacy icons. Alpha and visibility
         * belong to the transformation code, so neither is used here.
         */
        void hideHeader() {
            if (!mActive) return;
            for (int i = 0; i < mNotificationHeader.getChildCount(); i++) {
                View child = mNotificationHeader.getChildAt(i);
                if (child instanceof TextView) ((TextView) child).setTextColor(Color.TRANSPARENT);
                else if (child instanceof ImageView) ((ImageView) child).setImageAlpha(0);
            }
        }

        /** Only needed when an update turns a card into something this layout does not fit. */
        private void restore() {
            mPictureFrame.setVisibility(View.GONE);
            mAge.setVisibility(View.GONE);
            mCounter.stop();
            mCounter.setVisibility(View.GONE);
            if (mConversationTitle != null) mConversationTitle.setVisibility(View.GONE);
            for (int i = 0; i < mNotificationHeader.getChildCount(); i++) {
                View child = mNotificationHeader.getChildAt(i);
                if (child instanceof TextView) ((TextView) child).setTextColor(timeColor());
                else if (child instanceof ImageView) ((ImageView) child).setImageAlpha(255);
            }
            int top = mView.getResources().getDimensionPixelSize(
                    com.android.internal.R.dimen.notification_content_margin_top);
            View target = find(com.android.internal.R.id.notification_action_list_margin_target);
            View column = find(com.android.internal.R.id.notification_main_column);
            boolean base = "base".equals(mView.getTag()) || "big".equals(mView.getTag());
            View moved = base || target == null ? column : target;
            if (moved != null) setTopMargin(moved, top);
            View holder = find(com.android.internal.R.id.right_icon_container);
            if (holder != null) setTopMargin(holder, top);
        }
    }

    /** Relative time with the words of the reference: "7m ago", "7m yang lalu". */
    private static final class AgeView extends DateTimeView {
        private long mWhen;

        AgeView(Context context) { super(context); }

        void setWhen(long when) {
            mWhen = when;
            setTime(when);
        }

        @Override
        public void setText(CharSequence text, BufferType type) {
            if (mWhen > 0 && !TextUtils.isEmpty(text)
                    && System.currentTimeMillis() - mWhen >= DateUtils.MINUTE_IN_MILLIS) {
                String lang = getResources().getConfiguration().locale.getLanguage();
                if ("in".equals(lang) || "id".equals(lang)) text = text + " yang lalu";
                else if ("en".equals(lang)) text = text + " ago";
            }
            super.setText(text, type);
        }
    }
}
