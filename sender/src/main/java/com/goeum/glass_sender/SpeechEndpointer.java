package com.goeum.glass_sender;

/**
 * Finds where one spoken answer starts and ends in the glasses' mic, from loudness alone.
 *
 * The mic sits a few centimetres from the wearer's mouth, so their voice is far louder than the
 * room. The quiet before speech sets the noise floor; speech must rise well above it, start soon
 * after listening begins, and ends after a short silence.
 */
public final class SpeechEndpointer {
    public enum State { WAITING, SPEAKING, DONE, NO_SPEECH }

    /** Speech must be this many times louder than the room. */
    static final double ABOVE_FLOOR = 3.0;
    /** Never trigger below this RMS (16-bit samples), however quiet the room. */
    static final double MIN_LEVEL = 300;
    static final int ONSET_FRAMES = 3;

    private final long onsetMs, endSilenceMs, maxSpeechMs;
    private State state = State.WAITING;
    private double floor = -1;
    private double threshold;
    private long elapsedMs, speechStartMs, silentMs;
    private int loudFrames;
    private int frame, firstSpeechFrame = -1;

    /**
     * @param onsetMs speech must start within this time, or nobody answered
     * @param endSilenceMs this much quiet after speech ends the answer
     * @param maxSpeechMs an answer is cut off after this long
     */
    public SpeechEndpointer(long onsetMs, long endSilenceMs, long maxSpeechMs) {
        this.onsetMs = onsetMs;
        this.endSilenceMs = endSilenceMs;
        this.maxSpeechMs = maxSpeechMs;
    }

    /** @param rms loudness of the next frame; @return the state after it */
    public State feed(double rms, long frameMs) {
        if (state == State.DONE || state == State.NO_SPEECH) return state;
        elapsedMs += frameMs;
        if (state == State.WAITING) {
            floor = floor < 0 ? rms : floor * 0.95 + rms * 0.05;
            double level = Math.max(MIN_LEVEL, floor * ABOVE_FLOOR);
            if (rms >= level) {
                if (++loudFrames >= ONSET_FRAMES) {
                    state = State.SPEAKING;
                    threshold = level;   // the room before speech, not the speech itself
                    speechStartMs = elapsedMs - (ONSET_FRAMES - 1) * frameMs;
                    firstSpeechFrame = frame - (ONSET_FRAMES - 1);
                }
            } else {
                loudFrames = 0;
                if (elapsedMs >= onsetMs) state = State.NO_SPEECH;
            }
        } else {
            silentMs = rms < threshold * 0.6 ? silentMs + frameMs : 0;
            if (silentMs >= endSilenceMs || elapsedMs - speechStartMs >= maxSpeechMs) state = State.DONE;
        }
        frame++;
        return state;
    }

    public State state() { return state; }

    /** Index of the first frame of speech, or -1 before speech starts. */
    public int firstSpeechFrame() { return firstSpeechFrame; }
}
