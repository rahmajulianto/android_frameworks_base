package com.android.systemui.statusbar;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.util.SparseIntArray;

import com.android.systemui.R;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Native iOS 18/26 4-bar cellular signal drawable with automatic Dual-SIM stacked
 * (4 ascending pill bars on top + 4 circular dots underneath).
 */
public class IosSignalDrawable extends Drawable {
    private static final int LEVEL_MASK = 0xff;
    private static final int NUM_LEVEL_SHIFT = 8;
    private static final int NUM_LEVEL_MASK = 0xff << NUM_LEVEL_SHIFT;

    private static final int[] SINGLE_IDS = {
            R.drawable.ic_ios_signal_0,
            R.drawable.ic_ios_signal_1,
            R.drawable.ic_ios_signal_2,
            R.drawable.ic_ios_signal_3,
            R.drawable.ic_ios_signal_4,
    };
    private static final int[] TOP_IDS = {
            R.drawable.ic_ios_signal_top_0,
            R.drawable.ic_ios_signal_top_1,
            R.drawable.ic_ios_signal_top_2,
            R.drawable.ic_ios_signal_top_3,
            R.drawable.ic_ios_signal_top_4,
    };
    private static final int[] BOTTOM_IDS = {
            R.drawable.ic_ios_signal_bottom_0,
            R.drawable.ic_ios_signal_bottom_1,
            R.drawable.ic_ios_signal_bottom_2,
            R.drawable.ic_ios_signal_bottom_3,
            R.drawable.ic_ios_signal_bottom_4,
    };

    private static final SparseIntArray sSubBars = new SparseIntArray();
    private static final List<WeakReference<IosSignalDrawable>> sInstances = new ArrayList<>();

    private final Context mContext;
    private final int mIntrinsicW;
    private final int mIntrinsicH;
    private int mSubId = -1;
    private int mBars = 0;
    private int mTintColor = Color.WHITE;
    private Drawable mSingleDrawable;
    private Drawable mTopDrawable;
    private Drawable mBottomDrawable;

    public IosSignalDrawable(Context context) {
        mContext = context;
        float d = context.getResources().getDisplayMetrics().density;
        mIntrinsicW = Math.round(18.5f * d);
        mIntrinsicH = Math.round(12.8f * d);
        sInstances.add(new WeakReference<>(this));
        rebuildDrawables();
    }

    public static void updateGlobalSubState(int subId, int packedState, boolean visible) {
        if (subId < 0) return;
        int prevSize = sSubBars.size();
        int prevVal = sSubBars.get(subId, -1);
        if (!visible) {
            sSubBars.delete(subId);
        } else {
            sSubBars.put(subId, decodeBars(packedState));
        }
        int newVal = sSubBars.get(subId, -1);
        if (prevSize != sSubBars.size() || prevVal != newVal) {
            notifyAllInstances();
        }
    }

    private static void notifyAllInstances() {
        Iterator<WeakReference<IosSignalDrawable>> it = sInstances.iterator();
        while (it.hasNext()) {
            IosSignalDrawable inst = it.next().get();
            if (inst == null) {
                it.remove();
            } else {
                inst.refreshDualMode();
            }
        }
    }

    public static boolean isDualSimActive() {
        return sSubBars.size() >= 2;
    }

    public static boolean isSecondarySlot(int subId) {
        return sSubBars.size() >= 2 && sSubBars.keyAt(0) != subId;
    }

    public static int decodeBars(int packedState) {
        if (packedState <= 0) return 0;
        int rawLevel = packedState & LEVEL_MASK;
        int numBins = (packedState & NUM_LEVEL_MASK) >> NUM_LEVEL_SHIFT;
        if (numBins >= 6) {
            return Math.min(4, Math.max(0, Math.round(rawLevel * 4f / 5f)));
        }
        return Math.min(4, Math.max(0, rawLevel));
    }

