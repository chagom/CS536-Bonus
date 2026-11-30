package com.goeum.bonusglass.partb.board;

import com.goeum.bonusglass.partb.board.BreadboardDefinition.HoleId;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Scanner;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.Assert;

public class BreadboardLatticeTest {
    @Test
    public void supplyLeadsTakeTheLineOfTheirPolarity() {
        Assert.assertEquals("RJ1:2", BreadboardLattice.supplyRailHole("RJ2:2", true));
        Assert.assertEquals("RJ2:3", BreadboardLattice.supplyRailHole("RJ1:3", false));
        Assert.assertEquals("RA2:9", BreadboardLattice.supplyRailHole("RA1:9", true));
        Assert.assertEquals("RA1:9", BreadboardLattice.supplyRailHole("RA2:9", false));
    }

    /** Recorded X3 Pro frame; the user confirmed the resistor leads sit in G15 and I10. */
    private static final String FIXTURE = "/lattice/resistor_g15_i10.json";

    @Test
    public void recordedFrameNamesTheConfirmedResistorHoles() throws Exception {
        String json = read(FIXTURE);
        float[] holes = floats(json, "holes");
        float[] corners = floats(json, "boardCorners");
        float[] body = floats(json, "bodyCenter");

        // This board stood upside down for the wearer (row A far, column 1 on the right).
        BreadboardLattice lattice = BreadboardLattice.fit(holes, corners, 30, 90, true);
        assertNotNull("lattice should fit the recorded frame", lattice);

        float[] g15 = lattice.framePoint("G15"), i10 = lattice.framePoint("I10");
        float[] midpoint = {(g15[0] + i10[0]) / 2, (g15[1] + i10[1]) / 2};
        double offset = lattice.pitchDistance(midpoint, body);
        double[] at = lattice.latticePoint(body[0], body[1]);

        assertTrue("G15-I10 midpoint should sit on the resistor body, was " + offset
                + " pitches; body at column " + at[0] + ", row position " + at[1]
                + " (" + lattice.nearestHole(body[0], body[1]) + ")", offset < .5);
    }

    @Test
    public void nearestHoleRoundTrips() throws Exception {
        String json = read(FIXTURE);
        BreadboardLattice lattice = BreadboardLattice.fit(floats(json, "holes"),
                floats(json, "boardCorners"), 30, 90, true);

        assertNotNull(lattice);

        for (String hole : new String[]{"A1", "E30", "F1", "J30", "G15", "I10"}) {
            float[] p = lattice.framePoint(hole);
            assertEquals(hole, lattice.nearestHole(p[0], p[1]));
        }
    }

    @Test
    public void turningTheBoardAroundSwapsTheNames() throws Exception {
        String json = read(FIXTURE);
        float[] holes = floats(json, "holes"), corners = floats(json, "boardCorners");
        BreadboardLattice normal = BreadboardLattice.fit(holes, corners, 30, 90, false);
        BreadboardLattice turned = BreadboardLattice.fit(holes, corners, 30, 90, true);
        float[] a1 = normal.framePoint("A1"), j30 = turned.framePoint("J30");

        assertEquals(a1[0], j30[0], 1e-3);
        assertEquals(a1[1], j30[1], 1e-3);
    }

    @Test
    public void railHolesRoundTrip() throws Exception {
        String json = read(FIXTURE);
        BreadboardLattice lattice = BreadboardLattice.fit(floats(json, "holes"),
                floats(json, "boardCorners"), 30, 90, true);

        assertNotNull(lattice);

        for (String rail : BreadboardLattice.RAIL_LINES) {
            float[] p = lattice.framePoint(12, BreadboardLattice.railPosition(rail));
            assertEquals(rail + ":12", lattice.nearestRailHole(p[0], p[1]));
        }
    }

    @Test
    public void boardDefinitionJoinsColumnsAndRails() {
        BreadboardDefinition board = BreadboardLattice.definition(30);

        assertEquals(board.conductiveGroupOf(HoleId.of("A7")),
                board.conductiveGroupOf(HoleId.of("E7")));
        assertEquals(board.conductiveGroupOf(HoleId.of("F7")),
                board.conductiveGroupOf(HoleId.of("J7")));
        assertTrue(!board.conductiveGroupOf(HoleId.of("E7")).equals(
                board.conductiveGroupOf(HoleId.of("F7"))));
        assertTrue(!board.conductiveGroupOf(HoleId.of("A7")).equals(
                board.conductiveGroupOf(HoleId.of("A8"))));
        assertEquals(board.conductiveGroupOf(HoleId.of("RJ2:1")),
                board.conductiveGroupOf(HoleId.of("RJ2:30")));

        assertEquals(30 * 14, board.holes().size());
    }

    /** Board lying flat, seen at an angle (strong perspective); parts confirmed by the user. */
    @Test
    public void flatBoardAtAnAnglePlacesTheParts() throws Exception {
        String json = read("/lattice/flat_board_parts.json");
        BreadboardLattice lattice = BreadboardLattice.fit(floats(json, "holes"),
                floats(json, "boardCorners"), 30, 90, true);

        assertNotNull(
                "lattice should fit a board seen in perspective: " + BreadboardLattice.lastFailure,
                lattice);

        // The button was marked on its top, which looks half a row off; hence the tolerance.
        assertNear(lattice, floats(json, "buttonCenter"), floats(json, "buttonExpected"), .8,
                "button");
        assertNear(lattice, floats(json, "resistorCenter"), floats(json, "resistorExpected"), .9,
                "resistor");
    }

    private static void assertNear(BreadboardLattice lattice, float[] point, float[] expected,
                                   double tolerance, String what) {
        double[] at = lattice.latticePoint(point[0], point[1]);
        double error = Math.hypot(at[0] - expected[0], at[1] - expected[1]);

        assertTrue(what + " center at column " + at[0] + ", row position " + at[1]
                + " (expected " + expected[0] + ", " + expected[1] + ")", error < tolerance);
    }

    private static String read(String resource) throws Exception {
        try (InputStream in = BreadboardLatticeTest.class.getResourceAsStream(resource);
             Scanner scanner = new Scanner(in, StandardCharsets.UTF_8.name())) {
            return scanner.useDelimiter("\\A").next();
        }
    }

    private static float[] floats(String json, String key) {
        Matcher m = Pattern.compile("\"" + key + "\"\\s*:\\s*\\[([^\\]]*)\\]").matcher(json);

        if (!m.find()) throw new IllegalArgumentException("missing " + key);

        String[] parts = m.group(1).split(",");
        float[] values = new float[parts.length];

        for (int i = 0; i < parts.length; i++) values[i] = Float.parseFloat(parts[i].trim());

        return values;
    }

    @Test
    public void runBridgesColumnsHiddenUnderAPart() {
        int[] counts = new int[30];

        for (int c = 0; c < 30; c++)
            counts[c] = c >= 11 && c <= 18 ? 0 : 6;   // an OLED over 8 columns

        int[] strict = BreadboardLattice.longestRun(counts, 1);
        assertEquals(11, strict[1] - strict[0] + 1);   // only one side of the part
        int[] bridged = BreadboardLattice.longestRun(counts, 9);
        assertEquals(0, bridged[0]);
        assertEquals(29, bridged[1]);
    }
}
