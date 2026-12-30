package com.android.systemui.qs.tileimpl;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.UserHandle;
import android.provider.Settings;
import android.service.quicksettings.Tile;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.android.settingslib.Utils;
import com.android.systemui.FontSizeUtils;
import com.android.systemui.R;
import com.android.systemui.plugins.qs.QSIconView;
import com.android.systemui.plugins.qs.QSTile;

import java.util.Objects;

/**
 * Nusantara 12.1 / Android 12.1 wide pill Quick Settings tile view.
 */
public class QSTileView extends QSTileBaseView {
    private static final int MAX_LABEL_LINES = 1;
    private View mDivider;
    protected TextView mLabel;
    protected TextView mSecondLine;
    private ImageView mPadLock;
    private int mState;
    private ViewGroup mLabelContainer;
    private ImageView mExpandIndicator;
    private View mExpandSpace;
    private GradientDrawable mPillDrawable;
    private RippleDrawable mPillRipple;
    private boolean mUseWidePill;

    public QSTileView(Context context, QSIconView icon) {
        this(context, icon, false);
    }

    public QSTileView(Context context, QSIconView icon, boolean collapsedView) {
        super(context, icon, collapsedView);

        setClipChildren(false);
        setClipToPadding(false);
        setClickable(true);
        setId(View.generateViewId());

        mUseWidePill = !collapsedView;
        if (mUseWidePill) {
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            int padH = dp(14);
            int padV = dp(8);
            setPadding(padH, padV, padH, padV);

            View bgCircle = getBgCircle();
            if (bgCircle != null) {
                bgCircle.setVisibility(View.GONE);
            }
            View iconWrap = getIconWithBackground();
            if (iconWrap != null) {
                LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(28), dp(28));
                ilp.setMarginEnd(dp(12));
                ilp.gravity = Gravity.CENTER_VERTICAL;
                iconWrap.setLayoutParams(ilp);
            }

            mPillDrawable = new GradientDrawable();
            mPillDrawable.setShape(GradientDrawable.RECTANGLE);
            mPillDrawable.setCornerRadius(dp(28));
            mPillDrawable.setColor(isThemeDark(context) ? 0xFF13261B : 0xFFE8F2EC);

            GradientDrawable mask = new GradientDrawable();
            mask.setShape(GradientDrawable.RECTANGLE);
            mask.setCornerRadius(dp(28));
            mask.setColor(0xFFFFFFFF);
            mPillRipple = new RippleDrawable(ColorStateList.valueOf(0x38F5C542), mPillDrawable, mask);
            if (getBackground() != mPillRipple) {
                setBackground(mPillRipple);
            }
        } else {
            setOrientation(VERTICAL);
            setGravity(Gravity.CENTER_HORIZONTAL | Gravity.TOP);
        }

        createLabel();
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    TextView getLabel() {
        return mLabel;
    }

    @Override
    public void setClickable(boolean clickable) {
        super.setClickable(clickable);
        if (mUseWidePill && mPillRipple != null) {
            setBackground(mPillRipple);
        }
    }

