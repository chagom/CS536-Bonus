package com.goeum.bonusglass.partb.vision;

/**
 * Digital zoom that follows the board. The window {centerX, centerY, size} is a sensor crop.
 * It closes in a step at a time, recentering each step, until the board fills FILL of the
 * frame; without the board it steps back one level at a time toward the base.
 */
public final class AutoZoom {
    // about what the sitting recordings showed, where the detectors were tuned
    static final double FILL = .5;

    // Past ~3.2 the video only upsamples, but the encoder still spends its bits on the board.
    static final double MAX_ZOOM = 4.5;
    static final double STEP = 1.2;   // one change narrows or widens the window at most this much
    static final double RESIZE = 1.1, RECENTER = .15;   // smaller changes are ignored
    static final int STEADY_FRAMES = 3;
    static final long LOST_MS = 2000;
    static final long CONFIRM_MS = 6000;   // zoomed in on a guess this long without the grid
    static final long BACKOFF_MS = 3000;   // no closing in this long after stepping back
    static final long SETTLE_MS = 700;   // frames from the old window are still arriving

    private final double[] base;
    private double[] window;
    private int steady;
    private long lastSeenMs = -1, lastConfirmedMs = -1, backedOffMs = Long.MIN_VALUE / 2;
    private long changedMs = Long.MIN_VALUE / 2;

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

    /** A board the regular tracker confirmed. */
    public double[] update(float[] corners, long nowMs) {
        return update(corners, true, nowMs);
    }

    /**
     * @param corners   board outline (0..1), or null
     * @param confirmed from the hole grid (live or held), not only a guess like BoardBody's
     * @return the window to apply, or null
     */
    public double[] update(float[] corners, boolean confirmed, long nowMs) {
        if (settling(nowMs)) return null;

        boolean seen = corners != null && corners.length >= 8;

        if (seen) lastSeenMs = nowMs;

        if (seen && confirmed) lastConfirmedMs = nowMs;

        boolean lost = !seen && lastSeenMs >= 0 && nowMs - lastSeenMs > LOST_MS;
        boolean unconfirmed = !atBase() && nowMs - lastConfirmedMs > CONFIRM_MS;

        // A guess the grid never confirmed goes straight back; a lost board one level.
        if ((lost || unconfirmed) && !atBase()) {
            steady = 0;
            backedOffMs = nowMs;
            lastSeenMs = lastConfirmedMs = nowMs;   // the next step back waits again
            return change(unconfirmed ? base.clone() : stepBack(), nowMs);
        }

        if (!seen) {
            steady = 0;
            return null;
        }

        double[] wanted = wanted(corners);

        // Close in at most one step, and not right after stepping back.
        double size = wanted[2] < window[2] && nowMs - backedOffMs < BACKOFF_MS ? window[2]
                : clamp(wanted[2], window[2] / STEP, window[2] * STEP);
        double[] next = {clamp(wanted[0], size / 2, 1 - size / 2),
                clamp(wanted[1], size / 2, 1 - size / 2), size};

        boolean atLimit = Math.abs(wanted[2] - window[2]) > 1e-9
                && (wanted[2] <= 1 / MAX_ZOOM + 1e-9 || wanted[2] >= base[2] - 1e-9);
        boolean resize = size != window[2] && (wanted[2] > window[2] * RESIZE
                || wanted[2] < window[2] / RESIZE || atLimit);
        boolean recenter =
                Math.hypot(wanted[0] - window[0], wanted[1] - window[1]) > RECENTER * window[2];

        steady = resize || recenter ? steady + 1 : 0;

        if (steady < STEADY_FRAMES) return null;

        if (atBase()) lastConfirmedMs = confirmed ? nowMs : nowMs - 1;   // the guess clock starts

        return change(next, nowMs);
    }

    /** The window that would show the board at FILL, on the sensor. */
    private double[] wanted(float[] corners) {
        double minX = 1, minY = 1, maxX = 0, maxY = 0;

        for (int i = 0; i + 1 < corners.length; i += 2) {
            double x = window[0] - window[2] / 2 + corners[i] * window[2];
            double y = window[1] - window[2] / 2 + corners[i + 1] * window[2];

            minX = Math.min(minX, x);
            maxX = Math.max(maxX, x);
            minY = Math.min(minY, y);
            maxY = Math.max(maxY, y);
        }

        double size = clamp(Math.max(maxX - minX, maxY - minY) / FILL, 1 / MAX_ZOOM, base[2]);
        return new double[]{(minX + maxX) / 2, (minY + maxY) / 2, size};
    }

    /** One level wider, the center moving toward the base's by the same share. */
    private double[] stepBack() {
        double size = Math.min(base[2], window[2] * STEP);
        double share = base[2] - window[2] < 1e-9 ? 1
                : (size - window[2]) / (base[2] - window[2]);

        if (size >= base[2] - 1e-9) return base.clone();

        double cx = window[0] + (base[0] - window[0]) * share;
        double cy = window[1] + (base[1] - window[1]) * share;
        return new double[]{clamp(cx, size / 2, 1 - size / 2), clamp(cy, size / 2, 1 - size / 2),
                size};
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
