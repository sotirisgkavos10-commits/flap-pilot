package com.example.flappilot;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Finds the bird and the next pipe gap in one screen frame. No Android code in here. */
final class Vision {
    static final class Config {
        int birdColor, pipeColor;
        int birdX, top, ground;      // frame pixels
        int tolerance = 35;
    }

    static final class Result {
        boolean birdFound, pipeFound;
        float birdY, birdRadius;
        int pipeLeft, pipeRight, gapTop, gapBottom;
    }

    static boolean matches(int a, int b, int tol) {
        return Math.abs(((a >> 16) & 255) - ((b >> 16) & 255)) <= tol
            && Math.abs(((a >> 8) & 255) - ((b >> 8) & 255)) <= tol
            && Math.abs((a & 255) - (b & 255)) <= tol;
    }

    static Result analyze(int[] px, int w, int h, Config c) {
        Result r = new Result();
        int top = Math.max(0, c.top), ground = Math.min(h, c.ground);
        if (ground - top < 20) return r;
        findBird(px, w, top, ground, c, r);
        findPipe(px, w, h, top, ground, c, r);
        return r;
    }

    // The bird stays in one column, so only look in a narrow strip around it.
    private static void findBird(int[] px, int w, int top, int ground, Config c, Result r) {
        int half = Math.max(4, w * 6 / 100);
        int x0 = Math.max(0, c.birdX - half), x1 = Math.min(w - 1, c.birdX + half);
        int bestCount = 0, bestStart = 0, bestEnd = 0;
        float bestSum = 0, sum = 0;
        int count = 0, start = -1, end = -1;
        for (int y = top; y <= ground; y++) {
            int n = 0;
            if (y < ground) {
                for (int x = x0; x <= x1; x++) if (matches(px[y * w + x], c.birdColor, c.tolerance)) n++;
            }
            if (n >= 2) {
                if (start < 0) start = y;
                end = y;
                count += n;
                sum += (float) n * y;
            } else if (start >= 0 && (y - end > 3 || y == ground)) {
                if (count > bestCount) {
                    bestCount = count; bestSum = sum; bestStart = start; bestEnd = end;
                }
                start = -1; count = 0; sum = 0;
            }
        }
        if (bestCount < 8) return;
        r.birdFound = true;
        r.birdY = bestSum / bestCount;
        float radius = (bestEnd - bestStart + 1) / 2f;
        r.birdRadius = Math.max(w * 0.025f, Math.min(w * 0.08f, radius));
    }

    // A pipe column is one where a good share of the pixels has the pipe colour.
    private static void findPipe(int[] px, int w, int h, int top, int ground, Config c, Result r) {
        int need = (ground - top) / 5;
        float radius = r.birdFound ? r.birdRadius : w * 0.04f;
        int from = Math.max(0, c.birdX - w / 4);
        int start = -1, end = -1;
        for (int x = from; x <= w; x++) {
            boolean pipe = false;
            if (x < w) {
                int n = 0;
                for (int y = top; y < ground; y++) if (matches(px[y * w + x], c.pipeColor, c.tolerance)) n++;
                pipe = n >= need;
            }
            if (pipe) {
                if (start < 0) start = x;
                end = x;
            } else if (start >= 0 && (x - end > 3 || x == w)) {
                boolean wideEnough = end - start + 1 >= w * 4 / 100;
                boolean stillAhead = end >= c.birdX - radius;
                if (wideEnough && stillAhead && measureGap(px, w, h, top, ground, start, end, c, r)) return;
                start = -1;
            }
        }
    }

    private static boolean measureGap(int[] px, int w, int h, int top, int ground,
                                      int left, int right, Config c, Result r) {
        List<Integer> tops = new ArrayList<>(), bottoms = new ArrayList<>();
        for (int x = left; x <= right; x += 2) {
            int bestLen = 0, bestStart = 0, start = -1;
            for (int y = top; y <= ground; y++) {
                boolean open = y < ground && !matches(px[y * w + x], c.pipeColor, c.tolerance);
                if (open) {
                    if (start < 0) start = y;
                } else if (start >= 0) {
                    if (y - start > bestLen) { bestLen = y - start; bestStart = start; }
                    start = -1;
                }
            }
            if (bestLen >= h * 6 / 100) {
                tops.add(bestStart);
                bottoms.add(bestStart + bestLen);
            }
        }
        if (tops.isEmpty()) return false;
        Collections.sort(tops);
        Collections.sort(bottoms);
        r.pipeFound = true;
        r.pipeLeft = left;
        r.pipeRight = right;
        r.gapTop = tops.get((tops.size() - 1) * 3 / 4);
        r.gapBottom = bottoms.get((bottoms.size() - 1) / 4);
        return true;
    }
}
