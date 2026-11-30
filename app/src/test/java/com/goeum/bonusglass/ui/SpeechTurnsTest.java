package com.goeum.bonusglass.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class SpeechTurnsTest {
    private final SpeechTurns turns = new SpeechTurns();
    private final SpeechTurns.Line remark = new SpeechTurns.Line("r", "remark", false);
    private final SpeechTurns.Line answer = new SpeechTurns.Line("a", "answer", true);

    @Test
    public void nothingPlaysWhileListening() {
        turns.startListening(0);
        assertFalse(turns.offer(remark, 100));
        assertFalse(turns.offer(answer, 200));
    }

    @Test
    public void askingDropsWhatWaited() {
        turns.startListening(0);
        turns.offer(remark, 100);
        assertNull(turns.stopListening(true));
    }

    @Test
    public void notAskingPlaysWhatWaited() {
        turns.startListening(0);
        turns.offer(remark, 100);
        assertEquals(remark, turns.stopListening(false));
    }

    @Test
    public void remarkWaitsForAnAnswerToEnd() {
        assertTrue(turns.offer(answer, 0));
        assertFalse(turns.offer(remark, 100));
        assertEquals(remark, turns.finished("a", 200));
    }

    @Test
    public void remarkWaitsForARemarkAndOrderIsKept() {
        SpeechTurns.Line second = new SpeechTurns.Line("s", "second", false);
        SpeechTurns.Line third = new SpeechTurns.Line("t", "third", false);

        assertTrue(turns.offer(remark, 0));
        assertFalse(turns.offer(second, 100));
        assertFalse(turns.offer(third, 200));

        SpeechTurns.Line next = turns.finished("r", 300);
        assertEquals(second, next);
        assertTrue(turns.offer(next, 300));
        assertEquals(third, turns.finished("s", 400));
    }

    @Test
    public void anAnswerDoesNotWait() {
        assertTrue(turns.offer(remark, 0));
        assertTrue(turns.offer(answer, 100));
    }

    @Test
    public void waitingLineIsDroppedOnceTheQueueIsFull() {
        turns.offer(remark, 0);

        for (int i = 0; i < SpeechTurns.MAX_WAITING + 1; i++) {
            turns.offer(new SpeechTurns.Line("n" + i, "n", false), 100);
        }

        assertEquals("n1", turns.finished("r", 200).id);
    }

    @Test
    public void newAnswerReplacesAnAnswer() {
        assertTrue(turns.offer(answer, 0));
        assertTrue(turns.offer(new SpeechTurns.Line("b", "newer", true), 100));
    }

    @Test
    public void startingToListenStopsWaitingForTheAnswer() {
        turns.offer(answer, 0);
        turns.startListening(100);
        assertNull(turns.finished("a", 200));
    }

    @Test
    public void waitsEndOnTheirOwn() {
        turns.startListening(0);
        assertTrue(turns.offer(remark, SpeechTurns.LISTEN_LIMIT_MS));
        turns.stopListening(true);
        assertTrue(turns.offer(answer, 100_000));
        assertTrue(turns.offer(remark, 100_000 + SpeechTurns.PLAYING_LIMIT_MS));
    }
}
