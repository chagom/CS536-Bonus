package com.goeum.bonusglass.partb.scaffolding;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Set;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;

public class GameWiringProofTest {
    @Test
    public void nothingProvenYet() {
        assertTrue(GameWiringProof.provenNets(false, false).isEmpty());
    }

    @Test
    public void displayAloneLeavesGroundAndButtonsOpen() {
        Set<String> nets = GameWiringProof.provenNets(true, false);
        assertEquals(3, nets.size());
        assertFalse(nets.contains("dino_ground"));
    }

    @Test
    public void everythingWorkingProvesAllSix() {
        assertEquals(6, GameWiringProof.provenNets(true, true).size());
    }

    @Test
    public void arduinoProofComesBeforeTheAssistantsEyes() {
        Set<String> proven = Set.of("dino_sda");
        Set<String> seen = Set.of("dino_sda", "dino_power");
        Set<String> wrong = Set.of("dino_scl");

        assertEquals("DONE",
                GameWiringProof.state("dino_sda", proven, Collections.emptySet(), seen,
                        wrong, "UNKNOWN"));
        assertEquals("SEEN BY AI",
                GameWiringProof.state("dino_power", proven, Collections.emptySet(), seen,
                        wrong, "UNKNOWN"));
        assertEquals("LOOKS WRONG (AI)",
                GameWiringProof.state("dino_scl", proven, Collections.emptySet(), seen,
                        wrong, "UNKNOWN"));
        assertEquals("UNKNOWN",
                GameWiringProof.state("dino_jump", proven, Collections.emptySet(), seen,
                        wrong, "UNKNOWN"));
    }

    @Test
    public void litScreenProvesDisplayWiresAndBeatsTheModel() {
        Set<String> screen = GameWiringProof.screenNets(true);
        assertEquals(new HashSet<>(
                Arrays.asList("dino_power", "dino_sda", "dino_scl")), screen);
        assertEquals(Collections.emptySet(), GameWiringProof.screenNets(false));

        Set<String> none = Collections.emptySet();
        Set<String> wrong = Collections.singleton("dino_sda");

        assertEquals(GameWiringProof.SCREEN_DONE,
                GameWiringProof.state("dino_sda", none, screen, none, wrong, "UNKNOWN"));
        assertEquals("DONE",
                GameWiringProof.state("dino_sda", screen, screen, none, wrong, "UNKNOWN"));
        assertEquals("UNKNOWN",
                GameWiringProof.state("dino_ground", none, screen, none, none, "UNKNOWN"));
    }
}
