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
        public String[] ledHoles;                 // two hole names, polarity unknown, or null
        /** Push button legs: each side's two legs are joined inside the button. */
        public String[] buttonSideA, buttonSideB;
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
        // Unpolarized or unknown-polarity parts: try every orientation, keep the best fit.
        Outcome best = null;
        for (int flips = 0; flips < 8; flips++) {
            boolean swapResistor = (flips & 1) != 0, swapLed = (flips & 2) != 0, swapButton = (flips & 4) != 0;
            if ((swapResistor && seen.resistorHoles == null) || (swapLed && seen.ledHoles == null)
                    || (swapButton && seen.buttonSideA == null)) continue;
            ObservedCircuitGraph observed = build(circuit, board, seen, swapResistor, swapLed, swapButton);
            CircuitEvaluation evaluation = new CircuitEvaluator().evaluate(circuit, observed);
            if (best == null || better(evaluation, best.evaluation)) best = new Outcome(evaluation, observed);
        }
        return best;
    }

    private static boolean better(CircuitEvaluation a, CircuitEvaluation b) {
        if (a.incorrect.size() != b.incorrect.size()) return a.incorrect.size() < b.incorrect.size();
        return a.satisfied.size() > b.satisfied.size();
    }

    private static ObservedCircuitGraph build(CircuitDefinition circuit, BreadboardDefinition board,
                                              Seen seen, boolean swapResistor, boolean swapLed,
                                              boolean swapButton) {
        ManualObservedCircuitEditor editor = new ManualObservedCircuitEditor(board);
        int resistorCount = countType(circuit, "RESISTOR");
        int ledCount = countType(circuit, "LED");
        int buttonCount = countType(circuit, "PUSH_BUTTON");
        for (ComponentDefinition component : circuit.components) {
            List<TerminalRef> terminals = new ArrayList<>();
            for (TerminalDefinition terminal : component.terminals) {
                terminals.add(TerminalRef.of(component.id, terminal.id));
            }
            switch (component.type) {
                case "RESISTOR":
                    if (resistorCount != 1 || seen.resistorHoles == null || terminals.size() != 2) {
                        for (TerminalRef t : terminals) editor.markTerminalUnknown(t);
                        break;
                    }
                    List<String> holes = new ArrayList<>();
                    Collections.addAll(holes, seen.resistorHoles);
                    if (swapResistor) Collections.reverse(holes);
                    editor.placeTerminal(terminals.get(0), holes.get(0));
                    editor.placeTerminal(terminals.get(1), holes.get(1));
                    break;
                case "LED":
                    if (ledCount != 1 || seen.ledHoles == null || terminals.size() != 2) {
                        for (TerminalRef t : terminals) editor.markTerminalUnknown(t);
                        break;
                    }
                    editor.placeTerminal(terminals.get(0), seen.ledHoles[swapLed ? 1 : 0]);
                    editor.placeTerminal(terminals.get(1), seen.ledHoles[swapLed ? 0 : 1]);
                    break;
                case "PUSH_BUTTON":
                    if (buttonCount != 1 || seen.buttonSideA == null || seen.buttonSideB == null
                            || terminals.size() != 2) {
                        for (TerminalRef t : terminals) editor.markTerminalUnknown(t);
                        break;
                    }
                    String[] first = swapButton ? seen.buttonSideB : seen.buttonSideA;
                    String[] second = swapButton ? seen.buttonSideA : seen.buttonSideB;
                    editor.placeTerminal(terminals.get(0), first[0]);
                    editor.placeTerminal(terminals.get(1), second[0]);
                    // Legs on the same side are one conductor inside the button (not pressed).
                    editor.addWire(component.id + "-sideA", first[0], first[1]);
                    editor.addWire(component.id + "-sideB", second[0], second[1]);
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

    private static int countType(CircuitDefinition circuit, String type) {
        int count = 0;
        for (ComponentDefinition component : circuit.components) {
            if (type.equals(component.type)) count++;
        }
        return count;
    }
}
