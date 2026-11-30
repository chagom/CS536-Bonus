package com.goeum.bonusglass.agent;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class ModelCallGateTest {
    private final ModelCallGate gate = new ModelCallGate();

    private void firstLook() {
        gate.noteState("a", 0);
        assertEquals("board_found", gate.admit("board_found", 0));
    }

    @Test
    public void unchangedBoardNeverCalls() {
        firstLook();
        assertNull(gate.admit("hands_off", 60_000));
        assertNull(gate.admit("periodic", 120_000));
    }

    @Test
    public void readingThatWobblesBackIsNoChange() {
        firstLook();
        gate.noteState("b", 30_000);
        gate.noteState("a", 30_250);
        assertNull(gate.admit("hands_off", 40_000));
    }

    @Test
    public void changeMustHoldStill() {
        firstLook();
        gate.noteState("b", 30_000);
        assertNull(gate.admit("hands_off", 32_999));
        assertEquals("hands_off", gate.admit("hands_off", 33_000));
    }

    @Test
    public void callsKeepTheirDistance() {
        firstLook();
        gate.noteState("b", 5_000);
        assertNull(gate.admit("hands_off", 19_999));
        assertEquals("periodic", gate.admit("periodic", 20_000));
    }

    @Test
    public void aQuestionRestartsTheDistance() {
        firstLook();
        gate.noteState("b", 30_000);
        gate.noteQuestion(35_000);
        assertNull(gate.admit("hands_off", 54_999));
        assertEquals("hands_off", gate.admit("hands_off", 55_000));
    }

    @Test
    public void heldBackScreenEventKeepsItsName() {
        firstLook();
        gate.noteState("dark", 5_000);
        assertNull(gate.admit("screen_dark", 5_000));
        assertEquals("screen_dark", gate.admit("periodic", 20_000));
    }

    @Test
    public void heldBackLedEventKeepsItsName() {
        firstLook();
        gate.noteState("lit", 5_000);
        assertNull(gate.admit("led_lit", 5_000));
        assertEquals("led_lit", gate.admit("periodic", 20_000));
    }

    @Test
    public void screenEventIsForgottenWhenTheBoardGoesBack() {
        firstLook();
        gate.noteState("dark", 5_000);
        assertNull(gate.admit("screen_dark", 5_000));

        gate.noteState("a", 6_000);
        assertNull(gate.admit("periodic", 25_000));
        gate.noteState("c", 30_000);
        assertEquals("periodic", gate.admit("periodic", 33_000));
    }

    @Test
    public void lastHintLevelIsNotHeldBack() {
        firstLook();
        assertEquals("hint_level", gate.admit("hint_level", 1_000));
    }

    @Test
    public void eventsOffNeverCallsTheModel() {
        gate.setEvents(false);
        gate.noteState("a", 0);
        assertNull(gate.admit("board_found", 0));
        assertNull(gate.admit(ModelCallGate.HINT_LEVEL, 60_000));

        gate.noteState("b", 70_000);
        assertNull(gate.admit("hands_off", 90_000));
    }
}
