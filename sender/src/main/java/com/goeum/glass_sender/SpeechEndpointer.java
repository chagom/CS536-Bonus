package com.goeum.glass_sender;

/** Finds the start and end of one spoken answer from loudness alone. */
public final class SpeechEndpointer {
    public enum State {WAITING, SPEAKING, DONE, NO_SPEECH}

    static final double ABOVE_FLOOR = 3.0;   // speech vs. room loudness
    static final double MIN_LEVEL = 300;     // 16-bit RMS
    static final int ONSET_FRAMES = 3;

    private final long onsetMs, endSilenceMs, maxSpeechMs;
    private State state = State.WAITING;
    private double floor = -1, threshold;
    private long elapsedMs, speechStartMs, silentMs;
    private int loudFrames, frame, firstSpeechFrame = -1;

    public SpeechEndpointer(long onsetMs, long endSilenceMs, long maxSpeechMs) {
        this.onsetMs = onsetMs;
        this.endSilenceMs = endSilenceMs;
        this.maxSpeechMs = maxSpeechMs;
    }

    public State feed(double rms, long frameMs) {
        if (state == State.DONE || state == State.NO_SPEECH) return state;

        elapsedMs += frameMs;

        if (state == State.WAITING) {
            floor = floor < 0 ? rms : floor * 0.95 + rms * 0.05;
            double level = Math.max(MIN_LEVEL, floor * ABOVE_FLOOR);

            if (rms < level) {
                loudFrames = 0;

                if (elapsedMs >= onsetMs) state = State.NO_SPEECH;
            } else if (++loudFrames >= ONSET_FRAMES) {
                state = State.SPEAKING;
                threshold = level;
                speechStartMs = elapsedMs - (ONSET_FRAMES - 1) * frameMs;
                firstSpeechFrame = frame - (ONSET_FRAMES - 1);
            }
        } else {
            silentMs = rms < threshold * 0.6 ? silentMs + frameMs : 0;

            if (silentMs >= endSilenceMs || elapsedMs - speechStartMs >= maxSpeechMs)
                state = State.DONE;
        }

        frame++;
        return state;
    }

    public int firstSpeechFrame() {
        return firstSpeechFrame;
    }
}
