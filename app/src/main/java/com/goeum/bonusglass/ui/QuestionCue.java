package com.goeum.bonusglass.ui;

/**
 * Text-to-speech voices read questions with a falling, statement-like tone, so a question is
 * also shown: on the phone as "asks", and on the glasses as the question itself after a "?".
 */
public final class QuestionCue {
    /**
     * Longest note the glasses show legibly.
     */
    static final int GLASSES_MAX = 58;

    private QuestionCue() {
    }

    /**
     * @return the question the line ends on, or null when the line does not ask anything
     */
    public static String question(String spoken) {
        if (spoken == null) return null;
        String text = spoken.trim();
        if (!text.endsWith("?")) return null;
        // The last sentence: what the learner is asked to answer.
        int start = 0;
        for (int i = text.length() - 2; i >= 0; i--) {
            char c = text.charAt(i);
            if (c == '.' || c == '!' || c == '?') {
                start = i + 1;
                break;
            }
        }
        return text.substring(start).trim();
    }

    /**
     * The glasses note for a question, or null when the line is not one.
     */
    public static String glassesNote(String spoken) {
        String q = question(spoken);
        if (q == null) return null;
        String note = "? " + q;
        return note.length() <= GLASSES_MAX ? note : note.substring(0, GLASSES_MAX - 1).trim() + "…";
    }

    /**
     * The phone's assistant line: "asks" for a question, so it reads as one.
     */
    public static String phoneLine(String spoken) {
        return (question(spoken) != null ? "Assistant asks · " : "Assistant · ") + spoken;
    }
}
