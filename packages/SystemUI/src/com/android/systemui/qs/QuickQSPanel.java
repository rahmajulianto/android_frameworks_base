package com.android.systemui.qs;

import static com.android.systemui.util.InjectionInflationController.VIEW_CONTEXT;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Rect;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;

import com.android.systemui.Dependency;
import com.android.systemui.DumpController;
import com.android.systemui.R;
import com.android.systemui.plugins.qs.QSTile;
import com.android.systemui.plugins.qs.QSTile.SignalState;
import com.android.systemui.plugins.qs.QSTile.State;
import com.android.systemui.qs.customize.QSCustomizer;
import com.android.systemui.tuner.TunerService;
import com.android.systemui.tuner.TunerService.Tunable;

import java.util.ArrayList;
import java.util.Collection;

import javax.inject.Inject;
import javax.inject.Named;

/**
 * Nusantara 5.8 / Android 12-13 2x2 Wide-Pill QuickQSPanel.
 */
public class QuickQSPanel extends QSPanel {

    public static final String NUM_QUICK_TILES = "sysui_qqs_count";
    private static final String TAG = "QuickQSPanel";

    private boolean mDisabledByPolicy;
    private static int mDefaultMaxTiles = 4;
    private int mMaxTiles = 4;
    protected QSPanel mFullPanel;

    @Inject
    public QuickQSPanel(@Named(VIEW_CONTEXT) Context context, AttributeSet attrs,
            DumpController dumpController) {
        super(context, attrs, dumpController);
        if (mFooter != null) {
            removeView(mFooter.getView());
        }
        if (mTileLayout != null) {
            for (int i = 0; i < mRecords.size(); i++) {
                mTileLayout.removeTile(mRecords.get(i));
            }
            removeView((View) mTileLayout);
        }
        mDefaultMaxTiles = 4;
        mMaxTiles = 4;
        mTileLayout = new HeaderTileLayout(context);
        mTileLayout.setListening(mListening);
        addView((View) mTileLayout, 0);
        super.setPadding(0, 0, 0, 0);
    }

    @Override
    public void setPadding(int left, int top, int right, int bottom) {
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        Dependency.get(TunerService.class).addTunable(mNumTiles, NUM_QUICK_TILES);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        Dependency.get(TunerService.class).removeTunable(mNumTiles);
    }

    public void setQSPanelAndHeader(QSPanel fullPanel, View header) {
        mFullPanel = fullPanel;
    }

    @Override
    protected boolean shouldShowDetail() {
        return !mExpanded;
    }

    @Override
    protected void drawTile(TileRecord r, State state) {
        if (state instanceof SignalState) {
            SignalState copy = new SignalState();
            state.copyTo(copy);
            copy.activityIn = false;
            copy.activityOut = false;
            state = copy;
        }
        super.drawTile(r, state);
    }

    @Override
    public void setHost(QSTileHost host, QSCustomizer customizer) {
        super.setHost(host, customizer);
        setTiles(mHost.getTiles());
    }

    public void setMaxTiles(int maxTiles) {
        mMaxTiles = 4;
        if (mHost != null) {
            setTiles(mHost.getTiles());
        }
    }

    @Override
    public void onTuningChanged(String key, String newValue) {
        if (QS_SHOW_BRIGHTNESS_SLIDER.equals(key)) {
            super.onTuningChanged(key, "0");
        }
    }

    @Override
    public void setTiles(Collection<QSTile> tiles) {
        ArrayList<QSTile> quickTiles = new ArrayList<>();
        for (QSTile tile : tiles) {
            quickTiles.add(tile);
            if (quickTiles.size() == 4) {
                break;
            }
        }
        // Pass collapsedView=false so QQS renders 2x2 Android 12/13 wide capsule pills!
        super.setTiles(quickTiles, false);
    }

    private final Tunable mNumTiles = new Tunable() {
        @Override
        public void onTuningChanged(String key, String newValue) {
            setMaxTiles(4);
        }
    };

