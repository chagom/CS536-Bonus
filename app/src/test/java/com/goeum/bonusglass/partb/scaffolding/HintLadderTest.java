package com.goeum.bonusglass.partb.scaffolding;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class HintLadderTest {
    private static final long STEP = HintLadder.STEP_MS;
    private static final long FIRST = HintLadder.FIRST_STEP_MS;

    @Test
    public void noProblemMeansNoHelp() {
        HintLadder ladder = new HintLadder();
        assertEquals(0, ladder.update(null, 0));
        assertEquals(0, ladder.update(null, 10 * STEP));
    }

    @Test
    public void climbsOneLevelPerStepWhileStuck() {
        HintLadder ladder = new HintLadder();

        assertEquals(0, ladder.update("screen_dark", 0));
        assertEquals(0, ladder.update("screen_dark", FIRST - 1));
        assertEquals(1, ladder.update("screen_dark", FIRST));
        assertEquals(2, ladder.update("screen_dark", FIRST + STEP + 5));
        assertEquals(4, ladder.update("screen_dark", 9 * STEP));
    }

    @Test
    public void aNewProblemStartsOver() {
        HintLadder ladder = new HintLadder();
        ladder.update("screen_dark", 0);
        ladder.update("screen_dark", 3 * STEP);
        assertEquals(0, ladder.update("missing:dino_jump", 3 * STEP + 1));
    }

    @Test
    public void fixingItStartsOver() {
        HintLadder ladder = new HintLadder();
        ladder.update("screen_dark", 0);
        ladder.update("screen_dark", 3 * STEP);
        assertEquals(0, ladder.update(null, 3 * STEP + 1));
        assertEquals(0, ladder.update("screen_dark", 3 * STEP + 2));
    }

    @Test
    public void askingClimbsAtOnceAndRestartsTheClock() {
        HintLadder ladder = new HintLadder();
        ladder.update("screen_dark", 0);

        assertEquals(1, ladder.askedForHelp(1000));
        assertEquals(2, ladder.askedForHelp(2000));

        assertEquals(2, ladder.update("screen_dark", 2000 + STEP - 1));
        assertEquals(3, ladder.update("screen_dark", 2000 + STEP));
    }

    @Test
    public void handsOnTheBoardPauseTheClimb() {
        HintLadder ladder = new HintLadder();
        ladder.update("screen_dark", 0);
        assertEquals(0, ladder.update("screen_dark", true, FIRST * 3));
        assertEquals(0,
                ladder.update("screen_dark", false, FIRST * 4 - 1));   // the try is being judged

        long judged = FIRST * 4 - 1 + HintLadder.SETTLE_MS;
        assertEquals(1,
                ladder.update("screen_dark", false, judged));          // one level, not four
        assertEquals(1, ladder.update("screen_dark", false, judged + STEP - 1));
        assertEquals(2, ladder.update("screen_dark", false, judged + STEP));
    }

    @Test
    public void workingPausesWithoutLosingEarlierTime() {
        HintLadder ladder = new HintLadder();
        ladder.update("screen_dark", 0);
        ladder.update("screen_dark", false, FIRST / 2);          // half a step stuck
        ladder.update("screen_dark", true, FIRST / 2 + 60_000);   // a minute of work: paused

        // Work on a reading that never settles is not judged, and the earlier time still counts.
        long s = HintLadder.SETTLE_MS;
        ladder.update("screen_dark", "screen_dark", false, false, FIRST / 2 + 60_001);
        ladder.update("screen_dark", "screen_dark", false, false,
                FIRST / 2 + 60_000 + s);   // judging: paused
        assertEquals(0,
                ladder.update("screen_dark", "screen_dark", false, false, FIRST + 60_000 + s - 1));
        assertEquals(1,
                ladder.update("screen_dark", "screen_dark", false, false, FIRST + 60_000 + s));
    }

    @Test
    public void demoTimingIsShorter() {
        HintLadder ladder = new HintLadder();
        ladder.setTiming(15_000, 10_000);
        ladder.update("screen_dark", 0);
        assertEquals(1, ladder.update("screen_dark", 15_000));
        assertEquals(4, ladder.update("screen_dark", 45_000));
    }

    @Test
    public void askingWithNothingWrongGivesNoLevel() {
        assertEquals(0, new HintLadder().askedForHelp(0));
    }

    private static final String MISSING = "missing connection power";
    private static final String WRONG = "wrong connection [power, button_resistor]";

    /** Hands on the board from start to away, then away until judged. */
    private static int tryOnce(HintLadder ladder, String target, String problem, long start,
                               long away) {
        ladder.update(ladder.target(), ladder.problem(), true, true, start);
        ladder.update(target, problem, false, true, away);
        return ladder.update(target, problem, false, true, away + HintLadder.SETTLE_MS);
    }

    @Test
    public void anotherErrorOnTheSameTargetKeepsTheLevel() {
        HintLadder ladder = new HintLadder();
        ladder.update("button", MISSING, false, true, 0);
        ladder.askedForHelp(1000);

        assertEquals(1, ladder.update("button,resistor", WRONG, false, true,
                2000));   // missing X became wrong X
        assertEquals(1,
                ladder.update("resistor", "wrong connection [led_drive]", false, true, 3000));

        assertEquals("resistor", ladder.target());
    }

    @Test
    public void aFailedAttemptClimbsOneLevel() {
        HintLadder ladder = new HintLadder();
        ladder.update("button", MISSING, false, true, 0);
        ladder.update("button", MISSING, true, true, 1000);

        assertEquals(0, ladder.update("button,resistor", WRONG, false, true, 4000));
        assertEquals(0, ladder.update("button,resistor", WRONG, false, true, 6999));
        assertEquals(1, ladder.update("button,resistor", WRONG, false, true, 7000));

        HintLadder.Attempt a = ladder.takeAttempt();
        assertEquals("failed", a.result);
        assertEquals(MISSING, a.before);
        assertEquals(WRONG, a.after);
        assertNull(ladder.takeAttempt());
        assertEquals(WRONG, ladder.problem());   // the spoken line follows the latest wording
    }

    @Test
    public void oneClimbPerHandsOffPeriod() {
        HintLadder ladder = new HintLadder();
        ladder.setTiming(600_000, 600_000);   // attempts only
        ladder.update("led", "wrong connection [ground]", false, true, 0);
        assertEquals(1, tryOnce(ladder, "led", "wrong connection [ground]", 1000, 4000));

        for (long t = 8000; t < 30_000; t += 250) {
            assertEquals(1, ladder.update("led", "wrong connection [ground]", false, true, t));
        }

        assertEquals(2, tryOnce(ladder, "led", "wrong connection [ground]", 31_000, 34_000));
        assertEquals(3, tryOnce(ladder, "led", "wrong connection [ground]", 38_000, 41_000));
    }

    @Test
    public void anUnsettledReadingIsNotJudged() {
        HintLadder ladder = new HintLadder();
        ladder.update("led", "wrong connection [ground]", false, true, 0);
        ladder.update("led", "wrong connection [ground]", true, true, 1000);

        assertEquals(0, ladder.update("led", "wrong connection [ground]", false, false, 9000));
        assertNull(ladder.takeAttempt());
        assertEquals(1, ladder.update("led", "wrong connection [ground]", false, true, 12_000));
    }

    @Test
    public void fixingTheTargetStartsOver() {
        HintLadder ladder = new HintLadder();
        ladder.update("led", "wrong connection [ground]", false, true, 0);
        assertEquals(1, tryOnce(ladder, "led", "wrong connection [ground]", 1000, 4000));
        ladder.update("led", "wrong connection [ground]", true, true, 10_000);
        assertEquals(0, ladder.update(null, null, false, true, 13_000));

        HintLadder.Attempt a = ladder.takeAttempt();
        assertEquals("fixed", a.result);
        assertEquals("led", a.target);
    }

    @Test
    public void turningToOtherPartsStartsOver() {
        HintLadder ladder = new HintLadder();
        ladder.update("led", "wrong connection [ground]", false, true, 0);

        assertEquals(1, tryOnce(ladder, "led", "wrong connection [ground]", 1000, 4000));
        ladder.update("led", "wrong connection [ground]", true, true, 10_000);

        assertEquals(0, ladder.update("button", MISSING, false, true, 13_000));
        assertEquals("other_target", ladder.takeAttempt().result);
    }

    @Test
    public void aProblemMadeWhileWorkingIsNoAttempt() {
        HintLadder ladder = new HintLadder();
        ladder.update(null, null, true, true, 0);
        ladder.update("led", "wrong connection [ground]", true, true, 1000);
        ladder.update("led", "wrong connection [ground]", false, true, 4000);

        assertEquals(0, ladder.update("led", "wrong connection [ground]", false, true, 8000));
        assertNull(ladder.takeAttempt());
    }

    @Test
    public void theClockWaitsWhileAnAttemptIsJudged() {
        HintLadder ladder = new HintLadder();
        ladder.setTiming(2_000, 2_000);

        ladder.update("led", "wrong connection [ground]", false, true, 0);
        ladder.update("led", "wrong connection [ground]", true, true, 1000);
        ladder.update("led", "wrong connection [ground]", false, true, 1001);

        assertEquals(0, ladder.update("led", "wrong connection [ground]", false, true,
                3001));   // time would say 1
        assertEquals(1, ladder.update("led", "wrong connection [ground]", false, true, 4001));
    }

    @Test
    public void timeStillClimbsForAnIdleLearner() {
        HintLadder ladder = new HintLadder();
        ladder.update("display", "display stays dark", false, true, 0);
        assertEquals(1, ladder.update("display", "display stays dark", false, true, FIRST));
        assertEquals(2, ladder.update("display", "display stays dark", false, true, FIRST + STEP));
        assertNull(ladder.takeAttempt());
    }

    @Test
    public void targetsMatchOnASharedPart() {
        assertEquals(true, HintLadder.sameTarget("button", "button,resistor"));
        assertEquals(false, HintLadder.sameTarget("led", "button,resistor"));
        assertEquals(false, HintLadder.sameTarget(null, "led"));
    }
}
