package com.goeum.bonusglass.partb.scaffolding;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ButtonCheckTest {
    private final ButtonCheck check = new ButtonCheck();

    @Test
    public void nothingToReportBeforeItStarts() {
        assertNull(check.problem());
        assertNull(check.onPress("pin2"));
    }

    @Test
    public void rightPinsInOrderFinish() {
        assertEquals(ButtonCheck.JUMP_PROMPT, check.start());
        assertEquals(ButtonCheck.CROUCH_PROMPT, check.onPress("pin2"));
        assertEquals(ButtonCheck.DONE_LINE, check.onPress("pin12"));
        assertTrue(check.done());
        assertNull(check.problem());
    }

    @Test
    public void notHavingPressedYetIsNoProblem() {
        check.start();
        assertNull(check.problem());
    }

    @Test
    public void otherPinIsSwappedAndDoesNotAdvance() {
        check.start();
        assertNull(check.onPress("pin12"));
        assertEquals("button wires swapped, jump", check.problem());
        assertFalse(check.done());
    }

    @Test
    public void rightPinAfterAMistakeMovesOn() {
        check.start();
        check.onPress("pin12");
        assertEquals(ButtonCheck.CROUCH_PROMPT, check.onPress("pin2"));
        assertNull(check.problem());
    }

    @Test
    public void resetStartsOver() {
        check.start();
        check.reset();
        assertNull(check.problem());
    }
}
