package com.goeum.bonusglass.partb.circuit;

import com.goeum.bonusglass.partb.observation.ObservedCircuitGraph;
import com.goeum.bonusglass.partb.circuit.CircuitDefinition.ElectricalConstraint;
import com.goeum.bonusglass.partb.circuit.CircuitDefinition.ReferenceNet;
import com.goeum.bonusglass.partb.circuit.ComponentDefinition.TerminalDefinition;
import com.goeum.bonusglass.partb.board.BreadboardDefinition;
import com.goeum.bonusglass.partb.evaluation.CircuitEvaluation;
import com.goeum.bonusglass.partb.evaluation.CircuitEvaluator;

import org.junit.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public final class CircuitCatalogTest {
    @Test
    public void setupMenuContainsExactlyThreeScenarios() {
        assertEquals(3, CircuitCatalog.all().size());
        assertEquals("led-button", CircuitCatalog.all().get(0).id);
        assertEquals("arduino-dino-game", CircuitCatalog.all().get(1).id);
        assertEquals("arduino-ultrasonic-radar", CircuitCatalog.all().get(2).id);
        assertNotNull(CircuitCatalog.find("led-basic-mvp"));
    }

    @Test
    public void dinoDefinitionHasSixSequenceIndependentConnections() {
        CircuitDefinition dino = CircuitCatalog.find("arduino-dino-game");
        assertNotNull(dino);
        assertEquals(6, dino.requiredConnectionCount);
        assertEquals(4, dino.components.size());

        assertAllTerminalsBelongToOneReferenceNet(dino);
        assertDefinitionCanCompleteInAnyPlacementOrder(dino);
    }

    @Test
    public void radarDefinitionHasTwelveSequenceIndependentConnections() {
        CircuitDefinition radar = CircuitCatalog.find("arduino-ultrasonic-radar");
        assertNotNull(radar);
        assertEquals(12, radar.requiredConnectionCount);
        assertEquals(9, radar.components.size());

        assertAllTerminalsBelongToOneReferenceNet(radar);
        assertDefinitionCanCompleteInAnyPlacementOrder(radar);
    }

    @Test
    public void dinoWithSwappedDisplayLinesIsWrong() {
        CircuitEvaluation result = evaluateWithSwap("arduino-dino-game",
                TerminalRef.of("dino_oled", "sda"), TerminalRef.of("dino_oled", "scl"));
        assertWrong(result, "required_dino_sda", "required_dino_scl");
    }

    @Test
    public void dinoWithSwappedButtonsIsWrong() {
        CircuitEvaluation result = evaluateWithSwap("arduino-dino-game",
                TerminalRef.of("jump_button", "signal"), TerminalRef.of("crouch_button", "signal"));
        assertWrong(result, "required_dino_jump", "required_dino_crouch");
    }

    @Test
    public void radarWithSwappedSensorPinsIsWrong() {
        CircuitEvaluation result = evaluateWithSwap("arduino-ultrasonic-radar",
                TerminalRef.of("ultrasonic", "trig"), TerminalRef.of("ultrasonic", "echo"));
        assertWrong(result, "required_radar_trig", "required_radar_echo");
    }

    @Test
    public void aMissingConnectionLeavesTheOthersDone() {
        CircuitDefinition dino = CircuitCatalog.find("arduino-dino-game");
        BreadboardDefinition board = oneStripPerNet(dino);
        ObservedCircuitGraph.Builder editor = new ObservedCircuitGraph.Builder(board);

        for (ReferenceNet net : dino.referenceNets) {
            for (TerminalRef terminal : net.terminals) editor.placeTerminal(terminal, net.id);
        }

        editor.removeTerminal(TerminalRef.of("dino_oled", "scl"));
        CircuitEvaluation result = new CircuitEvaluator().evaluate(dino, editor.build());

        assertEquals(5, result.satisfied.size());
        assertEquals(1, result.missing.size());
        assertEquals(0, result.incorrect.size());
        assertFalse(result.complete);
    }

    /** Every terminal in the hole of its own net, except two that trade places. */
    private static CircuitEvaluation evaluateWithSwap(String circuitId, TerminalRef a,
                                                      TerminalRef b) {
        CircuitDefinition circuit = CircuitCatalog.find(circuitId);
        ObservedCircuitGraph.Builder editor = new ObservedCircuitGraph.Builder(
                oneStripPerNet(circuit));

        for (ReferenceNet net : circuit.referenceNets) {
            for (TerminalRef terminal : net.terminals) {
                TerminalRef placedAs = terminal.equals(a) ? b : terminal.equals(b) ? a : terminal;
                editor.placeTerminal(terminal, circuit.referenceNetOf(placedAs));
            }
        }

        return new CircuitEvaluator().evaluate(circuit, editor.build());
    }

    private static BreadboardDefinition oneStripPerNet(CircuitDefinition circuit) {
        BreadboardDefinition.Builder board = BreadboardDefinition.builder(circuit.id + "-strips");

        for (ReferenceNet net : circuit.referenceNets) board.addHole(net.id, net.id);

        return board.build();
    }

    private static void assertWrong(CircuitEvaluation result, String... brokenConstraints) {
        assertFalse(result.complete);
        assertEquals(brokenConstraints.length, result.incorrect.size());

        Set<String> missing = new HashSet<>();

        for (ElectricalConstraint constraint : result.missing) missing.add(constraint.id);

        for (String id : brokenConstraints) assertTrue(id, missing.contains(id));
    }

    private static void assertAllTerminalsBelongToOneReferenceNet(CircuitDefinition circuit) {
        Set<TerminalRef> all = new HashSet<>();

        for (ComponentDefinition component : circuit.components) {
            for (TerminalDefinition terminal : component.terminals) {
                TerminalRef ref = TerminalRef.of(component.id, terminal.id);
                assertNotNull(circuit.referenceNetOf(ref));
                assertTrue(all.add(ref));
            }
        }
    }

    private static void assertDefinitionCanCompleteInAnyPlacementOrder(CircuitDefinition circuit) {
        BreadboardDefinition.Builder board = BreadboardDefinition.builder(circuit.id + "-test");
        ObservedCircuitGraph.Builder[] editor = new ObservedCircuitGraph.Builder[1];
        int holeIndex = 0;

        for (ReferenceNet net : circuit.referenceNets) {
            for (TerminalRef ignored : net.terminals) {
                board.addHole("H" + (++holeIndex), net.id);
            }
        }

        BreadboardDefinition built = board.build();
        editor[0] = new ObservedCircuitGraph.Builder(built);
        holeIndex = 0;

        for (ReferenceNet net : circuit.referenceNets) {
            for (TerminalRef terminal : net.terminals) {
                editor[0].placeTerminal(terminal, "H" + (++holeIndex));
            }
        }

        CircuitEvaluation result = new CircuitEvaluator().evaluate(circuit, editor[0].build());
        assertTrue(result.complete);
        assertEquals(1f, result.coverage, 0f);
    }
}
