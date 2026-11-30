package com.goeum.bonusglass.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class QuestionCueTest {
    @Test
    public void findsTheQuestionAtTheEnd() {
        assertEquals("Could you turn the board a little?",
                QuestionCue.question(
                        "I can't see the 5V wire. Could you turn the board a little?"));
        assertEquals("Want a hint?", QuestionCue.question("Want a hint?"));
    }

    @Test
    public void statementsAreNotQuestions() {
        assertNull(QuestionCue.question("The display is lit now."));
        assertNull(QuestionCue.question("Is it lit? It is now."));
        assertNull(QuestionCue.glassesNote(null));
    }

    @Test
    public void glassesNoteIsShortAndMarked() {
        assertEquals("? Is it in E14 or E15?", QuestionCue.glassesNote("Is it in E14 or E15?"));
        String note = QuestionCue.glassesNote(
                "Could you turn the board a little so I can see where the red wire from 5V goes?");
        assertEquals(QuestionCue.GLASSES_MAX, note.length());
    }

    @Test
    public void phoneLineSaysAsks() {
        assertEquals("B·BOT asks · Want a hint?", QuestionCue.phoneLine("Want a hint?"));
        assertEquals("B·BOT · Done.", QuestionCue.phoneLine("Done."));
    }
}
