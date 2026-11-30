package com.goeum.bonusglass.partb.scaffolding;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class LevelGateTest {
    private static final double[] BOX = {13.2, 3.2, 17.8, 5.8};

    @Test
    public void noBoxAtLevelsZeroAndOne() {
        assertNull(LevelGate.aiBox(BOX, "notice", 0, true, true));
        assertNull(LevelGate.aiBox(BOX, "show_me", 1, true, true));
    }

    @Test
    public void levelTwoWidensToTheLadderMargin() {
        double[] wide = LevelGate.aiBox(BOX, "notice", 2, true, true);
        assertArrayEquals(new double[]{11, 1, 20, 8}, wide, 1e-9);
        assertEquals("widened", LevelGate.action(BOX, wide, true));
    }

    @Test
    public void aConfirmBoxWaitsForLevelThree() {
        assertNull(LevelGate.aiBox(BOX, "confirm", 2, true, true));
        assertEquals("blocked", LevelGate.action(BOX, null, true));
        assertSame(BOX, LevelGate.aiBox(BOX, "confirm", 3, true, true));
    }

    @Test
    public void levelsThreeAndFourKeepTheBox() {
        assertSame(BOX, LevelGate.aiBox(BOX, "notice", 3, true, true));
        assertEquals("shown",
                LevelGate.action(BOX, LevelGate.aiBox(BOX, "show_me", 4, true, true), true));
    }

    @Test
    public void directConditionShowsEverythingAndJumpsToTheFix() {
        assertFalse(LevelGate.enforced("direct"));
        assertTrue(LevelGate.enforced("progressive"));
        assertSame(BOX, LevelGate.aiBox(BOX, "confirm", 0, false, true));

        HintLadder ladder = new HintLadder();
        ladder.update("display stays dark", 0);
        assertEquals(4, ladder.askedForHelp(1, LevelGate.helpStep(false)));

        ladder.reset();
        ladder.update("display stays dark", 0);
        assertEquals(1, ladder.askedForHelp(1, LevelGate.helpStep(true)));
    }

    @Test
    public void aiBoxOffDrawsNothingAtAnyLevel() {
        for (int level = 0; level <= 4; level++) {
            assertNull(LevelGate.aiBox(BOX, "notice", level, true, false));
            assertNull(LevelGate.aiBox(BOX, "notice", level, false, false));
        }

        assertEquals("suppressed", LevelGate.action(BOX, null, false));
    }
}
