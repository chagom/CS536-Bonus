package com.goeum.bonusglass.partb.scaffolding;

/**
 * How much help the learner gets: climbs one level at a time while the same problem stays
 * unsolved, starts over for a new problem, and climbs at once when they ask.
 * <p>
 * 0  stay silent and watch
 * 1  a question that points at the symptom ("Why might the screen stay dark?")
 * 2  a wide yellow box around the area, "How about looking around here?"
 * 3  a tight yellow box on the spot, naming what to check inside it
 * 4  the exact fix
 */
public final class HintLadder {
    public static final int MAX_LEVEL = 4;
    /**
     * Pausing to think is not being stuck.
     */
    public static final long FIRST_STEP_MS = 40_000L;
    /**
     * Wait before each further level.
     */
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
     * @param working hands on the board: the clock pauses (not restarts)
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

    /**
     * Replaces the waits, for showing the whole ladder in a short demo.
     */
    public synchronized void setTiming(long firstMs, long laterMs) {
        firstStepMs = firstMs;
        stepMs = laterMs;
    }

    /**
     * The learner asked for help: one level more for the problem in front of them.
     */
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

    // Fixed sentences for levels 1-3, spoken without a model call; level 4 is the model's.

    public static final int LAST_FIXED_LEVEL = 3;

    /**
     * @return the sentence to speak, or null when this level has no fixed sentence
     */
    public static String spoken(String problem, int level, boolean hasBox) {
        if (problem == null) return null;
        boolean dark = problem.startsWith("display");
        boolean wrong = problem.startsWith("wrong");
        boolean swapped = problem.startsWith("button wires");
        switch (level) {
            case 1:
                if (swapped) {
                    return "That press arrived on the other button's pin. Which button did you press?";
                }
                if (dark) {
                    return "The screen is still dark. What does the display need from the Arduino to start?";
                }
                if (wrong) {
                    return "Something here doesn't match the plan. Which connection would you double-check?";
                }
                return "One connection still seems to be missing. What does the circuit still need?";
            case 2:
                return hasBox ? "How about looking around here?"
                        : "How about checking that part of the circuit again?";
            case 3:
                String check = swapped ? "Check where each button's signal wire goes"
                        : dark ? "Check which wire goes into each display pin"
                        : wrong ? "Check where each wire end goes"
                        : "Check which connection is still empty";
                return check + (hasBox ? " inside the yellow box." : ".");
            default:
                return null;
        }
    }

    /**
     * Level 1 when power wires were ticked only by the assistant: doubt them first, no model call.
     *
     * @return the sentence, or null when the usual {@link #spoken} line applies
     */
    public static String powerRecheck(String problem, int level, boolean powerTickedByAi) {
        if (!powerTickedByAi || level != 1 || problem == null || !problem.startsWith("display")) {
            return null;
        }
        return "The screen is still dark. We only checked the power wires by eye. "
                + "Could you check the power side again?";
    }

    public static final String POWER_RECHECK_NOTE = "Check the power wires again?";

    /**
     * A short note for the glasses, to go with {@link #spoken}.
     */
    public static String glassesNote(int level, boolean hasBox) {
        if (level == 1) return "Take another look at the circuit";
        if (level == 2) return hasBox ? "Look around the yellow box" : "Check that part again";
        return hasBox ? "Check inside the yellow box" : "Check each wire end";
    }
}
