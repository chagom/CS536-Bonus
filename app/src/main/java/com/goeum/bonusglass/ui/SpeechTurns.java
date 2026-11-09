package com.goeum.bonusglass.ui;

import java.util.ArrayDeque;

/**
 * Who may talk right now. Nothing plays over the learner while the mic is open, and an automatic
 * remark never cuts off what is already being said; it waits its turn, in order. An answer to a
 * question does not wait. What is waiting is dropped if the learner asks something, because it
 * is then stale. Waits end on their own in case the speech engine never reports back.
 */
final class SpeechTurns {
    static final long LISTEN_LIMIT_MS = 20_000L;
    static final long PLAYING_LIMIT_MS = 30_000L;
    static final int MAX_WAITING = 3;

    static final class Line {
        final String id;
        final String text;
        final boolean answer;

        Line(String id, String text, boolean answer) {
            this.id = id;
            this.text = text;
            this.answer = answer;
        }
    }

    private final ArrayDeque<Line> waiting = new ArrayDeque<>();
    private long listeningUntilMs = -1;
    private String playingId;
    private long playingUntilMs = -1;

    synchronized void startListening(long nowMs) {
        listeningUntilMs = nowMs + LISTEN_LIMIT_MS;
        playingId = null;
        waiting.clear();
    }

    /** @return a line that waited and should play now, or null */
    synchronized Line stopListening(boolean asked) {
        listeningUntilMs = -1;
        if (asked) waiting.clear();
        return waiting.poll();
    }

    /** @return true when the line may play now; otherwise it waits its turn */
    synchronized boolean offer(Line line, long nowMs) {
        boolean listening = nowMs < listeningUntilMs;
        boolean playing = playingId != null && nowMs < playingUntilMs;
        if (listening || (playing && !line.answer)) {
            while (waiting.size() >= MAX_WAITING) waiting.removeFirst();
            waiting.addLast(line);
            return false;
        }
        playingId = line.id;
        playingUntilMs = nowMs + PLAYING_LIMIT_MS;
        return true;
    }

    /** @return the next line to play now that this one has ended, or null */
    synchronized Line finished(String id, long nowMs) {
        if (id == null || !id.equals(playingId)) return null;
        playingId = null;
        return nowMs < listeningUntilMs ? null : waiting.poll();
    }

    /** The learner typed a question: whatever was playing or waiting is out of date. */
    synchronized void interrupt() {
        playingId = null;
        waiting.clear();
    }
}
