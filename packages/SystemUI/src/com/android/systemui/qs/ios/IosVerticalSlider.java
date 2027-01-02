package com.android.systemui.qs.ios;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import androidx.dynamicanimation.animation.DynamicAnimation;
import androidx.dynamicanimation.animation.SpringAnimation;
import androidx.dynamicanimation.animation.SpringForce;

public class IosVerticalSlider extends View {

    public interface Listener {
        void onProgressChanged(float progress, boolean fromUser);
        void onLongPressExpand();
    }

    public interface OnChangeListener {
        void onProgressChanged(float progress, boolean fromUser);
        void onLongPress();
    }

    private final float mDensity;
    private final Paint mFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path mClipPath = new Path();
    private final RectF mBounds = new RectF();
    private final IosLiquidGlassEngine mGlassEngine;
    private final IosLiquidGlassDrawable mGlassBg;
    private boolean mLastLight = false;
    private final Drawable mIconDrawable;
    private final float mIconScale;
    private final Handler mHandler = new Handler(Looper.getMainLooper());

    private int mIconColorOverWhite = 0xFF1C1C1E;
    private int mIconColorOverGlass = 0xF0FFFFFF;
    private float mProgress = 0.5f;
    private float mVisualProgress = 0.5f;
    private ValueAnimator mSnapAnim;
    private final SpringAnimation mWidthSpring = new SpringAnimation(this, DynamicAnimation.SCALE_X)
            .setSpring(new SpringForce(1f).setDampingRatio(0.6f).setStiffness(250f));
    private final SpringAnimation mHeightSpring = new SpringAnimation(this, DynamicAnimation.SCALE_Y)
            .setSpring(new SpringForce(1f).setDampingRatio(0.7f).setStiffness(250f));
    private boolean mDragging = false;
    private boolean mLongPressed = false;
    private boolean mEditMode = false;
    private float mDownY;
    private float mLastAt;
    /** Tilt of the surface of the filling; it swings after the finger. */
    private float mWave;
    private final Path mFillPath = new Path();
    private float mDownProgress;
    private boolean mMoved;
    private OnChangeListener mListener;

    private final Runnable mLongPressRunnable = () -> {
        if (!mMoved && !mEditMode && mListener != null) {
            mLongPressed = true;
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            mListener.onLongPress();
        }
    };

    public IosVerticalSlider(Context ctx, int glyphId, boolean isBrightness, float cornerDp) {
        this(ctx, isBrightness
                ? com.android.systemui.R.drawable.ic_ios_cc_brightness
                : com.android.systemui.R.drawable.ic_ios_cc_volume);
    }

    public IosVerticalSlider(Context ctx, int iconResId) {
        super(ctx);
        mDensity = ctx.getResources().getDisplayMetrics().density;
        mGlassEngine = IosLiquidGlassEngine.get(ctx);
        mFillPaint.setStyle(Paint.Style.FILL);
        mFillPaint.setColor(0xF8FFFFFF);

        mIconScale = iconResId == com.android.systemui.R.drawable.ic_ios_cc_brightness ? 0.34f : 0.55f;
        Drawable d = ctx.getDrawable(iconResId);
        mIconDrawable = d != null ? d.mutate() : null;

        mGlassBg = new IosLiquidGlassDrawable(ctx, IosLiquidGlassDrawable.MODE_LIVE_SCREEN,
                36f, true, 0x2CFFFFFF);
        mGlassBg.setSurfaceKey("controls");
        mGlassBg.attachHost(this);
        setClickable(true);
        setFocusable(true);
    }

    public void setIconColors(int overWhiteColor, int overGlassColor) {
        mIconColorOverWhite = overWhiteColor;
        mIconColorOverGlass = overGlassColor;
        invalidate();
    }

    public void setListener(Listener l) {
        if (l == null) {
            mListener = null;
        } else {
            mListener = new OnChangeListener() {
                @Override public void onProgressChanged(float p, boolean fromUser) {
                    l.onProgressChanged(p, fromUser);
                }
                @Override public void onLongPress() {
                    l.onLongPressExpand();
                }
            };
        }
    }

    public void setOnChangeListener(OnChangeListener l) { mListener = l; }
    public void setEditMode(boolean edit) { mEditMode = edit; invalidate(); }

    public void setProgress(float p) {
        if (mDragging) return;
        float clamped = Math.max(0f, Math.min(1f, p));
        if (Math.abs(clamped - mProgress) > 0.002f) {
            mProgress = clamped;
            animateVisualTo(clamped);
        }
    }

    private void animateVisualTo(float target) {
        if (mSnapAnim != null) mSnapAnim.cancel();
        if (!isAttachedToWindow() || Math.abs(target - mVisualProgress) < 0.004f) {
            mVisualProgress = target;
            invalidate();
            return;
        }
        mSnapAnim = ValueAnimator.ofFloat(mVisualProgress, target);
        mSnapAnim.setDuration(140L);
        mSnapAnim.setInterpolator(new DecelerateInterpolator(2.0f));
        mSnapAnim.addUpdateListener(anim -> {
            mVisualProgress = (Float) anim.getAnimatedValue();
            invalidate();
        });
        mSnapAnim.start();
    }

