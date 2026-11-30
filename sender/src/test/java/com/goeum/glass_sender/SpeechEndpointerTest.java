package com.goeum.glass_sender;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class SpeechEndpointerTest {
    private static SpeechEndpointer.State feed(SpeechEndpointer e, double rms, int frames) {
        SpeechEndpointer.State s = null;

        for (int i = 0; i < frames; i++) s = e.feed(rms, 20);

        return s;
    }

    @Test
    public void quietRoomThenAnswerThenSilence() {
        SpeechEndpointer e = new SpeechEndpointer(3000, 800, 8000);
        assertEquals(SpeechEndpointer.State.WAITING, feed(e, 100, 25));      // 0.5 s of room
        assertEquals(SpeechEndpointer.State.SPEAKING, feed(e, 3000, 30));    // 0.6 s of "yes"
        assertEquals(25, e.firstSpeechFrame());
        assertEquals(SpeechEndpointer.State.SPEAKING, feed(e, 100, 20));     // short pause
        assertEquals(SpeechEndpointer.State.DONE, feed(e, 100, 20));         // 0.8 s of quiet
    }

    @Test
    public void nobodyAnswers() {
        SpeechEndpointer e = new SpeechEndpointer(3000, 800, 8000);
        assertEquals(SpeechEndpointer.State.NO_SPEECH, feed(e, 120, 150));
    }

    @Test
    public void steadyCrowdNoiseIsNotAnAnswer() {
        // A loud room rises slowly; the floor follows it, so it never reads as speech.
        SpeechEndpointer e = new SpeechEndpointer(3000, 800, 8000);
        SpeechEndpointer.State s = null;

        for (int i = 0; i < 150; i++) s = e.feed(800 + i * 2, 20);

        assertEquals(SpeechEndpointer.State.NO_SPEECH, s);
    }

    @Test
    public void aClickIsNotSpeech() {
        SpeechEndpointer e = new SpeechEndpointer(3000, 800, 8000);
        feed(e, 100, 10);
        assertEquals(SpeechEndpointer.State.WAITING, feed(e, 5000, 2));     // 40 ms tap noise
        assertEquals(SpeechEndpointer.State.NO_SPEECH, feed(e, 100, 150));
    }

    @Test
    public void longTalkIsCutOff() {
        SpeechEndpointer e = new SpeechEndpointer(3000, 800, 2000);
        feed(e, 100, 10);
        assertEquals(SpeechEndpointer.State.DONE, feed(e, 3000, 101));
    }

    @Test
    public void wavHeader() {
        byte[] wav = GlassesMic.wav(new byte[]{1, 2, 3, 4}, 0, 4);
        assertEquals(48, wav.length);
        assertEquals('R', wav[0]);
        assertEquals(16000, (wav[24] & 0xff) | (wav[25] & 0xff) << 8);
        assertEquals(4, wav[40]);
    }
}
