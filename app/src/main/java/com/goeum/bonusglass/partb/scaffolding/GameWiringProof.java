package com.goeum.bonusglass.partb.scaffolding;

import java.util.HashSet;
import java.util.Set;

/**
 * Which game circuit connections the Arduino itself has shown to work. These wires leave the
 * board, so the camera cannot confirm them; a display that answers and buttons that arrive on
 * the right pins can.
 */
public final class GameWiringProof {
    private GameWiringProof() { }

    /** Shown for a connection the lit display proves; it counts as done. */
    public static final String SCREEN_DONE = "DONE (screen on)";

    /**
     * An SSD1306 only lights once the Arduino has set it up over I2C, so a lit display seen by
     * the camera proves its power, SDA and SCL wires without an Arduino report. Its ground is
     * shared with the buttons, so it stays with the Arduino's button check.
     */
    public static Set<String> screenNets(boolean screenLit) {
        Set<String> nets = new HashSet<>();
        if (screenLit) {
            nets.add("dino_power");
            nets.add("dino_sda");
            nets.add("dino_scl");
        }
        return nets;
    }

    public static Set<String> provenNets(boolean displayAnswers, boolean buttonsPass) {
        Set<String> nets = new HashSet<>();
        if (displayAnswers) {
            nets.add("dino_power");
            nets.add("dino_sda");
            nets.add("dino_scl");
        }
        if (buttonsPass) {
            nets.add("dino_jump");
            nets.add("dino_crouch");
        }
        // Ground is shared: it takes the display and both buttons working to show all of it.
        if (displayAnswers && buttonsPass) nets.add("dino_ground");
        return nets;
    }

    /**
     * One connection's line in the Connections panel. The Arduino's electrical proof wins;
     * otherwise the assistant's judgment from the photo is shown as such, then the camera's.
     *
     * @param camera the camera pipeline's state, "DONE", "NOT YET" or "UNKNOWN"
     */
    public static String state(String netId, Set<String> proven, Set<String> screenProven,
                               Set<String> seenByAi, Set<String> wrongByAi, String camera) {
        if (proven.contains(netId)) return "DONE";
        if (screenProven.contains(netId)) return SCREEN_DONE;
        if (wrongByAi.contains(netId)) return "LOOKS WRONG (AI)";
        if (seenByAi.contains(netId)) return "SEEN BY AI";
        return camera;
    }
}
