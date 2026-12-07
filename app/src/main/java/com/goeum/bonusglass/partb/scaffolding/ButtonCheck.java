package com.goeum.bonusglass.partb.scaffolding;

/** Asks for each button in turn and checks the pin the Arduino felt. */
public final class ButtonCheck {
    public static final String JUMP_PROMPT = "Press the jump button.";
    public static final String CROUCH_PROMPT = "Now press the crouch button.";
    public static final String DONE_LINE = "Both buttons work.";

    private enum Step {NOT_STARTED, JUMP, CROUCH, DONE}

    // Asked and nothing reached the Arduino this long: the button's wire is likely out.
    static final long SILENT_MS = 3_000;

    private Step step = Step.NOT_STARTED;
    private boolean wrongPin, playedJump, playedCrouch;
    private boolean jumpFelt, crouchFelt;   // that button's press reached its own pin
    private long askedMs;

    public synchronized void reset() {
        step = Step.NOT_STARTED;
        wrongPin = playedJump = playedCrouch = jumpFelt = crouchFelt = false;
    }

    /** @return the first request to speak */
    public synchronized String start() {
        step = Step.JUMP;
        wrongPin = false;
        askedMs = System.currentTimeMillis();
        return JUMP_PROMPT;
    }

    /** @return the next line to speak, or null */
    public synchronized String onPress(String pin) {
        if (step != Step.JUMP && step != Step.CROUCH) return null;

        String expected = step == Step.JUMP ? "pin2" : "pin12";

        // Jump again while asked for crouch: jump already works, it says nothing new.
        if (step == Step.CROUCH && "pin2".equals(pin)) {
            jumpFelt = true;
            return null;
        }

        if (!expected.equals(pin)) {
            wrongPin = true;
            return null;
        }

        wrongPin = false;

        if (step == Step.JUMP) {
            jumpFelt = true;
            step = Step.CROUCH;
            askedMs = System.currentTimeMillis();
            return CROUCH_PROMPT;
        }

        crouchFelt = true;
        step = Step.DONE;
        return DONE_LINE;
    }

    /**
     * A press while the game is already being played (hands on the board, so never asked).
     * Both pins felt means both buttons work. @return the line to speak once, or null
     */
    public synchronized String onPlayPress(String pin) {
        if (step == Step.DONE) return null;

        playedJump |= "pin2".equals(pin);
        playedCrouch |= "pin12".equals(pin);
        jumpFelt |= playedJump;
        crouchFelt |= playedCrouch;

        if (!playedJump || !playedCrouch) return null;

        step = Step.DONE;
        wrongPin = false;
        return DONE_LINE;
    }

    /** @return a problem name for HintLadder, or null */
    public synchronized String problem() {
        if (step != Step.JUMP && step != Step.CROUCH) return null;

        String button = step == Step.JUMP ? "jump" : "crouch";

        if (wrongPin) return "button wires swapped, " + button;

        // A short wait is the learner reaching for it; a long one, a press that never arrived.
        return System.currentTimeMillis() - askedMs > SILENT_MS
                ? "no signal from the " + button + " button on pin "
                + (step == Step.JUMP ? "2" : "12") : null;
    }

    /** False again after a reset: the check has to be asked for anew. */
    public synchronized boolean asked() {
        return step != Step.NOT_STARTED;
    }

    public synchronized boolean done() {
        return step == Step.DONE;
    }

    /** Each button on its own: the connection graph marks it before the other one works. */
    public synchronized boolean jumpWorks() {
        return jumpFelt || done();
    }

    public synchronized boolean crouchWorks() {
        return crouchFelt || done();
    }
}
