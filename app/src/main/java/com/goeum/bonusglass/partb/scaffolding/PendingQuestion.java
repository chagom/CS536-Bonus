package com.goeum.bonusglass.partb.scaffolding;

import java.util.Locale;

/**
 * The bot's last question. The learner's next words answer it and do not raise the help level,
 * unless they ask back, ask for help, or say yes to an offer of help.
 */
public final class PendingQuestion {
    /** Later than this, the learner's words are a new remark, not the answer. */
    public static final long WINDOW_MS = 30_000L;

    private String question;
    private long askedMs;

    /**
     * @param question what the bot's latest line asks, or null when it asks nothing. An
     *                 invitation ("How about looking around here?") asks nothing.
     */
    public synchronized void asked(String question, long nowMs) {
        this.question = question == null || question.startsWith("How about") ? null : question;
        askedMs = nowMs;
    }

    public synchronized boolean pending() {
        return question != null;
    }

    public synchronized void clear() {
        question = null;
    }

    /**
     * Uses up the pending question.
     *
     * @return the question these words answer, or null when they count as a help request
     */
    public synchronized String answers(String words, long nowMs) {
        String q = question;
        question = null;
        if (q == null || nowMs - askedMs > WINDOW_MS || asksForHelp(q, words)) return null;
        return q;
    }

    static boolean asksForHelp(String question, String words) {
        String w = " " + words.toLowerCase(Locale.US).replaceAll("[^a-z0-9' ]", " ").trim() + " ";
        if (words.trim().endsWith("?")
                || w.matches(" (what|which|where|why|how|can|could|should|would|will|do|does|is|are) .*")
                || w.matches(".* (help|hint|don't know|dont know|not sure|no idea|tell me|show me) .*")) {
            return true;
        }
        boolean offer = question.toLowerCase(Locale.US).matches(".*\\b(hint|hand|help)\\b.*");
        return offer && w.matches(" (yes|yeah|yep|sure|ok|okay|please) .*");
    }
}
