/* SPDX-License-Identifier: Apache-2.0 */
package com.android.settings.applications;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.ColorInt;
import androidx.annotation.Nullable;

/**
 * Material 3 Expressive 60-sample real-time utilization graph (Monet dynamic colors).
 */
public final class CloyuriUsageGraphView extends View {
    public static final int MAX_SAMPLES = 60;

    private final float[] mValues = new float[MAX_SAMPLES];
    private int mCount = 0;

    private final Paint mBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mGridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mLinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mLabelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Path mLinePath = new Path();
    private final Path mFillPath = new Path();
    private final Path mClipPath = new Path();
    private final RectF mBounds = new RectF();

    @ColorInt private int mAccentColor = 0xFF6750A4;
    private final float mDensity;

    public CloyuriUsageGraphView(Context context) {
        this(context, null);
    }

    public CloyuriUsageGraphView(Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public CloyuriUsageGraphView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        mDensity = context.getResources().getDisplayMetrics().density;
        mBgPaint.setStyle(Paint.Style.FILL);
        mGridPaint.setStyle(Paint.Style.STROKE);
        mGridPaint.setStrokeWidth(0.8f * mDensity);
        mLinePaint.setStyle(Paint.Style.STROKE);
        mLinePaint.setStrokeWidth(2.6f * mDensity);
        mLinePaint.setStrokeCap(Paint.Cap.ROUND);
        mLinePaint.setStrokeJoin(Paint.Join.ROUND);
        mFillPaint.setStyle(Paint.Style.FILL);
        mLabelPaint.setTextSize(10.5f * mDensity);
    }

    public void setThemeColors(@ColorInt int surfaceBg, @ColorInt int outlineColor,
            @ColorInt int labelColor, @ColorInt int accentColor) {
        mBgPaint.setColor(surfaceBg);
        mGridPaint.setColor(Color.argb(64,
                Color.red(outlineColor), Color.green(outlineColor), Color.blue(outlineColor)));
        mLabelPaint.setColor(Color.argb(170,
                Color.red(labelColor), Color.green(labelColor), Color.blue(labelColor)));
        mAccentColor = accentColor;
        mLinePaint.setColor(accentColor);
        updateFillShader();
        invalidate();
    }

    public void setSamples(float[] samples, int count) {
        int n = Math.min(Math.max(0, count), MAX_SAMPLES);
        mCount = n;
        for (int i = 0; i < n; i++) {
            float v = samples[i];
            if (Float.isNaN(v) || v < 0f) v = 0f;
            if (v > 100f) v = 100f;
            mValues[i] = v;
        }
        invalidate();
    }

    private void updateFillShader() {
        int h = getHeight();
        if (h <= 0) return;
        int topColor = Color.argb(72,
                Color.red(mAccentColor), Color.green(mAccentColor), Color.blue(mAccentColor));
        int bottomColor = Color.argb(6,
                Color.red(mAccentColor), Color.green(mAccentColor), Color.blue(mAccentColor));
        mFillPaint.setShader(new LinearGradient(0, 0, 0, h, topColor, bottomColor, Shader.TileMode.CLAMP));
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        updateFillShader();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 4f || h <= 4f) return;

        float radius = 20f * mDensity;
        mBounds.set(0f, 0f, w, h);

        canvas.drawRoundRect(mBounds, radius, radius, mBgPaint);

        int save = canvas.save();
        mClipPath.reset();
        mClipPath.addRoundRect(mBounds, radius, radius, Path.Direction.CW);
        canvas.clipPath(mClipPath);

        float innerW = mBounds.width();
        float innerH = mBounds.height();
        for (int i = 1; i < 4; i++) {
            float y = mBounds.top + innerH * (i / 4f);
            canvas.drawLine(mBounds.left, y, mBounds.right, y, mGridPaint);
        }
        for (int i = 1; i < 8; i++) {
            float x = mBounds.left + innerW * (i / 8f);
            canvas.drawLine(x, mBounds.top, x, mBounds.bottom, mGridPaint);
        }

        if (mCount >= 1) {
            mLinePath.reset();
            mFillPath.reset();
            float stepX = innerW / (float) (MAX_SAMPLES - 1);
            int startSlot = MAX_SAMPLES - mCount;

            float firstX = mBounds.left + startSlot * stepX;
            float firstY = mBounds.bottom - (mValues[0] / 100f) * innerH;
            if (mCount == 1) {
                float x0 = Math.max(mBounds.left, firstX - stepX);
                mLinePath.moveTo(x0, firstY);
                mLinePath.lineTo(mBounds.right, firstY);
                mFillPath.moveTo(x0, mBounds.bottom);
                mFillPath.lineTo(x0, firstY);
                mFillPath.lineTo(mBounds.right, firstY);
                mFillPath.lineTo(mBounds.right, mBounds.bottom);
                mFillPath.close();
            } else {
                mLinePath.moveTo(firstX, firstY);
                mFillPath.moveTo(firstX, mBounds.bottom);
                mFillPath.lineTo(firstX, firstY);
                for (int i = 1; i < mCount; i++) {
                    float x = mBounds.left + (startSlot + i) * stepX;
                    float y = mBounds.bottom - (mValues[i] / 100f) * innerH;
                    mLinePath.lineTo(x, y);
                    mFillPath.lineTo(x, y);
                }
                float lastX = mBounds.left + (startSlot + mCount - 1) * stepX;
                mFillPath.lineTo(lastX, mBounds.bottom);
                mFillPath.close();
            }
            canvas.drawPath(mFillPath, mFillPaint);
            canvas.drawPath(mLinePath, mLinePaint);
        }

        float textPad = 12f * mDensity;
        mLabelPaint.setTextAlign(Paint.Align.RIGHT);
        canvas.drawText("100%", mBounds.right - textPad, mBounds.top + 16f * mDensity, mLabelPaint);
        canvas.drawText("0%", mBounds.right - textPad, mBounds.bottom - 8f * mDensity, mLabelPaint);
        mLabelPaint.setTextAlign(Paint.Align.LEFT);
        canvas.drawText("120s", mBounds.left + textPad, mBounds.bottom - 8f * mDensity, mLabelPaint);

        canvas.restoreToCount(save);
    }
}
