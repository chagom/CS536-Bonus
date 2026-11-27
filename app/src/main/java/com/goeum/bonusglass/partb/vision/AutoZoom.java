package com.goeum.bonusglass.partb.vision;

/**
 * Digital zoom that follows the board. The window {centerX, centerY, size} is a sensor crop;
 * it closes in until the board fills FILL of the frame, and goes back when the board is lost.
 */
public final class AutoZoom {
    // about what the sitting recordings showed, where the detectors were tuned
    static final double FILL = .5;

    // Past ~3.2 the video only upsamples, but the encoder still spends its bits on the board.
    static final double MAX_ZOOM = 4.5;
    static final double RESIZE = 1.25, RECENTER = .15;   // changes smaller than these are ignored
    static final int STEADY_FRAMES = 3;
    static final long LOST_MS = 2500;
    static final long SETTLE_MS = 700;   // frames from the old window are still arriving

    private final double[] base;
    private double[] window;
    private int steady;
    private long lastSeenMs = -1, changedMs = Long.MIN_VALUE / 2;

    public AutoZoom(double[] base) {
        this.base = base.clone();
        window = base.clone();
    }

    public double[] base() {
        return base.clone();
    }

    public double[] window() {
        return window.clone();
    }

    public boolean atBase() {
        return same(window, base);
    }

    /** True right after a change, while the camera may still send the old window. */
    public boolean settling(long nowMs) {
        return nowMs - changedMs < SETTLE_MS;
    }

    /**
     * @param corners board outline (0..1), or null
     * @return the window to apply, or null
     */
    public double[] update(float[] corners, long nowMs) {
        if (settling(nowMs)) return null;

        if (corners == null || corners.length < 4) {
            steady = 0;
            boolean lost = lastSeenMs >= 0 && nowMs - lastSeenMs > LOST_MS;
            return lost && !atBase() ? change(base, nowMs) : null;
        }

        lastSeenMs = nowMs;
        double minX = 1, minY = 1, maxX = 0, maxY = 0;

        for (int i = 0; i + 1 < corners.length; i += 2) {
            double x = window[0] - window[2] / 2 + corners[i] * window[2];
            double y = window[1] - window[2] / 2 + corners[i + 1] * window[2];

            minX = Math.min(minX, x);
            maxX = Math.max(maxX, x);
            minY = Math.min(minY, y);
            maxY = Math.max(maxY, y);
        }

        double size = clamp(Math.max(maxX - minX, maxY - minY) / FILL, 1 / MAX_ZOOM, 1);
        double[] wanted = {clamp((minX + maxX) / 2, size / 2, 1 - size / 2),
                clamp((minY + maxY) / 2, size / 2, 1 - size / 2), size};
        boolean resize = size > window[2] * RESIZE || size < window[2] / RESIZE;
        boolean recenter =
                Math.hypot(wanted[0] - window[0], wanted[1] - window[1]) > RECENTER * window[2];

        steady = resize || recenter ? steady + 1 : 0;
        return steady >= STEADY_FRAMES ? change(wanted, nowMs) : null;
    }

    private double[] change(double[] next, long nowMs) {
        window = next.clone();
        steady = 0;
        changedMs = nowMs;

        if (same(next, base)) lastSeenMs = -1;

        return next.clone();
    }

    private static boolean same(double[] a, double[] b) {
        return Math.abs(a[0] - b[0]) < 1e-6 && Math.abs(a[1] - b[1]) < 1e-6 &&
                Math.abs(a[2] - b[2]) < 1e-6;
    }

    private static double clamp(double value, double low, double high) {
        return Math.max(low, Math.min(high, value));
    }
}
