package com.goeum.bonusglass.partb.scaffolding;

/**
 * How much help the learner gets. It follows the target being worked on (the parts a problem
 * concerns), not the exact error: another wrong placement of the same part, or "missing X"
 * turning into "wrong X", keeps the level. It climbs one level for a failed attempt (hands on
 * the board, then away for {@link #SETTLE_MS} with the target still wrong), with time while
 * the learner is idle, and at once when they ask. It starts over when the target is solved or
 * the learner turns to other parts.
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
    /** Hands away this long, with a steady reading, before an attempt is judged. */
    public static final long SETTLE_MS = 3_000L;

    /** One try at the target: hands on the board, then away. */
    public static final class Attempt {
        public final String target, before, after, result;

        Attempt(String target, String before, String after, String result) {
            this.target = target;
            this.before = before;
            this.after = after;
            this.result = result;
        }
    }

    private long firstStepMs = FIRST_STEP_MS;
    private long stepMs = STEP_MS;
    private String problem, target;
    private int level;
    private long levelSinceMs;
    private long lastUpdateMs;
    private String triedProblem;   // the problem when the hands went to the board, or null
    private boolean wasWorking;
    private long awaySinceMs = -1;
    private Attempt attempt;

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
        return update(problem, problem, working, true, nowMs);
    }

    /**
     * @param target  the parts the problem concerns, as comma-separated ids ("button,resistor"),
     *                or a name for a problem without parts ("display"); null with no problem
     * @param settled the reading has held still long enough to be trusted
     */
    public synchronized int update(String target, String problem, boolean working, boolean settled, long nowMs) {
        long sinceLast = nowMs - lastUpdateMs;
        lastUpdateMs = nowMs;
        if (working) {
            awaySinceMs = -1;
            // Only hands that reach for a problem already there make an attempt on it.
            if (!wasWorking && triedProblem == null && this.problem != null) triedProblem = this.problem;
        } else if (awaySinceMs < 0) {
            awaySinceMs = nowMs;
        }
        wasWorking = working;
        boolean same = problem != null && sameTarget(target, this.target);
        // A solved or changed target is plain at once; a target still wrong waits out the settle.
        boolean judged = triedProblem != null && !working && settled
                && (!same || nowMs - awaySinceMs >= SETTLE_MS);
        if (judged) {
            attempt = new Attempt(this.target, triedProblem, problem,
                    problem == null ? "fixed" : same ? "failed" : "other_target");
            triedProblem = null;
        }
        if (problem == null) {
            this.problem = this.target = null;
            level = 0;
            return 0;
        }
        if (!same) {
            this.problem = problem;
            this.target = target;
            level = 0;
            levelSinceMs = nowMs;
            triedProblem = null;
            return 0;
        }
        this.problem = problem;   // the same target: keep the level, show the latest wording
        this.target = target;
        if (judged) {
            level = Math.min(MAX_LEVEL, level + 1);
            levelSinceMs = nowMs;
            return level;
        }
        if (working || triedProblem != null && nowMs - awaySinceMs < SETTLE_MS) {
            levelSinceMs += sinceLast;   // working, or the work about to be judged: not idle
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
        return askedForHelp(nowMs, 1);
    }

    /** @param step levels to climb; {@link #MAX_LEVEL} goes straight to the fix */
    public synchronized int askedForHelp(long nowMs, int step) {
        if (problem == null) return 0;
        level = Math.min(MAX_LEVEL, level + step);
        levelSinceMs = nowMs;
        return level;
    }

    public synchronized int level() {
        return level;
    }

    public synchronized String problem() {
        return problem;
    }

    public synchronized String target() {
        return target;
    }

    /** @return the attempt judged at the last update, once, or null */
    public synchronized Attempt takeAttempt() {
        Attempt a = attempt;
        attempt = null;
        return a;
    }

    /** Targets are the same when they share a part. */
    static boolean sameTarget(String a, String b) {
        if (a == null || b == null) return false;
        if (a.equals(b)) return true;
        java.util.List<String> parts = java.util.Arrays.asList(b.split(","));
        for (String part : a.split(",")) {
            if (parts.contains(part)) return true;
        }
        return false;
    }

    public synchronized void reset() {
        problem = target = triedProblem = null;
        attempt = null;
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
