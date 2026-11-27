package com.goeum.bonusglass.partb.scaffolding;

/**
 * Keeps the assistant's box within the help level: none at 0-1, widened at 2, as given at 3-4.
 * Condition "direct" turns this off.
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
     * @param box the assistant's box, or null
     * @return the box to draw, or null
     */
    public static double[] aiBox(double[] box, String kind, int level, boolean enforce,
                                 boolean boxes) {
        if (box == null || !boxes) return null;

        if (!enforce || level >= 3) return box;

        if (level <= 1 || "confirm".equals(kind)) return null;

        double d = WIDE - TIGHT;
        return new double[]{box[0] - d, box[1] - d, box[2] + d, box[3] + d};
    }

    /** @return "shown", "widened", "blocked" or "suppressed", for the session log */
    public static String action(double[] box, double[] gated, boolean boxes) {
        return !boxes ? "suppressed" :
                gated == null ? "blocked" : gated == box ? "shown" : "widened";
    }
}
