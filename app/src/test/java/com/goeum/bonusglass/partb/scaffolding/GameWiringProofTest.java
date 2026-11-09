package com.goeum.bonusglass.partb.scaffolding;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Set;

import org.junit.Test;

public class GameWiringProofTest {
    @Test public void nothingProvenYet() {
        assertTrue(GameWiringProof.provenNets(false, false).isEmpty());
    }

    @Test public void displayAloneLeavesGroundAndButtonsOpen() {
        Set<String> nets = GameWiringProof.provenNets(true, false);
        assertEquals(3, nets.size());
        assertFalse(nets.contains("dino_ground"));
    }

    @Test public void everythingWorkingProvesAllSix() {
        assertEquals(6, GameWiringProof.provenNets(true, true).size());
    }
}
