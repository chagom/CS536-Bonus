package com.goeum.bonusglass.ui;

/**
 * Decides whether heard speech is the learner talking to the assistant, in a noisy room.
 * A deliberate tap on the glasses means it is; an answer heard right after a question must also
 * be short, because the room's chatter comes in long sentences and real answers rarely do.
 */
public final class AnswerFilter {
    /** Azure gives about 0.9 for clear words and about 0.6 for hole names like "E14". */
    static final double MIN_CONFIDENCE = 0.4;
    static final int MAX_ANSWER_WORDS = 12;

    private AnswerFilter() { }

    /**
     * @param confidence 0..1, or negative when the recognizer gave none
     * @param deliberate true when the learner tapped to talk
     */
    public static boolean accept(String text, double confidence, boolean deliberate) {
        if (text == null) return false;
        String t = text.trim();
        if (t.isEmpty() || t.replaceAll("[\\p{Punct}\\s]", "").isEmpty()) return false;
        if (confidence >= 0 && confidence < MIN_CONFIDENCE) return false;
        return deliberate || t.split("\\s+").length <= MAX_ANSWER_WORDS;
    }
}
