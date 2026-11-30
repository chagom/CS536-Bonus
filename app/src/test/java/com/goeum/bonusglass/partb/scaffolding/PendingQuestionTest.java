package com.goeum.bonusglass.partb.scaffolding;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class PendingQuestionTest {
    private static final String CONFIRM = "Is this wire in E14 or E15?";

    @Test
    public void theNextWordsAnswerARecentQuestion() {
        PendingQuestion p = new PendingQuestion();
        p.asked(CONFIRM, 0);
        assertEquals(CONFIRM, p.answers("E14", 5_000));
    }

    @Test
    public void anAnswerUsesTheQuestionUp() {
        PendingQuestion p = new PendingQuestion();
        p.asked(CONFIRM, 0);
        p.answers("E14", 1_000);
        assertNull(p.answers("why is the screen dark", 2_000));
    }

    @Test
    public void withoutAQuestionWordsAskForHelp() {
        PendingQuestion p = new PendingQuestion();
        assertNull(p.answers("E14", 0));
        p.asked(null, 0);   // the bot's last line was a statement
        assertNull(p.answers("E14", 1_000));
    }

    @Test
    public void anOldQuestionIsNotAnswered() {
        PendingQuestion p = new PendingQuestion();
        p.asked(CONFIRM, 0);
        assertNull(p.answers("E14", PendingQuestion.WINDOW_MS + 1));
    }

    @Test
    public void askingBackOrForHelpStillCounts() {
        PendingQuestion p = new PendingQuestion();
        p.asked("What does the circuit still need?", 0);
        assertNull(p.answers("which wire is missing", 1_000));

        p.asked("What does the circuit still need?", 0);
        assertNull(p.answers("I don't know", 1_000));

        p.asked("What does the circuit still need?", 0);
        assertEquals("What does the circuit still need?", p.answers("a ground wire", 1_000));
    }

    @Test
    public void yesToAnOfferOfHelpIsARequest() {
        PendingQuestion p = new PendingQuestion();
        p.asked("Want a hint?", 0);
        assertNull(p.answers("Yes please", 1_000));

        p.asked("Want a hint?", 0);
        assertEquals("Want a hint?", p.answers("no, I've got it", 1_000));

        p.asked("Does the red wire from 5V go into the + rail?", 0);
        assertEquals("Does the red wire from 5V go into the + rail?", p.answers("yes", 1_000));
    }

    @Test
    public void theLevelTwoInvitationIsNotAQuestion() {
        PendingQuestion p = new PendingQuestion();

        for (boolean box : new boolean[]{true, false}) {
            p.asked(HintLadder.spoken("missing connection power", 2, box), 0);
            assertFalse(p.pending());
            assertNull(p.answers("ok", 1_000));
        }
    }

    /** Answering the bot keeps the ladder where it is; only a request climbs it. */
    @Test
    public void onlyARequestRaisesTheLevel() {
        HintLadder ladder = new HintLadder();
        PendingQuestion p = new PendingQuestion();

        ladder.update("display stays dark", 0);
        assertEquals(1, ladder.update("display stays dark", HintLadder.FIRST_STEP_MS));
        p.asked("Is this wire in E14 or E15?", HintLadder.FIRST_STEP_MS);

        long now = HintLadder.FIRST_STEP_MS + 3_000;

        if (p.answers("E14", now) == null) ladder.askedForHelp(now);

        assertEquals(1, ladder.level());

        if (p.answers("what should I check", now + 1_000) == null) ladder.askedForHelp(now + 1_000);

        assertEquals(2, ladder.level());
    }
}
