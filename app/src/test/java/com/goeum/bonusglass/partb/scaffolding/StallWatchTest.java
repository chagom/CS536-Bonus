package com.goeum.bonusglass.partb.scaffolding;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class StallWatchTest {
    private static final long STALL = StallWatch.STALL_MS;

    private final StallWatch watch = new StallWatch();

    @Test
    public void offersHelpAfterALongStill() {
        watch.update("a", false, true, 0);
        assertFalse(watch.update("a", false, true, STALL - 1));
        assertTrue(watch.update("a", false, true, STALL));
    }

    @Test
    public void waitCanBeShortened() {
        watch.setStallMs(30_000);
        watch.update("a", false, true, 0);
        assertTrue(watch.update("a", false, true, 30_000));
    }

    @Test
    public void offersOnlyOnce() {
        watch.update("a", false, true, 0);
        assertTrue(watch.update("a", false, true, STALL));
        assertFalse(watch.update("a", false, true, 3 * STALL));
    }

    @Test
    public void workOnTheBoardStartsOverAndReArms() {
        watch.update("a", false, true, 0);
        assertTrue(watch.update("a", false, true, STALL));
        watch.update("a", true, true, STALL + 1000);
        assertFalse(watch.update("a", false, true, 2 * STALL));
        assertTrue(watch.update("a", false, true, 2 * STALL + 1000));
    }

    @Test
    public void aChangedBoardCountsAsProgress() {
        watch.update("a", false, true, 0);
        watch.update("b", false, true, STALL - 1000);
        assertFalse(watch.update("b", false, true, STALL));
    }

    @Test
    public void notWatchingPausesWithoutLosingEarlierTime() {
        watch.update("a", false, true, 0);
        watch.update("a", false, true, 30_000);
        watch.update("a", false, false, 200_000);
        assertFalse(watch.update("a", false, true, 200_000 + STALL - 30_001));
        assertTrue(watch.update("a", false, true, 200_000 + STALL - 30_000));
    }
}
