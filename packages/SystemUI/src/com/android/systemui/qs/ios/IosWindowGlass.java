package com.android.systemui.qs.ios;

import android.content.Context;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.InsetDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewRootImpl;
import android.view.ViewTreeObserver;

import com.android.systemui.statusbar.BlurUtils;

import java.util.ArrayList;
import java.util.Arrays;

/**
 * Keeps compositor glass behind views of a window of its own, such as a dialog, the power menu or
 * the volume panel. The glass follows position, scale and alpha of the views on every drawn frame
 * and costs nothing while the window does not draw. It belongs to the surface of the window, so it
 * fades with the exit animation and is gone together with the surface.
 */
public final class IosWindowGlass implements ViewTreeObserver.OnPreDrawListener,
        View.OnAttachStateChangeListener {
    private static final float BLUR_DP = 18f;

    /** Names the views that need glass, from back to front. */
    public interface Source {
        void collect(IosWindowGlass glass);
    }

    private final View mRoot;
    private final Source mSource;
    private final BlurUtils mBlur;
    private final float mRadius;
    private final ArrayList<float[]> mRegions = new ArrayList<>();
    private float[][] mApplied;
    private int mSurface;

    public IosWindowGlass(View root, Source source) {
        mRoot = root;
        mSource = source;
        mBlur = new BlurUtils(root.getContext());
        mRadius = Math.round(BLUR_DP * root.getResources().getDisplayMetrics().density);
        root.addOnAttachStateChangeListener(this);
        if (root.isAttachedToWindow()) onViewAttachedToWindow(root);
    }

    /** False when a surface has to stay readable without any blur behind it. */
    public static boolean isSupported(Context context) {
        return IosLiquidGlassEngine.get(context).isNativeLiveBlurEnabled();
    }

    @Override
    public void onViewAttachedToWindow(View v) {
        mApplied = null;
        if (isSupported(v.getContext())) v.getViewTreeObserver().addOnPreDrawListener(this);
    }

    @Override
    public void onViewDetachedFromWindow(View v) {
        v.getViewTreeObserver().removeOnPreDrawListener(this);
        mRegions.clear();
        mApplied = null;
    }

    /** Blurs the whole window without a lens. */
    public void addSheet(float alpha) {
        View root = mRoot.getRootView();
        if (alpha > 0.01f) {
            mRegions.add(new float[] {mRadius, alpha, 0, 0, root.getWidth(), root.getHeight(),
                    0, 0, 0, 0});
        }
    }

    public void add(View view, float cornerPx) {
        if (view == null || !view.isShown()) return;
        float[] region = region(view, cornerPx, mRadius);
        if (region != null) mRegions.add(region);
    }

    /** Adds every view below {@code view} that wears an {@link IosGlassCard}. */
    public void addCards(View view) {
        if (view == null || view.getVisibility() != View.VISIBLE) return;
        if (view.getBackground() instanceof IosGlassCard) {
            add(view, ((IosGlassCard) view.getBackground()).getCorner());
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) addCards(group.getChildAt(i));
        }
    }

    @Override
    public boolean onPreDraw() {
        ViewRootImpl window = mRoot.getViewRootImpl();
        if (window == null || !window.mSurface.isValid()) return true;
        mRegions.clear();
        mSource.collect(this);
        // The surface is larger than the window when the window casts a shadow.
        Rect insets = window.mWindowAttributes.surfaceInsets;
        float[][] regions = mRegions.toArray(new float[mRegions.size()][]);
        for (float[] r : regions) {
            r[2] += insets.left;
            r[3] += insets.top;
            r[4] += insets.left;
            r[5] += insets.top;
        }
        // A window that was hidden in between comes back with a new surface.
        int surface = window.mSurface.getGenerationId();
        if (surface == mSurface && Arrays.deepEquals(regions, mApplied)) return true;
        mSurface = surface;
        mApplied = regions;
        mBlur.applyBlurRegions(window, regions.length == 0 ? null : regions, false);
        return true;
    }

    /** Region of the visible background of {@code view} in window coordinates, or null. */
    static float[] region(View view, float cornerPx, float blurPx) {
        RectF box = new RectF(0, 0, view.getWidth(), view.getHeight());
        if (view.getBackground() instanceof InsetDrawable) {
            Rect inset = new Rect();
            view.getBackground().getPadding(inset);
            box.left += inset.left;
            box.top += inset.top;
            box.right -= inset.right;
            box.bottom -= inset.bottom;
        }
        if (box.isEmpty()) return null;
        float width = box.width();
        float alpha = 1f;
        View v = view;
        while (true) {
            alpha *= v.getAlpha();
            Matrix matrix = v.getMatrix();
            if (!matrix.isIdentity()) matrix.mapRect(box);
            if (!(v.getParent() instanceof View)) break;
            View parent = (View) v.getParent();
            box.offset(v.getLeft() - parent.getScrollX(), v.getTop() - parent.getScrollY());
            v = parent;
        }
        if (alpha <= 0.01f) return null;
        float corner = Math.min(cornerPx * box.width() / width,
                Math.min(box.width(), box.height()) / 2f);
        return new float[] {blurPx, alpha, box.left, box.top, box.right, box.bottom,
                corner, corner, corner, corner};
    }
}
