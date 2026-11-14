package com.goeum.bonusglass.ui;

/**
 * Drops room noise: low confidence, and long speech unless the learner tapped to talk.
 */
public final class AnswerFilter {
    static final double MIN_CONFIDENCE = 0.4;   // "E14" scores about 0.6
    static final int MAX_ANSWER_WORDS = 12;

    private AnswerFilter() {
    }

    /**
     * @param confidence 0..1, or negative when unknown
     */
    public static boolean accept(String text, double confidence, boolean tapped) {
        if (text == null || text.replaceAll("[\\p{Punct}\\s]", "").isEmpty()) return false;
        if (confidence >= 0 && confidence < MIN_CONFIDENCE) return false;
        return tapped || text.trim().split("\\s+").length <= MAX_ANSWER_WORDS;
    }
}
