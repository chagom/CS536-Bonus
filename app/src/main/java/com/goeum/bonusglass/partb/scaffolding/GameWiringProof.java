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
}
