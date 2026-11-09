package com.goeum.bonusglass.partb.scaffolding;

/**
 * Adaptive scaffolding: how much help the learner gets for the problem in front of them.
 *
 * Help starts at nothing and climbs one level at a time while the same problem stays unsolved,
 * so a learner who is making progress is left alone and one who is stuck gets more specific
 * help. A new problem, or none, starts over at level 0. Asking about it climbs one level at once.
 *
 *  0  stay silent and watch
 *  1  a question that points at the symptom ("Why might the screen stay dark?")
 *  2  a wide yellow box around the area, "How about looking around here?"
 *  3  a tight yellow box on the spot, naming what to check inside it
 *  4  the exact fix
 */
public final class HintLadder {
    public static final int MAX_LEVEL = 4;
    /** How long a problem must stand before the first help: pausing to think is not being stuck. */
    public static final long FIRST_STEP_MS = 40_000L;
    /** Time the same problem must stay unsolved before help climbs each further level. */
    public static final long STEP_MS = 20_000L;

    private long firstStepMs = FIRST_STEP_MS;
    private long stepMs = STEP_MS;
    private String problem;
    private int level;
    private long levelSinceMs;
    private long lastUpdateMs;

    /**
     * @param problem a stable name for the current problem (e.g. "screen_dark"), or null when
     *                nothing is wrong
     * @return the help level for this moment
     */
    public synchronized int update(String problem, long nowMs) {
        return update(problem, false, nowMs);
    }

    /**
     * @param working true while the learner's hands are on the board: they are trying something,
     *                so the clock toward more help is paused (not restarted) until they stop
     */
    public synchronized int update(String problem, boolean working, long nowMs) {
        long sinceLast = nowMs - lastUpdateMs;
        lastUpdateMs = nowMs;
        if (problem == null) {
            this.problem = null;
            level = 0;
            return 0;
        }
        if (!problem.equals(this.problem)) {
            this.problem = problem;
            level = 0;
            levelSinceMs = nowMs;
            return 0;
        }
        if (working) {
            levelSinceMs += sinceLast;   // the time spent working does not count
            return level;
        }
        while (level < MAX_LEVEL && nowMs - levelSinceMs >= (level == 0 ? firstStepMs : stepMs)) {
            levelSinceMs += level == 0 ? firstStepMs : stepMs;
            level++;
        }
        return level;
    }

    /** Replaces the waits, for showing the whole ladder in a short demo. */
    public synchronized void setTiming(long firstMs, long laterMs) {
        firstStepMs = firstMs;
        stepMs = laterMs;
    }

    /** The learner asked for help: one level more for the problem in front of them. */
    public synchronized int askedForHelp(long nowMs) {
        if (problem == null) return 0;
        level = Math.min(MAX_LEVEL, level + 1);
        levelSinceMs = nowMs;
        return level;
    }

    public synchronized int level() {
        return level;
    }

    public synchronized String problem() {
        return problem;
    }

    public synchronized void reset() {
        problem = null;
        level = 0;
    }
}
