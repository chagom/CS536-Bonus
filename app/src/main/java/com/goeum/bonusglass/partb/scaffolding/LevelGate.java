package com.goeum.bonusglass.partb.scaffolding;

/**
 * Keeps the assistant's pointing within the help level, in code rather than only in the prompt.
 * Condition "direct" turns this off and makes a question jump straight to the fix.
 * <p>
 * Levels 0-1: no box. Level 2: the box is widened to the ladder's wide margin, and a "confirm"
 * box (an either-or about one spot) is dropped, since any box there points at the spot.
 * Levels 3-4: the box as the assistant gave it. Condition ai_box=false draws none at all.
 */
public final class LevelGate {
    /** The ladder's margins, in pitches: wide at level 2, tight from level 3. */
    public static final double WIDE = 3, TIGHT = .8;

    private LevelGate() {
    }

    public static boolean enforced(String condition) {
        return !"direct".equals(condition);
    }

    /** Levels a learner's question climbs. */
    public static int helpStep(boolean enforce) {
        return enforce ? 1 : HintLadder.MAX_LEVEL;
    }

    /**
     * @param box the assistant's box with the tight margin, or null
     * @return the box to draw, or null when the level allows none
     */
    public static double[] aiBox(double[] box, String kind, int level, boolean enforce, boolean boxes) {
        if (box == null || !boxes) return null;
        if (!enforce || level >= 3) return box;
        if (level <= 1 || "confirm".equals(kind)) return null;
        double d = WIDE - TIGHT;
        return new double[]{box[0] - d, box[1] - d, box[2] + d, box[3] + d};
    }

    /** @return "shown", "widened", "blocked" or "suppressed" (by the condition), for the session log */
    public static String action(double[] box, double[] gated, boolean boxes) {
        return !boxes ? "suppressed" : gated == null ? "blocked" : gated == box ? "shown" : "widened";
    }
}
