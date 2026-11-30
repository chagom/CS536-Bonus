package com.goeum.bonusglass.partb.observation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

public class SightingMemoryTest {
    private static SightingMemory<String> wires() {
        return new SightingMemory<>(3, (a, b) -> {
            String[] x = a.split("-"), y = b.split("-");
            return SightingMemory.holesAdjacent(x[0], y[0]) &&
                    SightingMemory.holesAdjacent(x[1], y[1]);
        });
    }

    @Test
    public void framesWithoutTheBoardNeverForget() {
        SightingMemory<String> memory = new SightingMemory<>(3);
        memory.update("LED", true);

        for (int i = 0; i < 100; i++) assertEquals("LED", memory.update((String) null, false));
    }

    @Test
    public void forgetsAfterEnoughVisibleFramesWithoutThePart() {
        SightingMemory<String> memory = new SightingMemory<>(3);
        memory.update("LED", true);
        assertEquals("LED", memory.update((String) null, true));
        assertEquals("LED", memory.update((String) null, true));
        assertNull(memory.update((String) null, true));
    }

    @Test
    public void aNewSightingRestartsTheCount() {
        SightingMemory<String> memory = new SightingMemory<>(3);
        memory.update("LED", true);
        memory.update((String) null, true);
        memory.update((String) null, true);
        memory.update("LED", true);
        memory.update((String) null, true);

        assertEquals("LED", memory.update((String) null, true));
    }

    @Test
    public void aSinglePartTakesItsLatestPosition() {
        SightingMemory<String> memory = new SightingMemory<>(3);
        memory.update("B17-C17", true);
        assertEquals("B17-C17", memory.current());
        assertEquals("B18-C18", memory.update("B18-C18", true));
        assertEquals(1, memory.all().size());
    }

    @Test
    public void aWireShiftingByOneHoleStaysOneWire() {
        SightingMemory<String> memory = wires();
        memory.update(Collections.singletonList("E3-H15"), true);
        memory.update(Collections.singletonList("D3-H15"), true);
        assertEquals(Collections.singletonList("D3-H16"),
                memory.update(Collections.singletonList("D3-H16"), true));
    }

    @Test
    public void differentWiresAreKeptApartAndAHiddenOneIsKept() {
        SightingMemory<String> memory = wires();
        memory.update(Arrays.asList("E3-H15", "A20-A25"), true);
        assertEquals(Arrays.asList("E3-H15", "A20-A25"),
                memory.update(Collections.singletonList("E3-H15"), true));
    }

    @Test
    public void onlyTerminalHolesCanBeNeighbors() {
        assertTrue(SightingMemory.holesAdjacent("E3", "D4"));
        assertFalse(SightingMemory.holesAdjacent("E3", "E5"));
        assertFalse(SightingMemory.holesAdjacent("E3", "G3"));
        assertTrue(SightingMemory.holesAdjacent("RJ2:12", "RJ2:12"));
        assertFalse(SightingMemory.holesAdjacent("RJ2:12", "RJ2:13"));
    }

    @Test
    public void reportsTheMostCommonReading() {
        // A grid a column off for a frame moves every part with it.
        SightingMemory<String> memory = wires().byMostCommon(w -> w);

        for (String w : new String[]{"A23-B23", "A23-B23", "A24-B24", "A23-B23", "A22-B22"})
            memory.update(w, true);

        assertEquals("A23-B23", memory.current());
    }
}