    @Override
    protected void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (!mUseWidePill) {
            FontSizeUtils.updateFontSize(mLabel, R.dimen.qs_tile_text_size);
            FontSizeUtils.updateFontSize(mSecondLine, R.dimen.qs_tile_text_size);
        }
    }

    @Override
    public int getDetailY() {
        return getTop() + getHeight() / 2;
    }

    protected void createLabel() {
        mLabelContainer = (ViewGroup) LayoutInflater.from(getContext())
                .inflate(R.layout.qs_tile_label, this, false);
        mLabelContainer.setClipChildren(false);
        mLabelContainer.setClipToPadding(false);
        mLabel = mLabelContainer.findViewById(R.id.tile_label);
        mPadLock = mLabelContainer.findViewById(R.id.restricted_padlock);
        mDivider = mLabelContainer.findViewById(R.id.underline);
        mExpandIndicator = mLabelContainer.findViewById(R.id.expand_indicator);
        mExpandSpace = mLabelContainer.findViewById(R.id.expand_space);
        mSecondLine = mLabelContainer.findViewById(R.id.app_label);
        addView(mLabelContainer);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
        if (!mUseWidePill && (mLabel.getLineCount() > MAX_LABEL_LINES
                || (!TextUtils.isEmpty(mSecondLine.getText())
                && mSecondLine.getLineHeight() > mSecondLine.getHeight()))) {
            mLabel.setSingleLine();
            super.onMeasure(widthMeasureSpec, heightMeasureSpec);
        }
    }

    @Override
    protected void handleStateChanged(QSTile.State state) {
        super.handleStateChanged(state);

        if (!Objects.equals(mLabel.getText(), state.label) || mState != state.state) {
            mState = state.state;
            mLabel.setText(state.label);
        }

        CharSequence sub = state.secondaryLabel;
        if (mUseWidePill && TextUtils.isEmpty(sub)) {
            if (state.state == Tile.STATE_ACTIVE) {
                sub = "On";
            } else if (state.state == Tile.STATE_INACTIVE) {
                sub = "Off";
            }
        }
        if (!Objects.equals(mSecondLine.getText(), sub)) {
            mSecondLine.setText(sub);
        }
        mSecondLine.setVisibility(TextUtils.isEmpty(sub) ? View.GONE : View.VISIBLE);

        final boolean dark = isThemeDark(getContext());
        if (mUseWidePill && mPillDrawable != null) {
            final int strokeActive = Math.max(2, Math.round(1.5f * getResources().getDisplayMetrics().density));
            final int strokeIdle = Math.max(1, Math.round(1.0f * getResources().getDisplayMetrics().density));
            if (state.state == Tile.STATE_ACTIVE) {
                mPillDrawable.setColor(dark ? 0xFFDC2626 : 0xFFB91C1C);
                mPillDrawable.setStroke(strokeActive, 0xFFF5C542);
                mLabel.setTextColor(0xFFFFFFFF);
                mSecondLine.setTextColor(0xE6FEF3C7);
            } else if (state.state == Tile.STATE_INACTIVE) {
                mPillDrawable.setColor(dark ? 0xFF13261B : 0xFFE8F2EC);
                mPillDrawable.setStroke(strokeIdle, dark ? 0x66228B4E : 0x44166534);
                mLabel.setTextColor(dark ? 0xFFF2F7F4 : 0xFF14241A);
                mSecondLine.setTextColor(dark ? 0xFFA8C6B3 : 0xFF3A5C46);
            } else {
                mPillDrawable.setColor(dark ? 0xFF171314 : 0xFFF3EAE8);
                mPillDrawable.setStroke(0, 0);
                mLabel.setTextColor(dark ? 0x77F2F7F4 : 0x7714241A);
                mSecondLine.setTextColor(dark ? 0x66A8C6B3 : 0x663A5C46);
            }
            setBackground(mPillRipple);
        }

        if (mExpandIndicator != null) mExpandIndicator.setVisibility(View.GONE);
        if (mExpandSpace != null) mExpandSpace.setVisibility(View.GONE);
        if (mDivider != null) mDivider.setVisibility(View.GONE);
        mLabelContainer.setClickable(false);
        mLabelContainer.setLongClickable(false);
        mLabelContainer.setBackground(null);
        mLabel.setEnabled(!state.disabledByPolicy);
        if (mPadLock != null) {
            mPadLock.setVisibility(state.disabledByPolicy ? View.VISIBLE : View.GONE);
        }
    }

    @Override
    public void init(OnClickListener click, OnClickListener secondaryClick,
            OnLongClickListener longClick) {
        super.init(click, secondaryClick, longClick);
        mLabelContainer.setOnClickListener(null);
        mLabelContainer.setOnLongClickListener(null);
        mLabelContainer.setClickable(false);
        mLabelContainer.setLongClickable(false);
    }

    @Override
    public void textVisibility() {
        if (mUseWidePill) {
            mLabelContainer.setVisibility(View.VISIBLE);
            return;
        }
        if (Settings.System.getIntForUser(mContext.getContentResolver(),
                Settings.System.QS_TILE_TITLE_VISIBILITY, 1,
                UserHandle.USER_CURRENT) == 1) {
            mLabelContainer.setVisibility(View.VISIBLE);
        } else {
            mLabelContainer.setVisibility(View.GONE);
        }
    }

    private final Paint mTileSnowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path mTileSnowPath = new Path();
    private int mSnowW = -1;
    private int mSnowH = -1;

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (!mUseWidePill || mState != Tile.STATE_ACTIVE) return;
        final int w = getWidth();
        final int h = getHeight();
        if (w <= 0 || h <= 0) return;
        if (w != mSnowW || h != mSnowH) {
            mSnowW = w;
            mSnowH = h;
            final float d = getResources().getDisplayMetrics().density;
            final float cx = w - 18f * d;
            final float cy = h * 0.50f;
            final float r = 11.5f * d;
            final float c60 = 0.5f;
            final float s60 = 0.8660254f;
            mTileSnowPath.reset();
            mTileSnowPath.moveTo(cx, cy - r);
            mTileSnowPath.lineTo(cx, cy + r);
            mTileSnowPath.moveTo(cx - r * s60, cy - r * c60);
            mTileSnowPath.lineTo(cx + r * s60, cy + r * c60);
            mTileSnowPath.moveTo(cx + r * s60, cy - r * c60);
            mTileSnowPath.lineTo(cx - r * s60, cy + r * c60);
            final float ir = r * 0.42f;
            mTileSnowPath.moveTo(cx, cy - ir);
            mTileSnowPath.lineTo(cx + ir, cy);
            mTileSnowPath.lineTo(cx, cy + ir);
            mTileSnowPath.lineTo(cx - ir, cy);
            mTileSnowPath.close();
            mTileSnowPaint.setStyle(Paint.Style.STROKE);
            mTileSnowPaint.setStrokeCap(Paint.Cap.ROUND);
            mTileSnowPaint.setStrokeWidth(1.25f * d);
            mTileSnowPaint.setColor(0x28FFFBEB);
        }
        canvas.drawPath(mTileSnowPath, mTileSnowPaint);
    }

    private static Boolean isThemeDark(Context context) {
        return (context.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
    }
}
