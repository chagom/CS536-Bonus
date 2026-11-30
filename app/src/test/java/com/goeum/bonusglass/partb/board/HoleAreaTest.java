package com.goeum.bonusglass.partb.board;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertNull;

import java.util.Arrays;
import java.util.Collections;

import org.junit.Test;

public class HoleAreaTest {
    @Test
    public void spansTheNamedHoles() {
        assertArrayEquals(new double[]{13.5, 2.5, 17.5, 4.5},
                HoleArea.box(Arrays.asList("E14", "D17"), .5), 1e-9);
    }

    @Test
    public void rowsAcrossTheChannelUseTheirRealPositions() {
        // F sits three pitches past E because of the center channel.
        assertArrayEquals(new double[]{10, 4, 10, 7}, HoleArea.box(Arrays.asList("e10", "F10"), 0),
                1e-9);
    }

    @Test
    public void offGridNamesAreSkipped() {
        assertNull(HoleArea.box(Arrays.asList("RA1:4", "pin2", "K3", "A99"), .8));
        assertNull(HoleArea.box(Collections.emptyList(), .8));
    }
}
