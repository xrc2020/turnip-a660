package com.xrc.babycam.core;

/**
 * Simple motion detector: shrinks the picture's brightness (Y plane of NV21) into
 * a 32x24 grid and counts how many squares changed since the last check.
 * Overall brightness changes (light switched on, camera auto-exposure) are ignored.
 */
public final class Motion {
    private static final int GW = 32, GH = 24;
    private static final int[] DIFF = {26, 16, 10};          // per-square change needed (low/med/high)
    private static final float[] AREA = {0.08f, 0.035f, 0.015f}; // share of squares that must change

    private int[] prev;
    private int hits;
    public volatile int sensitivity = 1; // 0 low, 1 medium, 2 high

    /** Returns true when motion is seen in 2 checks in a row. */
    public boolean process(byte[] nv21, int w, int h) {
        int[] cur = new int[GW * GH];
        int bw = Math.max(1, w / GW), bh = Math.max(1, h / GH);
        int stepX = Math.max(1, bw / 4), stepY = Math.max(1, bh / 4);
        for (int gy = 0; gy < GH; gy++) {
            for (int gx = 0; gx < GW; gx++) {
                int sum = 0, n = 0;
                int y0 = gy * bh, x0 = gx * bw;
                for (int y = y0; y < y0 + bh && y < h; y += stepY) {
                    int row = y * w;
                    for (int x = x0; x < x0 + bw && x < w; x += stepX) {
                        sum += nv21[row + x] & 0xFF;
                        n++;
                    }
                }
                cur[gy * GW + gx] = n == 0 ? 0 : sum / n;
            }
        }
        int[] p = prev;
        prev = cur;
        if (p == null) return false;

        long total = 0;
        for (int i = 0; i < cur.length; i++) total += cur[i] - p[i];
        int mean = (int) (total / cur.length);
        if (Math.abs(mean) > 60) { // whole picture jumped (lights on/off): not motion
            hits = 0;
            return false;
        }
        int s = Math.max(0, Math.min(2, sensitivity));
        int changed = 0;
        for (int i = 0; i < cur.length; i++) {
            if (Math.abs(cur[i] - p[i] - mean) > DIFF[s]) changed++;
        }
        boolean moving = changed >= AREA[s] * cur.length;
        hits = moving ? hits + 1 : 0;
        return hits >= 2;
    }
}
