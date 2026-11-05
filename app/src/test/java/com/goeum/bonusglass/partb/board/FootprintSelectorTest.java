package com.goeum.bonusglass.partb.board;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;

public class FootprintSelectorTest {
    @Test public void smallButtonAcrossTheChannel() {
        // Body centered between columns 8 and 10, over the channel (between E=4 and F=7).
        FootprintSelector.Button button = FootprintSelector.button(9, 5.5, 2.4, 30,
                Collections.emptySet());
        assertNotNull(button);
        assertArrayEquals(new String[]{"E8", "F8"}, button.sideA);
        assertArrayEquals(new String[]{"E10", "F10"}, button.sideB);
    }

    @Test public void largeButtonUsesTheWiderFootprint() {
        FootprintSelector.Button button = FootprintSelector.button(9, 5.5, 4.7, 30,
                Collections.emptySet());
        assertNotNull(button);
        assertEquals(2, button.sideA.length);
        // 12 mm buttons span five holes one way and two the other.
        String[] all = {button.sideA[0], button.sideA[1], button.sideB[0], button.sideB[1]};
        int maxColumn = 0, minColumn = 99;
        for (String hole : all) {
            int column = Integer.parseInt(hole.substring(1));
            maxColumn = Math.max(maxColumn, column);
            minColumn = Math.min(minColumn, column);
        }
        assertEquals(true, maxColumn - minColumn == 2 || maxColumn - minColumn == 5);
    }

    @Test public void ledSitsOnTwoNeighbouringHoles() {
        FootprintSelector.Led led = FootprintSelector.led(26.5, 0, 30, Collections.emptySet());
        assertNotNull(led);
        assertEquals(new HashSet<>(Arrays.asList("A26", "A27")), new HashSet<>(Arrays.asList(led.holeA, led.holeB)));
    }

    @Test public void bentLedLegsFoundFromHoleChanges() {
        // Legs in A18 and C18 (two rows apart); the dome hides B18/B17 around its center.
        double[][] change = new double[10][31];
        change[0][18] = .9;   // A18
        change[2][18] = .8;   // C18
        change[1][17] = 1;    // under the dome
        FootprintSelector.Led led = FootprintSelector.ledFromChanges(17.4, 1.0, 30,
                Collections.emptySet(), change, 0.9);
        assertNotNull(led);
        assertEquals(new HashSet<>(Arrays.asList("A18", "C18")), new HashSet<>(Arrays.asList(led.holeA, led.holeB)));
    }

    @Test public void ledAvoidsHolesTakenByWires() {
        FootprintSelector.Led led = FootprintSelector.led(26.5, 0, 30,
                new HashSet<>(Collections.singletonList("A26")));
        assertNotNull(led);
        assertEquals(false, led.holeA.equals("A26") || led.holeB.equals("A26"));
    }
}
