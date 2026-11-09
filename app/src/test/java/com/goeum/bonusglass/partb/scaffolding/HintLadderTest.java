package com.goeum.bonusglass.partb.scaffolding;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class HintLadderTest {
    private static final long STEP = HintLadder.STEP_MS;
    private static final long FIRST = HintLadder.FIRST_STEP_MS;

    @Test public void noProblemMeansNoHelp() {
        HintLadder ladder = new HintLadder();
        assertEquals(0, ladder.update(null, 0));
        assertEquals(0, ladder.update(null, 10 * STEP));
    }

    @Test public void climbsOneLevelPerStepWhileStuck() {
        HintLadder ladder = new HintLadder();
        assertEquals(0, ladder.update("screen_dark", 0));
        assertEquals(0, ladder.update("screen_dark", FIRST - 1));
        assertEquals(1, ladder.update("screen_dark", FIRST));
        assertEquals(2, ladder.update("screen_dark", FIRST + STEP + 5));
        assertEquals(4, ladder.update("screen_dark", 9 * STEP));
    }

    @Test public void aNewProblemStartsOver() {
        HintLadder ladder = new HintLadder();
        ladder.update("screen_dark", 0);
        ladder.update("screen_dark", 3 * STEP);
        assertEquals(0, ladder.update("missing:dino_jump", 3 * STEP + 1));
    }

    @Test public void fixingItStartsOver() {
        HintLadder ladder = new HintLadder();
        ladder.update("screen_dark", 0);
        ladder.update("screen_dark", 3 * STEP);
        assertEquals(0, ladder.update(null, 3 * STEP + 1));
        assertEquals(0, ladder.update("screen_dark", 3 * STEP + 2));
    }

    @Test public void askingClimbsAtOnceAndRestartsTheClock() {
        HintLadder ladder = new HintLadder();
        ladder.update("screen_dark", 0);
        assertEquals(1, ladder.askedForHelp(1000));
        assertEquals(2, ladder.askedForHelp(2000));
        assertEquals(2, ladder.update("screen_dark", 2000 + STEP - 1));
        assertEquals(3, ladder.update("screen_dark", 2000 + STEP));
    }

    @Test public void handsOnTheBoardPauseTheClimb() {
        HintLadder ladder = new HintLadder();
        ladder.update("screen_dark", 0);
        assertEquals(0, ladder.update("screen_dark", true, FIRST * 3));
        assertEquals(0, ladder.update("screen_dark", false, FIRST * 4 - 1));
        assertEquals(1, ladder.update("screen_dark", false, FIRST * 4));
    }

    @Test public void workingPausesWithoutLosingEarlierTime() {
        HintLadder ladder = new HintLadder();
        ladder.update("screen_dark", 0);
        ladder.update("screen_dark", false, FIRST / 2);          // half a step stuck
        ladder.update("screen_dark", true, FIRST / 2 + 60_000);   // a minute of work: paused
        assertEquals(0, ladder.update("screen_dark", false, FIRST + 60_000 - 1));
        assertEquals(1, ladder.update("screen_dark", false, FIRST + 60_000));
    }

    @Test public void demoTimingIsShorter() {
        HintLadder ladder = new HintLadder();
        ladder.setTiming(15_000, 10_000);
        ladder.update("screen_dark", 0);
        assertEquals(1, ladder.update("screen_dark", 15_000));
        assertEquals(4, ladder.update("screen_dark", 45_000));
    }

    @Test public void askingWithNothingWrongGivesNoLevel() {
        assertEquals(0, new HintLadder().askedForHelp(0));
    }
}