    public void setSubId(int subId) {
        if (mSubId != subId) {
            mSubId = subId;
            rebuildDrawables();
            invalidateSelf();
        }
    }

    @Override
    protected boolean onLevelChange(int packedState) {
        mBars = decodeBars(packedState);
        if (mSubId >= 0) {
            sSubBars.put(mSubId, mBars);
        }
        rebuildDrawables();
        invalidateSelf();
        return true;
    }

    public void refreshDualMode() {
        rebuildDrawables();
        invalidateSelf();
    }

    private void rebuildDrawables() {
        if (isDualSimActive() && (mSubId < 0 || !isSecondarySlot(mSubId))) {
            int topBars = Math.min(4, Math.max(0, sSubBars.valueAt(0)));
            int botBars = Math.min(4, Math.max(0, sSubBars.valueAt(1)));
            mSingleDrawable = null;
            mTopDrawable = loadTinted(TOP_IDS[topBars]);
            mBottomDrawable = loadTinted(BOTTOM_IDS[botBars]);
        } else {
            int b = Math.min(4, Math.max(0, mBars));
            mSingleDrawable = loadTinted(SINGLE_IDS[b]);
            mTopDrawable = null;
            mBottomDrawable = null;
        }
        applyBoundsToChildren(getBounds());
    }

    private Drawable loadTinted(int resId) {
        Drawable d = mContext.getDrawable(resId);
        if (d != null) {
            d = d.mutate();
            d.setTintMode(PorterDuff.Mode.SRC_IN);
            d.setTint(mTintColor);
        }
        return d;
    }

    private void applyBoundsToChildren(Rect bounds) {
        if (bounds == null || bounds.isEmpty()) return;
        if (mSingleDrawable != null) mSingleDrawable.setBounds(bounds);
        if (mTopDrawable != null) mTopDrawable.setBounds(bounds);
        if (mBottomDrawable != null) mBottomDrawable.setBounds(bounds);
    }

    @Override
    protected void onBoundsChange(Rect bounds) {
        super.onBoundsChange(bounds);
        applyBoundsToChildren(bounds);
    }

    @Override
    public void setTintList(ColorStateList tint) {
        if (tint != null) {
            mTintColor = tint.getDefaultColor();
            if (mSingleDrawable != null) {
                mSingleDrawable.setTintMode(PorterDuff.Mode.SRC_IN);
                mSingleDrawable.setTint(mTintColor);
            }
            if (mTopDrawable != null) {
                mTopDrawable.setTintMode(PorterDuff.Mode.SRC_IN);
                mTopDrawable.setTint(mTintColor);
            }
            if (mBottomDrawable != null) {
                mBottomDrawable.setTintMode(PorterDuff.Mode.SRC_IN);
                mBottomDrawable.setTint(mTintColor);
            }
            invalidateSelf();
        }
    }

    @Override
    public void draw(Canvas canvas) {
        if (mTopDrawable != null && mBottomDrawable != null) {
            mTopDrawable.draw(canvas);
            mBottomDrawable.draw(canvas);
        } else if (mSingleDrawable != null) {
            mSingleDrawable.draw(canvas);
        }
    }

    @Override
    public void setAlpha(int alpha) {
        if (mSingleDrawable != null) mSingleDrawable.setAlpha(alpha);
        if (mTopDrawable != null) mTopDrawable.setAlpha(alpha);
        if (mBottomDrawable != null) mBottomDrawable.setAlpha(alpha);
    }

    @Override
    public void setColorFilter(ColorFilter colorFilter) {
        if (mSingleDrawable != null) mSingleDrawable.setColorFilter(colorFilter);
        if (mTopDrawable != null) mTopDrawable.setColorFilter(colorFilter);
        if (mBottomDrawable != null) mBottomDrawable.setColorFilter(colorFilter);
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }

    @Override
    public int getIntrinsicWidth() {
        return mIntrinsicW;
    }

    @Override
    public int getIntrinsicHeight() {
        return mIntrinsicH;
    }
}