    void releaseSample() { mGlassBg.releaseSample(); }
    public float getProgress() { return mProgress; }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        mBounds.set(0, 0, w, h);
        float r = Math.min(w, h) * 0.5f;
        mClipPath.reset();
        mClipPath.addRoundRect(mBounds, r, r, Path.Direction.CW);
        mGlassBg.setBounds(0, 0, w, h);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
            float np = Math.min(1f, mProgress + 0.08f);
            mProgress = np;
            animateVisualTo(np);
            if (mListener != null) mListener.onProgressChanged(np, true);
            return true;
        } else if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN || keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
            float np = Math.max(0f, mProgress - 0.08f);
            mProgress = np;
            animateVisualTo(np);
            if (mListener != null) mListener.onProgressChanged(np, true);
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (mEditMode) return false;
        mGlassBg.setHotspot(ev.getX(), ev.getY());
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                if (mSnapAnim != null) mSnapAnim.cancel();
                mDownY = along(ev);
                mLastAt = mDownY;
                mDownProgress = mProgress;
                mMoved = false;
                mLongPressed = false;
                mHandler.removeCallbacks(mLongPressRunnable);
                mHandler.postDelayed(mLongPressRunnable, 420);
                mGlassBg.setPressedState(true);
                if (ValueAnimator.areAnimatorsEnabled()) {
                    mWidthSpring.animateToFinalPosition(1.035f);
                    mHeightSpring.animateToFinalPosition(1.015f);
                }
                return true;
            case MotionEvent.ACTION_MOVE:
                if (mLongPressed) return true;
                float dy = mDownY - along(ev);
                if (Math.abs(dy) > 5f * mDensity) {
                    mMoved = true;
                    mDragging = true;
                    mHandler.removeCallbacks(mLongPressRunnable);
                }
                if (mDragging && getHeight() > 0) {
                    float np = Math.max(0f, Math.min(1f, mDownProgress + dy / Math.max(getWidth(), getHeight())));
                    float limit = Math.min(getWidth(), getHeight()) * 0.16f;
                    mWave = Math.max(-limit, Math.min(limit, mWave + (mLastAt - along(ev)) * 0.5f));
                    mLastAt = along(ev);
                    mProgress = np;
                    mVisualProgress = np;
                    if (mListener != null) mListener.onProgressChanged(np, true);
                    invalidate();
                }
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                mHandler.removeCallbacks(mLongPressRunnable);
                mDragging = false;
                mGlassBg.setPressedState(false);
                mWidthSpring.animateToFinalPosition(1f);
                mHeightSpring.animateToFinalPosition(1f);
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                return true;
        }
        return super.onTouchEvent(ev);
    }

    private boolean isHorizontal() { return getWidth() > getHeight() * 1.2f; }

    /** Finger position along the slider; it falls while the value grows. */
    private float along(MotionEvent ev) { return isHorizontal() ? -ev.getX() : ev.getY(); }

    private void drawFill(Canvas canvas, int w, int h) {
        boolean wide = isHorizontal();
        float length = wide ? w : h, across = wide ? h : w;
        float edge = length * mVisualProgress;
        float wave = mWave * Math.min(1f, Math.min(mVisualProgress, 1f - mVisualProgress) * 8f);
        if (Math.abs(wave) <= 0.15f) {
            // Fast hardware rect path when slider is flat (zero Path/stencil tessellation!).
            if (wide) {
                canvas.drawRect(0f, 0f, edge, h, mFillPaint);
            } else {
                canvas.drawRect(0f, h - edge, w, h, mFillPaint);
            }
        } else {
            // Drawn upright with the origin at the empty end, then turned for the horizontal form.
            mFillPath.reset();
            mFillPath.moveTo(0f, edge);
            mFillPath.cubicTo(across * 0.3f, edge + wave, across * 0.7f, edge - wave, across, edge);
            mFillPath.lineTo(across, 0f);
            mFillPath.lineTo(0f, 0f);
            mFillPath.close();
            canvas.save();
            if (wide) {
                canvas.rotate(90f);
                canvas.scale(1f, -1f);
            } else {
                canvas.translate(0f, h);
                canvas.scale(1f, -1f);
            }
            canvas.drawPath(mFillPath, mFillPaint);
            canvas.restore();
        }
        if (Math.abs(mWave) > 0.5f && ValueAnimator.areAnimatorsEnabled()) {
            mWave *= mDragging ? 0.90f : -0.86f;
            postInvalidateOnAnimation();
        } else if (!mDragging) {
            mWave = 0f;
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;

        boolean light = mGlassEngine.useLightGlassStyle(true);
        if (light != mLastLight) {
            mLastLight = light;
            mGlassBg.setTintColor(light ? 0x441C1E26 : 0x2CFFFFFF, false);
        }
        mGlassBg.draw(canvas);

        float fillTop = h * (1f - mVisualProgress);
        if (mVisualProgress > 0.004f) {
            if (getClipToOutline()) {
                drawFill(canvas, w, h);
            } else {
                canvas.save();
                canvas.clipPath(mClipPath);
                drawFill(canvas, w, h);
                canvas.restore();
            }
        }

        if (mIconDrawable != null) {
            int iconSize = Math.round(Math.min(Math.min(w, h) * mIconScale, 40f * mDensity));
            boolean wide = isHorizontal();
            int cx = wide ? h / 2 : w / 2;
            int cy = wide ? h / 2 : h - Math.round(w * 0.5f);
            boolean overWhite = wide ? w * mVisualProgress > cx + iconSize * 0.12f
                    : fillTop < (cy + iconSize * 0.12f);
            int tint = overWhite ? mIconColorOverWhite : (light ? 0xE61C1C1E : mIconColorOverGlass);
            mIconDrawable.setColorFilter(tint, PorterDuff.Mode.SRC_IN);
            mIconDrawable.setBounds(cx - iconSize / 2, cy - iconSize / 2,
                    cx + iconSize / 2, cy + iconSize / 2);
            mIconDrawable.draw(canvas);
        }
    }
}
