package com.goeum.bonusglass.partb;

import static org.junit.Assert.assertEquals;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.Test;

public class DetectedPartsListTest {
    private static List<String> wires(int count) {
        List<String> wires = new ArrayList<>();
        for (int i = 1; i <= count; i++) wires.add("w" + i);
        return wires;
    }

    @Test public void nothingDetectedIsEmpty() {
        assertEquals("", DetectedPartsList.text(Collections.emptyList(), Collections.emptyList()));
    }

    @Test public void glassesShowACount() {
        assertEquals("LED\nWires: 3", DetectedPartsList.glassesText(Arrays.asList("LED"), 3));
        assertEquals("LED", DetectedPartsList.glassesText(Arrays.asList("LED"), 0));
    }

    @Test public void partsThenWires() {
        assertEquals("LED\nw1", DetectedPartsList.text(Arrays.asList("LED"), wires(1)));
    }

    @Test public void exactlyFullNeedsNoSummary() {
        assertEquals(DetectedPartsList.MAX_LINES,
                DetectedPartsList.text(Arrays.asList("LED"), wires(6)).split("\n").length);
    }

    @Test public void tooManyKeepsTheNewestWires() {
        assertEquals("LED\nw6\nw7\nw8\nw9\nw10\n+5 more wires",
                DetectedPartsList.text(Arrays.asList("LED"), wires(10)));
    }
}