    public static int getNumQuickTiles(Context context) {
        return 4;
    }

    void setDisabledByPolicy(boolean disabled) {
        if (disabled != mDisabledByPolicy) {
            mDisabledByPolicy = disabled;
            setVisibility(disabled ? View.GONE : View.VISIBLE);
        }
    }

    @Override
    public void setVisibility(int visibility) {
        super.setVisibility(View.GONE);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        setMeasuredDimension(0, 0);
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
    }

    private static class HeaderTileLayout extends TileLayout {

        private Rect mClippingBounds = new Rect();
        private int mGapH;
        private int mGapV;
        private int mPadH;
        private int mPadV;

        public HeaderTileLayout(Context context) {
            super(context);
            setClipChildren(false);
            setClipToPadding(false);
            mGapH = dp(10);
            mGapV = dp(10);
            mPadH = dp(8);
            mPadV = dp(6);
            setPadding(mPadH, mPadV, mPadH, mPadV);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
            lp.gravity = Gravity.CENTER_HORIZONTAL;
            setLayoutParams(lp);
            updateResources();
        }

        private int dp(int v) {
            return Math.round(TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
        }

        @Override
        protected void onConfigurationChanged(Configuration newConfig) {
            super.onConfigurationChanged(newConfig);
            updateResources();
        }

        @Override
        public void onFinishInflate() {
            updateResources();
        }

        @Override
        public boolean updateResources() {
            mColumns = 2;
            mRows = 2;
            mCellHeight = dp(62);
            mCellMarginHorizontal = mGapH;
            mCellMarginVertical = mGapV;
            return true;
        }

        @Override
        protected void addTileView(TileRecord tile) {
            addView(tile.tileView, getChildCount(), new LayoutParams(mCellWidth, mCellHeight));
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int totalW = MeasureSpec.getSize(widthMeasureSpec);
            int availW = Math.max(0, totalW - getPaddingStart() - getPaddingEnd());
            mColumns = 2;
            mCellWidth = Math.max(1, (availW - mGapH) / 2);
            mCellHeight = dp(62);

            int count = Math.min(4, mRecords.size());
            int cwSpec = MeasureSpec.makeMeasureSpec(mCellWidth, MeasureSpec.EXACTLY);
            int chSpec = MeasureSpec.makeMeasureSpec(mCellHeight, MeasureSpec.EXACTLY);
            for (int i = 0; i < mRecords.size(); i++) {
                View v = mRecords.get(i).tileView;
                v.setVisibility(i < 4 ? View.VISIBLE : View.GONE);
                if (i < 4) {
                    v.measure(cwSpec, chSpec);
                }
            }
            int rows = count > 2 ? 2 : (count > 0 ? 1 : 0);
            int totalH = getPaddingTop() + getPaddingBottom()
                    + rows * mCellHeight + Math.max(0, rows - 1) * mGapV;
            setMeasuredDimension(totalW, Math.max(dp(146), totalH));
        }

        @Override
        protected void onLayout(boolean changed, int l, int t, int r, int b) {
            mClippingBounds.set(0, 0, r - l, 10000);
            setClipBounds(mClippingBounds);
            int count = Math.min(4, mRecords.size());
            for (int i = 0; i < count; i++) {
                int col = i % 2;
                int row = i / 2;
                int left = getPaddingStart() + col * (mCellWidth + mGapH);
                int top = getPaddingTop() + row * (mCellHeight + mGapV);
                View v = mRecords.get(i).tileView;
                v.setVisibility(View.VISIBLE);
                v.layout(left, top, left + mCellWidth, top + mCellHeight);
            }
            for (int i = count; i < mRecords.size(); i++) {
                mRecords.get(i).tileView.setVisibility(View.GONE);
            }
        }

        @Override
        public int getNumVisibleTiles() {
            return Math.min(4, mRecords.size());
        }

        @Override
        protected int getColumnStart(int column) {
            return getPaddingStart() + column * (mCellWidth + mGapH);
        }
    }
}
