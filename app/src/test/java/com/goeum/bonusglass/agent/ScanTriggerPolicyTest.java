package com.goeum.bonusglass.agent;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class ScanTriggerPolicyTest {
    private static final float STILL = 1f;
    private static final float HANDS = 20f;

    private final ScanTriggerPolicy policy = new ScanTriggerPolicy();

    /** Samples every 250 ms in [start, end); returns the first trigger. */
    private String run(long startMs, long endMs, boolean tracked, float activity) {
        for (long t = startMs; t < endMs; t += 250) {
            String trigger = policy.onSample(tracked, activity, t);

            if (trigger != null) return trigger + "@" + t;
        }

        return null;
    }

    @Test
    public void boardFoundAfterSteadyTracking() {
        assertEquals("board_found@1000", run(0, 2000, true, STILL));
    }

    @Test
    public void briefFlickerDoesNotFireBoardFound() {
        assertNull(run(0, 750, true, STILL));
        assertNull(run(750, 1000, false, -1));
        assertNull(run(1000, 1750, true, STILL));
    }

    @Test
    public void handsOffAfterActivityThenQuiet() {
        run(0, 1250, true, STILL);                      // board_found at 1000
        assertNull(run(1250, 4000, true, HANDS));       // working on the board
        assertEquals("hands_off@5500", run(4000, 7000, true, STILL));
    }

    @Test
    public void shortOcclusionCountsAsHandActivity() {
        run(0, 1250, true, STILL);
        assertNull(run(1250, 2500, false, -1));         // hand covers the holes
        assertNull(
                run(2500, 3500, true, STILL));       // tracking resumes, not yet quiet long enough
        assertEquals("hands_off@4000", run(3500, 6000, true, STILL));
    }

    @Test
    public void reacquiredAfterLongLoss() {
        run(0, 1250, true, STILL);
        assertNull(run(1250, 5000, false, -1));
        assertEquals("board_reacquired@6000", run(5000, 8000, true, STILL));
    }

    @Test
    public void singleSpikeIsNotHands() {
        run(0, 1250, true, STILL);
        assertNull(policy.onSample(true, HANDS, 1250));
        assertNull(run(1500, 8000, true, STILL));
    }

    @Test
    public void singleDropoutIsNotHands() {
        run(0, 1250, true, STILL);
        assertNull(policy.onSample(false, -1, 1250));
        assertNull(run(1500, 8000, true, STILL));
    }

    @Test
    public void periodicWhileIdle() {
        run(0, 1250, true, STILL);                      // board_found at 1000
        assertEquals("periodic@9000", run(1250, 12000, true, STILL));
    }

    @Test
    public void noPeriodicWhileHandsAreBusy() {
        run(0, 1250, true, STILL);
        assertNull(run(1250, 15000, true, HANDS));
    }

    @Test
    public void agentScanRestartsPeriodicClock() {
        run(0, 1250, true, STILL);
        policy.noteScan(8000);
        assertEquals("periodic@16000", run(1250, 20000, true, STILL));
    }
}
