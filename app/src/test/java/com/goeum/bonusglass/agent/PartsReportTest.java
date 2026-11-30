package com.goeum.bonusglass.agent;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Collections;

public class PartsReportTest {
    @Test
    public void approximatePositionsAreLabeled() {
        String report = PartsReport.describe(Collections.singletonList("yellow E3-H15"),
                new String[]{"G15", "E18"}, true, true, "+5V not seen, GND not seen");

        assertTrue(report.contains("yellow E3-H15 (end holes may be one hole off)"));
        assertTrue(report.contains("approximately G15 and E18 (may be one or two holes off)"));
        assertTrue(report.contains("LED: red body seen, leg holes unknown"));
        assertTrue(report.contains("push button: body seen, leg holes unknown"));
        assertTrue(report.contains("supply wires: +5V not seen"));
    }

    @Test
    public void notDetectedDoesNotClaimAbsent() {
        String report = PartsReport.describe(Collections.emptyList(), null, false, false, null);

        assertTrue(report.contains("jumper wires: none detected"));
        assertTrue(report.contains("resistor: not detected, it may still be there"));
        assertTrue(report.contains("LED: not detected, it may still be there"));
        assertTrue(report.contains("push button: not detected, it may still be there"));
        assertFalse(report.contains("off)"));
    }
}
