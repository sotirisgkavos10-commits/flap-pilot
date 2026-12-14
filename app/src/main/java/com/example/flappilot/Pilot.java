package com.example.flappilot;

/** Decides when to flap. No Android code in here. */
final class Pilot {
    float aim = 0.72f;   // where in the gap to bounce: 0 = top, 1 = bottom
    int leadMs = 70;     // how far ahead to predict, to cover screen and tap delay

    private static final int COOLDOWN_MS = 160;
    private static final int N = 16;
    private final long[] times = new long[N];
    private final float[] heights = new float[N];
    private int count, head;
    private long lastFlap, lastMove;
    private float anchor, gravity;   // gravity in pixels per ms squared, learned while playing
    private boolean started, flapped;

    void reset() {
        count = 0; head = 0; lastFlap = 0; lastMove = 0; started = false; flapped = false;
    }

    boolean update(Vision.Result r, long now, int top, int ground) {
        if (!r.birdFound) { count = 0; return false; }
        if (!started || Math.abs(r.birdY - anchor) > 2) { anchor = r.birdY; lastMove = now; started = true; }
        head = (head + 1) % N;
        times[head] = now;
        heights[head] = r.birdY;
        if (count < N) count++;

        // Speed and gravity from three samples roughly 45 ms apart.
        int mid = older(head, 1, 40);
        int old = mid < 0 ? -1 : older(mid, ((head - mid + N) % N) + 1, 40);
        float vy = 0;   // pixels per ms, positive = falling
        if (mid >= 0 && now - times[mid] < 150) {
            float dt1 = now - times[mid];
            float v1 = (r.birdY - heights[mid]) / dt1;
            vy = v1 + gravity * dt1 / 2;
            if (old >= 0) {
                float dt2 = times[mid] - times[old];
                float v2 = (heights[mid] - heights[old]) / dt2;
                float g = 2 * (v1 - v2) / (dt1 + dt2);
                // Ignore samples that straddle a flap or are just noise.
                if (g > ground * 0.0000007f && g < ground * 0.000006f) gravity += 0.05f * (g - gravity);
            }
        }
        if (gravity == 0) gravity = ground * 0.000002f;
        if (now - lastMove > 1000) return false;   // frozen: menu or game over

        float line = r.pipeFound
                ? r.gapTop + aim * (r.gapBottom - r.gapTop)
                : top + 0.55f * (ground - top);
        float predicted = r.birdY + vy * leadMs + 0.5f * gravity * leadMs * leadMs;
        boolean rising = vy < -0.0001f * ground;
        // Far below the target: flap again even while still going up, to climb faster.
        boolean farBelow = r.pipeFound && r.birdY > line + 0.3f * (r.gapBottom - r.gapTop);
        if (predicted > line && (!rising || farBelow) && now - lastFlap >= COOLDOWN_MS) {
            lastFlap = now;
            flapped = true;
            return true;
        }
        return false;
    }

    // Index of the first sample at least minAge ms older than sample 'from', or -1.
    private int older(int from, int skip, int minAge) {
        for (int i = skip; i < count; i++) {
            int k = (head - i + N) % N;
            if (times[from] - times[k] >= minAge) return k;
        }
        return -1;
    }

    boolean gameLikelyOver(long now) {
        return flapped && now - lastMove > 2500;
    }
}
