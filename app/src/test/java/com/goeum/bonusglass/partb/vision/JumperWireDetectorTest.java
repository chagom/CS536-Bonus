package com.goeum.bonusglass.partb.vision;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class JumperWireDetectorTest {
    private static JumperWireDetector.Jumper wire(String a, String b, String color) {
        return new JumperWireDetector.Jumper(a, b, new float[4], color);
    }

    @Test
    public void wobblingEndsAreOneWire() {
        // Seen on x3pro-runner-05: one black jumper read as J14-RJ1:11, then J15-RJ2:10.
        assertTrue(JumperWireDetector.sameWire(wire("J14", "RJ1:11", "black"), wire("J15", "RJ2:10", "black")));
        assertTrue(JumperWireDetector.sameWire(wire("J14", "RJ1:11", "black"), wire("RJ1:12", "I14", "black")));
    }

    @Test
    public void differentWiresStayApart() {
        assertFalse(JumperWireDetector.sameWire(wire("J14", "RJ1:11", "black"), wire("J14", "RJ1:11", "red")));
        assertFalse(JumperWireDetector.sameWire(wire("J14", "RJ1:11", "black"), wire("J17", "RJ1:11", "black")));
        assertFalse(JumperWireDetector.sameWire(wire("J14", "RJ1:11", "black"), wire("J14", "RA1:11", "black")));
        assertFalse(JumperWireDetector.sameWire(wire("J14", "RJ1:11", "black"), wire("J14", "I11", "black")));
    }
}
