package com.goeum.bonusglass.partb.scaffolding;

import java.util.HashSet;
import java.util.Set;

/** Game connections proven by the Arduino or by a lit screen. */
public final class GameWiringProof {
    private GameWiringProof() {
    }

    public static final String SCREEN_DONE = "DONE (screen on)";

    /** A lit SSD1306 proves power, SDA and SCL. Ground is shared with the buttons, so not it. */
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
     * Arduino proof, then the screen, then the assistant, then the camera.
     * @param camera "DONE", "NOT YET" or "UNKNOWN"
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
