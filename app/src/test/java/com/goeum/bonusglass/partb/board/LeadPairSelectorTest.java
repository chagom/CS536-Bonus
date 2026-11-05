package com.goeum.bonusglass.partb.board;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

public class LeadPairSelectorTest {
    // Values measured on the recorded frame (BreadboardLatticeTest fixture): the blue body
    // center sits at column 12.54, row position 8.65; the body is about 3.5 pitches long and
    // its color blob leans only slightly, though the leads run diagonally I10 -> G15.
    private static final double CENTER_COLUMN = 12.54, CENTER_ROW = 8.65, BODY_LENGTH = 3.5;

    private static Set<String> holes(LeadPairSelector.Pair pair) {
        return new HashSet<>(Arrays.asList(pair.holeA(), pair.holeB()));
    }

    @Test public void occupancyPicksTheDiagonalPair() {
        LeadPairSelector.Occupancy occupied = (row, column) ->
                (row == 6 && column == 15) || (row == 8 && column == 10) ? 1 : .05;   // G15, I10
        LeadPairSelector.Pair pair = LeadPairSelector.select(CENTER_COLUMN, CENTER_ROW,
                1, -.18, BODY_LENGTH, 30, occupied);
        assertNotNull(pair);
        assertEquals(new HashSet<>(Arrays.asList("G15", "I10")), holes(pair));
    }

    @Test public void occupancyAlsoFindsAStraightPair() {
        LeadPairSelector.Occupancy occupied = (row, column) ->
                row == 7 && (column == 10 || column == 15) ? 1 : .05;                 // H10, H15
        LeadPairSelector.Pair pair = LeadPairSelector.select(12.5, 9.0, 1, 0, BODY_LENGTH, 30, occupied);
        assertNotNull(pair);
        assertEquals(new HashSet<>(Arrays.asList("H10", "H15")), holes(pair));
    }

    @Test public void jumperEndIsNeverTakenAsALead() {
        // After the empty-board photo, a jumper end in F15 also looks "changed".
        LeadPairSelector.Occupancy occupied = (row, column) ->
                (row == 5 && column == 15) || (row == 9 && column == 10) ? .9      // F15, J10
                        : (row == 6 && column == 15) || (row == 8 && column == 10) ? .6 : .05;
        LeadPairSelector.Pair pair = LeadPairSelector.select(CENTER_COLUMN, CENTER_ROW, 1, -.4,
                BODY_LENGTH, 30, occupied, new HashSet<>(Arrays.asList("F15", "C26")));
        assertNotNull(pair);
        assertTrue(!holes(pair).contains("F15"));
    }

    @Test public void withoutBaselineTheClosestSymmetricPairIsChosen() {
        LeadPairSelector.Pair pair = LeadPairSelector.select(12.5, 9.0, 1, 0, BODY_LENGTH, 30, null);
        assertNotNull(pair);
        assertEquals(new HashSet<>(Arrays.asList("H10", "H15")), holes(pair));
    }
}
