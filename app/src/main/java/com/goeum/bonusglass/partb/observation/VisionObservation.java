package com.goeum.bonusglass.partb.observation;

import com.goeum.bonusglass.partb.board.BreadboardDefinition;
import com.goeum.bonusglass.partb.circuit.CircuitDefinition;
import com.goeum.bonusglass.partb.circuit.ComponentDefinition;
import com.goeum.bonusglass.partb.circuit.TerminalDefinition;
import com.goeum.bonusglass.partb.circuit.TerminalRef;
import com.goeum.bonusglass.partb.evaluation.CircuitEvaluation;
import com.goeum.bonusglass.partb.evaluation.CircuitEvaluator;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Turns what the camera saw (resistor lead holes, supply rails, jumper wires) into an
 * observed circuit and evaluates it against the reference circuit.
 *
 * A resistor has no polarity, so both ways of naming its leads are evaluated and the one
 * that explains more of the reference circuit is kept. Components the camera cannot see yet
 * (LEDs) are marked unknown rather than missing, so they never count as wrong.
 */
public final class VisionObservation {
    public static final class Seen {
        public String[] resistorHoles;            // two hole names, or null
        public String positiveRailHole;           // red supply wire, or null
        public String groundRailHole;             // black supply wire, or null
        public final List<String[]> jumpers = new ArrayList<>();   // {holeA, holeB}
    }

    public static final class Outcome {
        public final CircuitEvaluation evaluation;
        public final ObservedCircuitGraph observed;
        Outcome(CircuitEvaluation evaluation, ObservedCircuitGraph observed) {
            this.evaluation = evaluation;
            this.observed = observed;
        }
    }

    private VisionObservation() {}

    public static Outcome evaluate(CircuitDefinition circuit, BreadboardDefinition board, Seen seen) {
        Outcome best = null;
        for (boolean swapped : new boolean[]{false, true}) {
            ObservedCircuitGraph observed = build(circuit, board, seen, swapped);
            CircuitEvaluation evaluation = new CircuitEvaluator().evaluate(circuit, observed);
            if (best == null || better(evaluation, best.evaluation)) best = new Outcome(evaluation, observed);
            if (seen.resistorHoles == null) break;
        }
        return best;
    }

    private static boolean better(CircuitEvaluation a, CircuitEvaluation b) {
        if (a.incorrect.size() != b.incorrect.size()) return a.incorrect.size() < b.incorrect.size();
        return a.satisfied.size() > b.satisfied.size();
    }

    private static ObservedCircuitGraph build(CircuitDefinition circuit, BreadboardDefinition board,
                                              Seen seen, boolean swapResistor) {
        ManualObservedCircuitEditor editor = new ManualObservedCircuitEditor(board);
        for (ComponentDefinition component : circuit.components) {
            List<TerminalRef> terminals = new ArrayList<>();
            for (TerminalDefinition terminal : component.terminals) {
                terminals.add(TerminalRef.of(component.id, terminal.id));
            }
            switch (component.type) {
                case "RESISTOR":
                    if (seen.resistorHoles == null || terminals.size() != 2) {
                        for (TerminalRef t : terminals) editor.markTerminalUnknown(t);
                        break;
                    }
                    List<String> holes = new ArrayList<>();
                    Collections.addAll(holes, seen.resistorHoles);
                    if (swapResistor) Collections.reverse(holes);
                    editor.placeTerminal(terminals.get(0), holes.get(0));
                    editor.placeTerminal(terminals.get(1), holes.get(1));
                    break;
                case "POWER_SOURCE":
                    for (TerminalDefinition terminal : component.terminals) {
                        TerminalRef ref = TerminalRef.of(component.id, terminal.id);
                        String hole = terminal.polarity == TerminalDefinition.Polarity.POSITIVE
                                ? seen.positiveRailHole : seen.groundRailHole;
                        if (hole != null) editor.placeTerminal(ref, hole);
                        // A supply lead that has not been plugged in yet is simply missing.
                    }
                    break;
                default:
                    // Not recognized by the camera yet (e.g. LEDs).
                    for (TerminalRef t : terminals) editor.markTerminalUnknown(t);
            }
        }
        int index = 0;
        for (String[] jumper : seen.jumpers) editor.addWire("jumper" + (++index), jumper[0], jumper[1]);
        return editor.build();
    }
}
