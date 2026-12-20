package com.swadaya.tv;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.Choreographer;
import android.view.View;

import java.util.Arrays;

/**
 * The single translucent warm-glass focus highlight. It springs smoothly towards whatever bounds
 * it is given, allocates zero objects per frame, and only runs Choreographer callbacks while moving.
 */
public final class GlassHighlightView extends View implements Choreographer.FrameCallback {
    private static final float STIFFNESS = 380f;
    private static final float DAMPING = 2f * (float) Math.sqrt(STIFFNESS) * 0.78f;

    // left, top, right, bottom, corner radius
    private final float[] cur = new float[5];
    private final float[] vel = new float[5];
    private final float[] tgt = new float[5];
    private final RectF rect = new RectF();
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sheen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint halo = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix sheenMatrix = new Matrix();
    private final Matrix edgeMatrix = new Matrix();
    private final LinearGradient sheenShader;
    private final LinearGradient edgeShader;
    private final float dp;
    private boolean placed, running;
    private long lastFrame;

    // The spring runs in the coordinates of the content it's on ("frame"): the sliding page, or
    // the scrolling grid inside it. offsetY is where that frame currently is on screen, so page
    // slides and grid scrolls carry the highlight rigidly instead of the spring chasing them.
    private int frame = -1;
    private float offsetY;

    public GlassHighlightView(Context context, AttributeSet attrs) {
        super(context, attrs);
        dp = getResources().getDisplayMetrics().density;
        fill.setColor(0x1CFFF3E2);
        sheenShader = new LinearGradient(0, 0, 0, 1,
                new int[] {0x42FFF6E8, 0x12FFE4C2, 0x00FFE4C2}, new float[] {0f, 0.48f, 1f},
                Shader.TileMode.CLAMP);
        sheen.setShader(sheenShader);
        edgeShader = new LinearGradient(0, 0, 1, 1,
                new int[] {0xF5FFF3DE, 0xEBFFB84D, 0xE6FF8C24}, new float[] {0f, 0.55f, 1f},
                Shader.TileMode.CLAMP);
        edge.setStyle(Paint.Style.STROKE);
        edge.setStrokeWidth(2f * dp);
        edge.setShader(edgeShader);
        halo.setStyle(Paint.Style.STROKE);
        halo.setStrokeWidth(6f * dp);
        halo.setColor(0x28FF9824);
        setWillNotDraw(false);
    }

    /**
     * Sets the frame the next target is in and its current on-screen offset. Switching frames
     * converts the current position so nothing jumps.
     */
    public void setFrame(int id, float offset) {
        if (id != frame && frame != -1) {
            float d = offsetY - offset;
            cur[1] += d;
            cur[3] += d;
        }
        frame = id;
        if (Math.abs(offset - offsetY) > 0.05f) {
            offsetY = offset;
            invalidate();
        }
    }

    /** Zero-allocation target update in screen coordinates; stored relative to the current frame. */
    public void moveTo(float left, float top, float right, float bottom, float radius, boolean snap) {
        float tTop = top - offsetY;
        float tBottom = bottom - offsetY;
        boolean changed = Math.abs(left - tgt[0]) > 0.25f
                || Math.abs(tTop - tgt[1]) > 0.25f
                || Math.abs(right - tgt[2]) > 0.25f
                || Math.abs(tBottom - tgt[3]) > 0.25f
                || Math.abs(radius - tgt[4]) > 0.25f;
        tgt[0] = left;
        tgt[1] = tTop;
        tgt[2] = right;
        tgt[3] = tBottom;
        tgt[4] = radius;
        if (!placed || snap) {
            if (!placed || changed
                    || Math.abs(cur[0] - tgt[0]) > 0.25f
                    || Math.abs(cur[1] - tgt[1]) > 0.25f) {
                System.arraycopy(tgt, 0, cur, 0, 5);
                Arrays.fill(vel, 0f);
                placed = true;
                invalidate();
            }
            return;
        }
        if (changed && !running) {
            running = true;
            lastFrame = 0;
            Choreographer.getInstance().postFrameCallback(this);
        }
    }

    @Override
    public void doFrame(long now) {
        float dt = lastFrame == 0 ? 1f / 60f : Math.min((now - lastFrame) / 1e9f, 1f / 20f);
        lastFrame = now;
        float h = dt / 4f;
        for (int step = 0; step < 4; step++) {
            for (int i = 0; i < 5; i++) {
                float a = STIFFNESS * (tgt[i] - cur[i]) - DAMPING * vel[i];
                vel[i] += a * h;
                cur[i] += vel[i] * h;
            }
        }
        boolean moving = false;
        for (int i = 0; i < 5; i++) {
            if (Math.abs(tgt[i] - cur[i]) > 0.3f || Math.abs(vel[i]) > 2f) moving = true;
        }
        if (moving) {
            Choreographer.getInstance().postFrameCallback(this);
        } else {
            System.arraycopy(tgt, 0, cur, 0, 5);
            Arrays.fill(vel, 0f);
            running = false;
        }
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (!placed) return;
        float r = cur[4];
        canvas.save();
        canvas.translate(0, offsetY);
        rect.set(cur[0], cur[1], cur[2], cur[3]);
        rect.inset(-3f * dp, -3f * dp);
        canvas.drawRoundRect(rect, r + 3f * dp, r + 3f * dp, halo);
        rect.set(cur[0], cur[1], cur[2], cur[3]);
        canvas.drawRoundRect(rect, r, r, fill);
        float w = Math.max(1f, rect.width()), h = Math.max(1f, rect.height());
        sheenMatrix.setScale(1f, h);
        sheenMatrix.postTranslate(0f, rect.top);
        sheenShader.setLocalMatrix(sheenMatrix);
        canvas.drawRoundRect(rect, r, r, sheen);
        edgeMatrix.setScale(w, h);
        edgeMatrix.postTranslate(rect.left, rect.top);
        edgeShader.setLocalMatrix(edgeMatrix);
        rect.inset(0.85f * dp, 0.85f * dp);
        canvas.drawRoundRect(rect, r, r, edge);
        canvas.restore();
    }

    @Override
    protected void onDetachedFromWindow() {
        Choreographer.getInstance().removeFrameCallback(this);
        running = false;
        super.onDetachedFromWindow();
    }
}
