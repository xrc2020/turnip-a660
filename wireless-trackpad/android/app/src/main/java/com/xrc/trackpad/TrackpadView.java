package com.xrc.trackpad;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

/**
 * The touch surface.
 *  1 finger drag  = move pointer
 *  1 finger tap   = left click
 *  2 finger tap   = right click
 *  3 finger tap   = middle click
 *  2 finger drag  = scroll (up/down and sideways)
 *  tap, then touch again and drag = drag & drop / select
 */
final class TrackpadView extends View {
    static float sensitivity = 1.0f;

    private final float density;
    private final Paint border = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final String hintText;

    private float lastX, lastY, travel;
    private long downTime, lastTapTime;
    private int maxPointers;
    private boolean scrolling, dragging, maybeDrag, ignoreRest;
    private float accX, accY, scrollX, scrollY;

    TrackpadView(Context c, String hintText) {
        super(c);
        this.hintText = hintText;
        density = c.getResources().getDisplayMetrics().density;
        border.setStyle(Paint.Style.STROKE);
        border.setStrokeWidth(density * 1.5f);
        border.setColor(Ui.BORDER);
        hint.setColor(0xFF3A3F47);
        hint.setTextSize(13 * c.getResources().getDisplayMetrics().scaledDensity);
        hint.setTextAlign(Paint.Align.CENTER);
        setBackground(Ui.rounded(c, 0xFF141619, 18));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float r = 18 * density;
        float in = border.getStrokeWidth() / 2;
        rect.set(in, in, getWidth() - in, getHeight() - in);
        canvas.drawRoundRect(rect, r, r, border);
        if (hintText != null) {
            canvas.drawText(hintText, getWidth() / 2f, getHeight() / 2f, hint);
        }
    }

    private float cx(MotionEvent e, int skip) {
        float sum = 0;
        int n = 0;
        for (int i = 0; i < e.getPointerCount(); i++) {
            if (i == skip) continue;
            sum += e.getX(i);
            n++;
        }
        return n == 0 ? 0 : sum / n;
    }

    private float cy(MotionEvent e, int skip) {
        float sum = 0;
        int n = 0;
        for (int i = 0; i < e.getPointerCount(); i++) {
            if (i == skip) continue;
            sum += e.getY(i);
            n++;
        }
        return n == 0 ? 0 : sum / n;
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        long now = SystemClock.uptimeMillis();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                lastX = e.getX();
                lastY = e.getY();
                downTime = now;
                travel = 0;
                maxPointers = 1;
                scrolling = false;
                ignoreRest = false;
                dragging = false;
                maybeDrag = now - lastTapTime < 300;
                accX = accY = scrollX = scrollY = 0;
                getParent().requestDisallowInterceptTouchEvent(true);
                return true;

            case MotionEvent.ACTION_POINTER_DOWN:
                maxPointers = Math.max(maxPointers, e.getPointerCount());
                lastX = cx(e, -1);
                lastY = cy(e, -1);
                return true;

            case MotionEvent.ACTION_POINTER_UP:
                lastX = cx(e, e.getActionIndex());
                lastY = cy(e, e.getActionIndex());
                if (scrolling) ignoreRest = true; // don't jump the pointer after a scroll
                return true;

            case MotionEvent.ACTION_MOVE: {
                float x = cx(e, -1), y = cy(e, -1);
                float dx = x - lastX, dy = y - lastY;
                lastX = x;
                lastY = y;
                travel += Math.abs(dx) + Math.abs(dy);

                if (e.getPointerCount() >= 2) {
                    scrolling = true;
                    scroll(dx, dy);
                } else if (!ignoreRest) {
                    if (maybeDrag && !dragging && travel > 6 * density) {
                        dragging = true;
                        Net.I.send("D L");
                    }
                    move(dx, dy);
                }
                return true;
            }

            case MotionEvent.ACTION_UP: {
                long held = now - downTime;
                boolean isTap = travel < 10 * density && held < 250;
                if (dragging) {
                    Net.I.send("U L");
                    dragging = false;
                } else if (isTap) {
                    Ui.tick(this);
                    if (maxPointers >= 3) {
                        Net.I.send("C M");
                    } else if (maxPointers == 2) {
                        Net.I.send("C R");
                    } else {
                        Net.I.send("C L");
                        lastTapTime = now;
                        return true;
                    }
                }
                lastTapTime = 0;
                return true;
            }

            case MotionEvent.ACTION_CANCEL:
                if (dragging) Net.I.send("U L");
                dragging = false;
                return true;
        }
        return true;
    }

    private void move(float dx, float dy) {
        // Convert to dp so it feels the same on any screen, then add acceleration:
        // slow finger = precise, fast finger = covers the screen quickly.
        float ddx = dx / density, ddy = dy / density;
        float speed = (float) Math.hypot(ddx, ddy);
        float gain = sensitivity * 1.6f * (1f + Math.min(speed, 40f) / 12f);
        accX += ddx * gain;
        accY += ddy * gain;
        int ix = (int) accX, iy = (int) accY;
        if (ix != 0 || iy != 0) {
            accX -= ix;
            accY -= iy;
            Net.I.send("M " + ix + " " + iy);
        }
    }

    private void scroll(float dx, float dy) {
        // Natural scrolling: content follows your fingers.
        scrollY += dy / density * 4f;
        scrollX += -dx / density * 4f;
        int iy = (int) scrollY, ix = (int) scrollX;
        if (Math.abs(iy) >= 1 && Math.abs(scrollY) >= Math.abs(scrollX)) {
            scrollY -= iy;
            Net.I.send("S " + iy);
        }
        if (Math.abs(ix) >= 8 && Math.abs(scrollX) > Math.abs(scrollY) * 1.5f) {
            scrollX -= ix;
            Net.I.send("H " + ix);
        }
    }
}
