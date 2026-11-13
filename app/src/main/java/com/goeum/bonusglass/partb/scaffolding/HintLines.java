package com.goeum.bonusglass.partb.scaffolding;

/**
 * The fixed sentences for help levels 1 to 3, spoken by the phone without calling the model.
 * Level 4, the exact fix, depends on the circuit and is left to the model.
 */
public final class HintLines {
    public static final int LAST_FIXED_LEVEL = 3;

    private HintLines() { }

    /** @return the sentence to speak, or null when this level has no fixed sentence */
    public static String spoken(String problem, int level, boolean hasBox) {
        if (problem == null) return null;
        boolean dark = problem.startsWith("display");
        boolean wrong = problem.startsWith("wrong");
        boolean swapped = problem.startsWith("button wires");
        switch (level) {
            case 1:
                if (swapped) return "That press arrived on the other button's pin. Which button did you press?";
                if (dark) return "The screen is still dark. What does the display need from the Arduino to start?";
                if (wrong) return "Something here doesn't match the plan. Which connection would you double-check?";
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
     * The level-1 question when the power wires were ticked only by looking together with the
     * assistant, not seen by the camera: they are the first thing to doubt when the display
     * stays dark, and the app asks without calling the model again.
     *
     * @return the sentence, or null when the usual {@link #spoken} line applies
     */
    public static String powerRecheck(String problem, int level, boolean powerTickedByAi) {
        if (!powerTickedByAi || level != 1 || problem == null || !problem.startsWith("display")) {
            return null;
        }
        return "The screen is still dark. We only checked the power wires by eye. Could you check the power side again?";
    }

    public static final String POWER_RECHECK_NOTE = "Check the power wires again?";

    /** A short note for the glasses, to go with {@link #spoken}. */
    public static String glassesNote(int level, boolean hasBox) {
        if (level == 1) return "Take another look at the circuit";
        if (level == 2) return hasBox ? "Look around the yellow box" : "Check that part again";
        return hasBox ? "Check inside the yellow box" : "Check each wire end";
    }
}
