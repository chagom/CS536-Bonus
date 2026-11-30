package com.goeum.bonusglass.ui;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class AnswerFilterTest {
    @Test
    public void shortClearAnswersPass() {
        assertTrue(AnswerFilter.accept("Yes.", 0.9, false));
        assertTrue(AnswerFilter.accept("It is in E14.", 0.57, false));
        assertTrue(AnswerFilter.accept("No", -1, false));
    }

    @Test
    public void mumbleAndNothingFail() {
        assertFalse(AnswerFilter.accept("14.", 0.13, false));
        assertFalse(AnswerFilter.accept("", 0.9, true));
        assertFalse(AnswerFilter.accept(" . ", 0.9, true));
        assertFalse(AnswerFilter.accept(null, 0.9, true));
    }

    @Test
    public void longChatterIsNotAnAnswerUnlessTapped() {
        String chatter = "so we went over there and then he said the booth on the left has the "
                + "better coffee";
        assertFalse(AnswerFilter.accept(chatter, 0.85, false));
        assertTrue(AnswerFilter.accept(chatter, 0.85, true));
        assertFalse(AnswerFilter.accept(chatter, 0.2, true));
    }
}
