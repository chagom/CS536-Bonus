package com.goeum.bonusglass.partb.observation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.goeum.bonusglass.partb.board.BreadboardDefinition;
import com.goeum.bonusglass.partb.board.BreadboardLattice;
import com.goeum.bonusglass.partb.circuit.CircuitCatalog;
import com.goeum.bonusglass.partb.circuit.CircuitDefinition;
import com.goeum.bonusglass.partb.circuit.CircuitDefinition.ElectricalConstraint;

import org.junit.Test;

import java.util.List;

public class VisionObservationTest {
    private final CircuitDefinition circuit = CircuitCatalog.find("led-basic-mvp");
    private final BreadboardDefinition board = BreadboardLattice.definition(30);

    private static boolean has(List<ElectricalConstraint> list, String id) {
        for (ElectricalConstraint c : list) if (c.id.equals(id)) return true;

        return false;
    }

    @Test
    public void resistorAloneLeavesPowerMissingAndLedUnknown() {
        VisionObservation.Seen seen = new VisionObservation.Seen();
        seen.resistorHoles = new String[]{"I10", "G15"};
        VisionObservation.Outcome outcome = VisionObservation.evaluate(circuit, board, seen);
        assertTrue(has(outcome.evaluation.missing, "required_power"));
        assertTrue(has(outcome.evaluation.unknown, "required_led_drive"));
        assertTrue(has(outcome.evaluation.unknown, "required_ground"));
        assertEquals(0, outcome.evaluation.incorrect.size());
    }

    @Test
    public void supplyJumperToEitherResistorLeadCompletesPower() {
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

    @Test
    public void buttonCircuitAsSuggestedToTheUser() {
        // Button across the channel at E8/F8 and E10/F10, resistor I10-G15, yellow wire
        // C26-F15, LED A26-A27, supply on the J-side rails with jumpers to columns 8 and 27.
        CircuitDefinition button = CircuitCatalog.find("led-button");
        VisionObservation.Seen seen = new VisionObservation.Seen();
        seen.buttonSideA = new String[]{"E8", "F8"};
        seen.buttonSideB = new String[]{"E10", "F10"};
        seen.resistorHoles = new String[]{"I10", "G15"};
        seen.ledHoles = new String[]{"A27", "A26"};          // polarity not known to the camera
        seen.positiveRailHole = "RJ2:2";
        seen.groundRailHole = "RJ1:2";
        seen.jumpers.add(new String[]{"C26", "F15"});
        seen.jumpers.add(new String[]{"RJ2:5", "J8"});
        seen.jumpers.add(new String[]{"RJ1:28", "E27"});
        VisionObservation.Outcome outcome = VisionObservation.evaluate(button, board, seen);
        assertEquals(4, outcome.evaluation.satisfied.size());
        assertTrue(outcome.evaluation.complete);
    }

    @Test
    public void buttonAloneLeavesItsConnectionsMissing() {
        CircuitDefinition button = CircuitCatalog.find("led-button");
        VisionObservation.Seen seen = new VisionObservation.Seen();
        seen.buttonSideA = new String[]{"E8", "F8"};
        seen.buttonSideB = new String[]{"E10", "F10"};
        seen.resistorHoles = new String[]{"I10", "G15"};
        VisionObservation.Outcome outcome = VisionObservation.evaluate(button, board, seen);

        // Button side B shares column 10 (F-J) with the resistor lead in I10.
        assertTrue(has(outcome.evaluation.satisfied, "required_button_resistor"));
        assertTrue(has(outcome.evaluation.missing, "required_power"));
    }

    @Test
    public void wiringWithoutLedAndButtonHolesIsNeitherDoneNorWrong() {
        // The app leaves out the estimated LED and button holes, even with everything else seen.
        VisionObservation.Seen seen = new VisionObservation.Seen();
        seen.resistorHoles = new String[]{"I10", "G15"};
        seen.positiveRailHole = "RJ2:2";
        seen.groundRailHole = "RJ1:2";
        seen.jumpers.add(new String[]{"C26", "F15"});
        seen.jumpers.add(new String[]{"RJ2:5", "J8"});
        seen.jumpers.add(new String[]{"RJ1:28", "E27"});
        VisionObservation.Outcome outcome = VisionObservation.evaluate(
                CircuitCatalog.find("led-button"), board, seen);
        assertTrue(has(outcome.evaluation.unknown, "required_button_resistor"));
        assertEquals(0, outcome.evaluation.incorrect.size());
        assertEquals(false, outcome.evaluation.complete);
    }

    @Test
    public void onePartCannotStandInForSeveralOfTheSameType() {
        VisionObservation.Seen seen = new VisionObservation.Seen();
        seen.resistorHoles = new String[]{"I10", "G15"};
        seen.ledHoles = new String[]{"A26", "A27"};
        seen.buttonSideA = new String[]{"E8", "F8"};
        seen.buttonSideB = new String[]{"E10", "F10"};

        for (String id : new String[]{"arduino-dino-game", "arduino-ultrasonic-radar"}) {
            CircuitDefinition scenario = CircuitCatalog.find(id);
            VisionObservation.Outcome outcome = VisionObservation.evaluate(scenario, board, seen);

            assertEquals(id, 0, outcome.evaluation.satisfied.size());
            assertEquals(id, 0, outcome.evaluation.incorrect.size());
            assertEquals(id, scenario.referenceNets.size(), outcome.evaluation.unknown.size());
        }
    }

    @Test
    public void supplyWithoutJumperIsStillMissing() {
        VisionObservation.Seen seen = new VisionObservation.Seen();
        seen.resistorHoles = new String[]{"I10", "G15"};
        seen.positiveRailHole = "RJ2:3";
        seen.groundRailHole = "RJ1:3";

        VisionObservation.Outcome outcome = VisionObservation.evaluate(circuit, board, seen);
        assertTrue(has(outcome.evaluation.missing, "required_power"));
    }
}
