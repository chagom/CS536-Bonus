package com.goeum.bonusglass.partb.scaffolding;

/**
 * Notices a learner who has stopped with nothing measurably wrong: hands off the board and the
 * board unchanged for a long while. That is the one sign of being stuck the sensors can give
 * when no check has failed. It fires once, and only further work on the board re-arms it.
 */
public final class StallWatch {
    public static final long STALL_MS = 90_000L;

    private long stallMs = STALL_MS;
    private String lastState;
    private long quietSinceMs;
    private long lastUpdateMs;
    private boolean fired;

    /** Replaces the wait, for a short demo. */
    public synchronized void setStallMs(long ms) {
        stallMs = ms;
    }

    public synchronized void reset() {
        lastState = null;
        fired = false;
    }

    /**
     * @param state    a coarse description of the board; a change counts as progress
     * @param working  the learner's hands are on the board
     * @param watching false pauses the clock: the board is out of sight, or a known problem
     *                 already has its own help going
     * @return true once when it is time to offer help
     */
    public synchronized boolean update(String state, boolean working, boolean watching, long nowMs) {
        long sinceLast = nowMs - lastUpdateMs;
        lastUpdateMs = nowMs;
        if (working || !state.equals(lastState)) {
            lastState = state;
            quietSinceMs = nowMs;
            fired = false;
            return false;
        }
        if (!watching) {
            quietSinceMs += sinceLast;
            return false;
        }
        if (fired || nowMs - quietSinceMs < stallMs) return false;
        fired = true;
        return true;
    }
}
