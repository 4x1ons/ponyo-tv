package com.github.tvbox.osc.ui.tv.widget;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.animation.PathInterpolatorCompat;

import com.github.tvbox.osc.util.MotionHelper;

import me.jessyan.autosize.utils.AutoSizeUtils;

/**
 * True alpha-mask fading edge container using DST_OUT linear gradients inside saveLayer().
 * Fades overflowing category tabs directly to transparent against ANY backdrop with zero opaque overlay boxes.
 */
public class FadingEdgeFrameLayout extends FrameLayout {
    private static final float FADE_WIDTH_MM = 42f;
    private static final long FADE_ANIM_MS = 180L;

    private final Paint fadePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float fadeWidthPx;
    private float leftAlpha = 0f;
    private float rightAlpha = 0f;
    private boolean targetLeft = false;
    private boolean targetRight = false;
    private ValueAnimator leftAnimator;
    private ValueAnimator rightAnimator;
    private int lastGradientWidth = -1;
    private int lastGradientHeight = -1;

    public FadingEdgeFrameLayout(@NonNull Context context) {
        this(context, null);
    }

    public FadingEdgeFrameLayout(@NonNull Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public FadingEdgeFrameLayout(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        fadePaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_OUT));
        fadeWidthPx = Math.max(24f, AutoSizeUtils.mm2px(context, FADE_WIDTH_MM));
    }

    public void setEdgeFadeEnabled(boolean fadeLeft, boolean fadeRight, boolean animate) {
        if (fadeLeft == targetLeft && fadeRight == targetRight && animate) {
            return;
        }
        targetLeft = fadeLeft;
        targetRight = fadeRight;
        boolean instant = !animate || MotionHelper.isReduceMotion();
        animateSide(true, fadeLeft ? 1f : 0f, instant);
        animateSide(false, fadeRight ? 1f : 0f, instant);
    }

    private void animateSide(final boolean isLeft, float toAlpha, boolean instant) {
        ValueAnimator running = isLeft ? leftAnimator : rightAnimator;
        if (running != null) {
            running.cancel();
        }
        float fromAlpha = isLeft ? leftAlpha : rightAlpha;
        if (instant || Math.abs(fromAlpha - toAlpha) < 0.01f) {
            if (isLeft) {
                leftAlpha = toAlpha;
                leftAnimator = null;
            } else {
                rightAlpha = toAlpha;
                rightAnimator = null;
            }
            invalidate();
            return;
        }
        ValueAnimator anim = ValueAnimator.ofFloat(fromAlpha, toAlpha);
        anim.setDuration(FADE_ANIM_MS);
        anim.setInterpolator(PathInterpolatorCompat.create(0.2f, 0f, 0f, 1f));
        anim.addUpdateListener(a -> {
            float v = (float) a.getAnimatedValue();
            if (isLeft) {
                leftAlpha = v;
            } else {
                rightAlpha = v;
            }
            invalidate();
        });
        if (isLeft) {
            leftAnimator = anim;
        } else {
            rightAnimator = anim;
        }
        anim.start();
    }

    @Override
    protected void onDetachedFromWindow() {
        if (leftAnimator != null) {
            leftAnimator.cancel();
            leftAnimator = null;
        }
        if (rightAnimator != null) {
            rightAnimator.cancel();
            rightAnimator = null;
        }
        super.onDetachedFromWindow();
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        if (leftAlpha <= 0.001f && rightAlpha <= 0.001f) {
            super.dispatchDraw(canvas);
            return;
        }
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) {
            super.dispatchDraw(canvas);
            return;
        }
        if (w != lastGradientWidth || h != lastGradientHeight) {
            lastGradientWidth = w;
            lastGradientHeight = h;
        }
        float effFade = Math.min(fadeWidthPx, w * 0.25f);
        int saveCount = canvas.saveLayer(0, 0, w, h, null);
        super.dispatchDraw(canvas);

        if (leftAlpha > 0.001f) {
            int maxMask = Math.round(255 * Math.min(1f, leftAlpha));
            fadePaint.setShader(new LinearGradient(
                    0f, 0f, effFade, 0f,
                    (maxMask << 24), 0x00000000,
                    Shader.TileMode.CLAMP));
            canvas.drawRect(0f, 0f, effFade, h, fadePaint);
        }
        if (rightAlpha > 0.001f) {
            int maxMask = Math.round(255 * Math.min(1f, rightAlpha));
            fadePaint.setShader(new LinearGradient(
                    w - effFade, 0f, w, 0f,
                    0x00000000, (maxMask << 24),
                    Shader.TileMode.CLAMP));
            canvas.drawRect(w - effFade, 0f, w, h, fadePaint);
        }
        fadePaint.setShader(null);
        canvas.restoreToCount(saveCount);
    }
}
