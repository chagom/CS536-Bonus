package com.goeum.bonusglass.agent;

/**
 * Decides when the phone should take a fresh look at the board on its own.
 * Fed once per tracking sample; returns a trigger name or null.
 *
 * Triggers:
 *  - board_found: the board is tracked steadily for the first time
 *  - hands_off: hands were working on the board and it has been quiet for a moment
 *  - board_reacquired: the board was lost for a while and is tracked again
 *  - periodic: a slow background check while the board stays in view
 * User questions are handled by the agent directly and do not pass through here.
 */
public final class ScanTriggerPolicy {
    public static final String BOARD_FOUND = "board_found";
    public static final String HANDS_OFF = "hands_off";
    public static final String BOARD_REACQUIRED = "board_reacquired";
    public static final String PERIODIC = "periodic";

    // Activity is the mean gray-level change per sample on the rectified board. Video noise
    // and pose jitter vary with lighting, so thresholds sit above a learned noise floor
    // (see the "BoardActivity" log): hands are well above it, a still board stays near it.
    static final float ACTIVE_MARGIN = 6f;
    static final float ACTIVE_RATIO = 2.5f;
    static final float QUIET_MARGIN = 2f;
    static final float QUIET_RATIO = 1.5f;
    static final float INITIAL_NOISE_FLOOR = 3f;
    // How fast the floor follows: quickly down, slowly up, so hands never become "noise".
    static final float FLOOR_DOWN_WEIGHT = .3f;
    static final float FLOOR_UP_WEIGHT = .02f;

    static final long STEADY_TRACKING_MS = 1000L;
    static final long QUIET_AFTER_ACTIVITY_MS = 1500L;
    static final long MIN_LOST_FOR_REACQUIRE_MS = 3000L;
    static final long PERIODIC_INTERVAL_MS = 8000L;
    static final long MIN_GAP_BETWEEN_SCANS_MS = 3000L;
    // Single-sample spikes come from pose jumps, not hands; require a short run.
    static final int MIN_ACTIVE_SAMPLES = 2;

    private boolean everTracked;
    private long trackedSinceMs = -1;
    private long lostSinceMs = -1;
    private boolean lostLongEnough;
    private boolean handsActive;
    private long quietSinceMs = -1;
    private long lastScanMs = -1;
    private float noiseFloor = INITIAL_NOISE_FLOOR;
    private int activeSamples;
    private int dropoutSamples;

    public synchronized void reset() {
        everTracked = false;
        trackedSinceMs = -1;
        lostSinceMs = -1;
        lostLongEnough = false;
        handsActive = false;
        quietSinceMs = -1;
        lastScanMs = -1;
        noiseFloor = INITIAL_NOISE_FLOOR;
        activeSamples = 0;
        dropoutSamples = 0;
    }

    public synchronized float noiseFloor() {
        return noiseFloor;
    }

    /** Records that a scan happened for any reason, so periodic checks restart their clock. */
    public synchronized void noteScan(long nowMs) {
        lastScanMs = nowMs;
    }

    /**
     * @param tracked  whether the board pose is reliable in this sample
     * @param activity board-surface change from {@code BoardActivityMeter}, or a negative value
     */
    public synchronized String onSample(boolean tracked, float activity, long nowMs) {
        if (!tracked) {
            trackedSinceMs = -1;
            quietSinceMs = -1;
            activeSamples = 0;
            dropoutSamples++;
            if (lostSinceMs < 0) lostSinceMs = nowMs;
            if (nowMs - lostSinceMs >= MIN_LOST_FOR_REACQUIRE_MS) {
                lostLongEnough = true;
            } else if (everTracked && dropoutSamples >= MIN_ACTIVE_SAMPLES) {
                // A short dropout while tracking usually means a hand is covering the holes.
                handsActive = true;
            }
            return null;
        }

        lostSinceMs = -1;
        dropoutSamples = 0;
        if (trackedSinceMs < 0) trackedSinceMs = nowMs;
        boolean steady = nowMs - trackedSinceMs >= STEADY_TRACKING_MS;

        if (activity >= 0) {
            float activeLevel = noiseFloor * ACTIVE_RATIO + ACTIVE_MARGIN;
            float quietLevel = noiseFloor * QUIET_RATIO + QUIET_MARGIN;
            if (activity >= activeLevel) {
                if (++activeSamples >= MIN_ACTIVE_SAMPLES) handsActive = true;
                quietSinceMs = -1;
            } else if (activity <= quietLevel) {
                activeSamples = 0;
                if (quietSinceMs < 0) quietSinceMs = nowMs;
            } else {
                activeSamples = 0;
                quietSinceMs = -1;
            }
            if (activity < activeLevel) {
                float weight = activity < noiseFloor ? FLOOR_DOWN_WEIGHT : FLOOR_UP_WEIGHT;
                noiseFloor += (activity - noiseFloor) * weight;
            }
        }

        if (!steady) return null;

        if (!everTracked) {
            everTracked = true;
            lostLongEnough = false;
            handsActive = false;
            return fire(BOARD_FOUND, nowMs);
        }
        if (lostLongEnough) {
            lostLongEnough = false;
            handsActive = false;
            return fire(BOARD_REACQUIRED, nowMs);
        }
        boolean gapOk = lastScanMs < 0 || nowMs - lastScanMs >= MIN_GAP_BETWEEN_SCANS_MS;
        if (handsActive && quietSinceMs >= 0 && nowMs - quietSinceMs >= QUIET_AFTER_ACTIVITY_MS
                && gapOk) {
            handsActive = false;
            return fire(HANDS_OFF, nowMs);
        }
        if (!handsActive && (lastScanMs < 0 || nowMs - lastScanMs >= PERIODIC_INTERVAL_MS)) {
            return fire(PERIODIC, nowMs);
        }
        return null;
    }

    private String fire(String trigger, long nowMs) {
        lastScanMs = nowMs;
        return trigger;
    }
}
