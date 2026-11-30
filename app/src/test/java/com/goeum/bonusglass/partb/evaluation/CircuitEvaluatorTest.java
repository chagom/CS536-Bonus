package com.goeum.bonusglass.partb.evaluation;

import com.goeum.bonusglass.partb.observation.ObservedCircuitGraph;
import com.goeum.bonusglass.partb.board.BreadboardDefinition;
import com.goeum.bonusglass.partb.circuit.CircuitCatalog;
import com.goeum.bonusglass.partb.circuit.CircuitDefinition;
import com.goeum.bonusglass.partb.circuit.TerminalRef;

import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class CircuitEvaluatorTest {
    private CircuitDefinition reference;
    private BreadboardDefinition board;
    private CircuitEvaluator evaluator;

    @Before
    public void setUp() {
        reference = CircuitCatalog.find("led-basic-mvp");
        board = BreadboardDefinition.builder("electrical-equivalence-test-board")
                .addHole("P1", "POWER_RAIL").addHole("P2", "POWER_RAIL").addHole("P3", "POWER_RAIL")
                .addHole("A1", "ROW_1_LEFT").addHole("C1", "ROW_1_LEFT").addHole("E1", "ROW_1_LEFT")
                .addHole("A2", "ROW_2_LEFT").addHole("C2", "ROW_2_LEFT").addHole("E2", "ROW_2_LEFT")
                .addHole("F1", "ROW_1_RIGHT").addHole("G1", "ROW_1_RIGHT").addHole("J1",
                        "ROW_1_RIGHT")
                .addHole("N1", "GROUND_RAIL").addHole("N2", "GROUND_RAIL").addHole("N3",
                        "GROUND_RAIL")
                .build();
        evaluator = new CircuitEvaluator();
    }

    @Test
    public void equivalentHolesAndFreeAssemblyOrderAreAccepted() {
        ObservedCircuitGraph.Builder firstOrder = completeAssembly();
        ObservedCircuitGraph.Builder differentOrder = new ObservedCircuitGraph.Builder(board)
                .addWire("ground-wire", "A2", "N3")
                .placeTerminal(ref("led", "cathode"), "E2")
                .placeTerminal(ref("source", "gnd"), "N1")
                .placeTerminal(ref("led", "anode"), "E1")
                .placeTerminal(ref("resistor", "b"), "A1")
                .placeTerminal(ref("resistor", "a"), "P3")
                .placeTerminal(ref("source", "5v"), "P1");

        CircuitEvaluation first = evaluator.evaluate(reference, firstOrder.build());
        CircuitEvaluation second = evaluator.evaluate(reference, differentOrder.build());

        assertTrue(first.complete);
        assertTrue(second.complete);
        assertEquals(1f, first.coverage, 0f);
        assertEquals(first.coverage, second.coverage, 0f);
    }

    @Test
    public void removingWireRecomputesConnectivity() {
        ObservedCircuitGraph.Builder editor = completeAssembly();
        assertTrue(evaluator.evaluate(reference, editor.build()).complete);

        CircuitEvaluation afterRemoval = evaluator.evaluate(reference,
                editor.removeWire("ground-wire").build());
        assertFalse(afterRemoval.complete);
        assertEquals(2f / 3f, afterRemoval.coverage, 0.0001f);
        assertEquals(1, afterRemoval.missing.size());
    }

    @Test
    public void shortBetweenReferenceNetsIsIncorrectEvenAtFullCoverage() {
        ObservedCircuitGraph.Builder editor = completeAssembly()
                .addWire("short", "P2", "C1");
        CircuitEvaluation result = evaluator.evaluate(reference, editor.build());

        assertEquals(1f, result.coverage, 0f);
        assertFalse(result.complete);
        assertFalse(result.incorrect.isEmpty());
    }

    @Test
    public void uncertainObservationIsNotReportedAsMissing() {
        ObservedCircuitGraph.Builder editor = completeAssembly()
                .removeWire("ground-wire")
                .markConstraintUnknown("required_ground");
        CircuitEvaluation result = evaluator.evaluate(reference, editor.build());

        assertEquals(1, result.unknown.size());
        assertTrue(result.missing.isEmpty());
        assertFalse(result.complete);
    }

    @Test
    public void redundantWireInsideSameNetIsElectricallyValid() {
        CircuitEvaluation result = evaluator.evaluate(reference,
                completeAssembly().addWire("redundant-power", "P1", "P2").build());
        assertTrue(result.complete);
        assertTrue(result.incorrect.isEmpty());
    }

    private ObservedCircuitGraph.Builder completeAssembly() {
        return new ObservedCircuitGraph.Builder(board)
                .placeTerminal(ref("source", "5v"), "P1")
                .placeTerminal(ref("resistor", "a"), "P3")
                .placeTerminal(ref("resistor", "b"), "A1")
                .placeTerminal(ref("led", "anode"), "E1")
                .placeTerminal(ref("led", "cathode"), "A2")
                .placeTerminal(ref("source", "gnd"), "N1")
                .addWire("ground-wire", "E2", "N2");
    }

    private static TerminalRef ref(String component, String terminal) {
        return TerminalRef.of(component, terminal);
    }
}
