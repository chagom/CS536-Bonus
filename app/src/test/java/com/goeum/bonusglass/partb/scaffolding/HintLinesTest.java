package com.goeum.bonusglass.partb.scaffolding;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class HintLinesTest {
    @Test public void levelTwoInvitesALookAtTheBox() {
        assertEquals("How about looking around here?", HintLines.spoken("display stays dark", 2, true));
    }

    @Test public void withoutABoxNothingPointsAtOne() {
        for (int level = 1; level <= 3; level++) {
            String line = HintLines.spoken("wrong connection x", level, false);
            assertTrue(line, !line.contains("box") && !line.contains("here?"));
        }
    }

    @Test public void onlyLevelsOneToThreeAreFixed() {
        assertNull(HintLines.spoken("display stays dark", 0, true));
        assertNull(HintLines.spoken("display stays dark", 4, true));
        assertNull(HintLines.spoken(null, 2, true));
    }

    @Test public void buttonProblemsHaveTheirOwnLines() {
        assertTrue(HintLines.spoken("button wires swapped, jump", 1, true).contains("other button"));
        assertTrue(HintLines.spoken("button wires swapped, jump", 3, true).contains("yellow box"));
    }

    @Test public void glassesNotesFit() {
        for (int level = 1; level <= 3; level++) {
            assertTrue(HintLines.glassesNote(level, true).length() < 40);
            assertTrue(HintLines.glassesNote(level, false).length() < 40);
        }
    }

    @org.junit.Test public void doubtsPowerTheAssistantOnlyCheckedByEye() {
        org.junit.Assert.assertNotNull(HintLines.powerRecheck("display stays dark", 1, true));
        org.junit.Assert.assertNull(HintLines.powerRecheck("display stays dark", 1, false));
        org.junit.Assert.assertNull(HintLines.powerRecheck("display stays dark", 2, true));
        org.junit.Assert.assertNull(HintLines.powerRecheck("button wires swapped, jump", 1, true));
    }
}
