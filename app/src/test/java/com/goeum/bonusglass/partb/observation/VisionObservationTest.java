package com.goeum.bonusglass.partb.observation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.goeum.bonusglass.partb.board.BreadboardDefinition;
import com.goeum.bonusglass.partb.board.BreadboardLattice;
import com.goeum.bonusglass.partb.circuit.CircuitCatalog;
import com.goeum.bonusglass.partb.circuit.CircuitDefinition;
import com.goeum.bonusglass.partb.circuit.ElectricalConstraint;

import org.junit.Test;

public class VisionObservationTest {
    private final CircuitDefinition circuit = CircuitCatalog.find("led-basic-mvp");
    private final BreadboardDefinition board = BreadboardLattice.definition(30);

    private static boolean has(java.util.List<ElectricalConstraint> list, String id) {
        for (ElectricalConstraint c : list) if (c.id.equals(id)) return true;
        return false;
    }

    @Test public void resistorAloneLeavesPowerMissingAndLedUnknown() {
        VisionObservation.Seen seen = new VisionObservation.Seen();
        seen.resistorHoles = new String[]{"I10", "G15"};
        VisionObservation.Outcome outcome = VisionObservation.evaluate(circuit, board, seen);
        assertTrue(has(outcome.evaluation.missing, "required_power"));
        assertTrue(has(outcome.evaluation.unknown, "required_led_drive"));
        assertTrue(has(outcome.evaluation.unknown, "required_ground"));
        assertEquals(0, outcome.evaluation.incorrect.size());
    }

    @Test public void supplyJumperToEitherResistorLeadCompletesPower() {
        for (String target : new String[]{"J10", "F15"}) {      // same strips as I10 and G15
            VisionObservation.Seen seen = new VisionObservation.Seen();
            seen.resistorHoles = new String[]{"I10", "G15"};
            seen.positiveRailHole = "RJ2:3";
            seen.jumpers.add(new String[]{"RJ2:8", target});
            VisionObservation.Outcome outcome = VisionObservation.evaluate(circuit, board, seen);
            assertTrue("power should be satisfied via " + target,
                    has(outcome.evaluation.satisfied, "required_power"));
        }
    }

    @Test public void supplyWithoutJumperIsStillMissing() {
        VisionObservation.Seen seen = new VisionObservation.Seen();
        seen.resistorHoles = new String[]{"I10", "G15"};
        seen.positiveRailHole = "RJ2:3";
        seen.groundRailHole = "RJ1:3";
        VisionObservation.Outcome outcome = VisionObservation.evaluate(circuit, board, seen);
        assertTrue(has(outcome.evaluation.missing, "required_power"));
    }
}
