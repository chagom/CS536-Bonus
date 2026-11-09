package com.goeum.bonusglass.partb.scaffolding;

/**
 * Asks for each game button in turn and compares the pin the Arduino felt with the pin that
 * button should reach. Asking one at a time is what shows two swapped signal wires: pressing
 * both in any order would light up both pins either way.
 */
public final class ButtonCheck {
    public static final String JUMP_PROMPT = "Press the jump button.";
    public static final String CROUCH_PROMPT = "Now press the crouch button.";
    public static final String DONE_LINE = "Both buttons work.";

    private enum Step { NOT_STARTED, JUMP, CROUCH, DONE }

    private Step step = Step.NOT_STARTED;
    private boolean wrongPin;

    public synchronized void reset() {
        step = Step.NOT_STARTED;
        wrongPin = false;
    }

    /** @return the first request to speak */
    public synchronized String start() {
        step = Step.JUMP;
        wrongPin = false;
        return JUMP_PROMPT;
    }

    /** @return the next line to speak, or null when this press did not move the check on */
    public synchronized String onPress(String pin) {
        if (step != Step.JUMP && step != Step.CROUCH) return null;
        String expected = step == Step.JUMP ? "pin2" : "pin12";
        if (!expected.equals(pin)) {
            wrongPin = true;
            return null;
        }
        wrongPin = false;
        if (step == Step.JUMP) {
            step = Step.CROUCH;
            return CROUCH_PROMPT;
        }
        step = Step.DONE;
        return DONE_LINE;
    }

    /** @return a stable problem name for {@link HintLadder}, or null when nothing is wrong */
    public synchronized String problem() {
        if (step != Step.JUMP && step != Step.CROUCH) return null;
        // Not having pressed yet is not a problem: the learner may still be wiring.
        return wrongPin ? "button wires swapped, " + (step == Step.JUMP ? "jump" : "crouch") : null;
    }

    public synchronized boolean done() {
        return step == Step.DONE;
    }
}
