package com.goeum.bonusglass.partb.scaffolding;

/** Hands off and the board unchanged for long, with nothing wrong: fires once. */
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
     * @param state a coarse board description; a change is progress
     * @param working hands on the board
     * @param watching false pauses the clock
     * @return true once when it is time to offer help
     */
    public synchronized boolean update(String state, boolean working, boolean watching,
                                       long nowMs) {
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
