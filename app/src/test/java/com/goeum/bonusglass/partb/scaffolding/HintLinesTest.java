package com.goeum.bonusglass.partb.scaffolding;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.junit.Assert;

public class HintLinesTest {
    @Test
    public void levelTwoInvitesALookAtTheBox() {
        assertEquals("How about looking around here?",
                HintLadder.spoken("display stays dark", 2, true));
    }

    @Test
    public void withoutABoxNothingPointsAtOne() {
        for (int level = 1; level <= 3; level++) {
            String line = HintLadder.spoken("wrong connection x", level, false);
            assertTrue(line, !line.contains("box") && !line.contains("here?"));
        }
    }

    @Test
    public void onlyLevelsOneToThreeAreFixed() {
        assertNull(HintLadder.spoken("display stays dark", 0, true));
        assertNull(HintLadder.spoken("display stays dark", 4, true));
        assertNull(HintLadder.spoken(null, 2, true));
    }

    @Test
    public void buttonProblemsHaveTheirOwnLines() {
        assertTrue(
                HintLadder.spoken("button wires swapped, jump", 1, true).contains("other button"));
        assertTrue(HintLadder.spoken("button wires swapped, jump", 3, true).contains("yellow box"));
    }

    @Test
    public void glassesNotesFit() {
        for (int level = 1; level <= 3; level++) {
            assertTrue(HintLadder.glassesNote(level, true).length() < 40);
            assertTrue(HintLadder.glassesNote(level, false).length() < 40);
        }
    }

    @Test
    public void doubtsPowerTheAssistantOnlyCheckedByEye() {
        Assert.assertNotNull(HintLadder.powerRecheck("display stays dark", 1, true));
        Assert.assertNull(HintLadder.powerRecheck("display stays dark", 1, false));
        Assert.assertNull(HintLadder.powerRecheck("display stays dark", 2, true));
        Assert.assertNull(HintLadder.powerRecheck("button wires swapped, jump", 1, true));
    }
}
