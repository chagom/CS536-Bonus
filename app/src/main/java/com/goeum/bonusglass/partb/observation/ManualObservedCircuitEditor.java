package com.goeum.bonusglass.partb.observation;

import com.goeum.bonusglass.partb.board.BreadboardDefinition;
import com.goeum.bonusglass.partb.board.HoleId;
import com.goeum.bonusglass.partb.circuit.TerminalRef;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/** Mutable test input. Every build creates an immutable observed graph snapshot. */
public final class ManualObservedCircuitEditor {
    private final BreadboardDefinition board;
    private final Map<TerminalRef, HoleId> terminalPlacements = new LinkedHashMap<>();
    private final Map<String, PhysicalWire> wires = new LinkedHashMap<>();
    private final Set<TerminalRef> unknownTerminals = new LinkedHashSet<>();
    private final Set<String> unknownConstraintIds = new LinkedHashSet<>();

    public ManualObservedCircuitEditor(BreadboardDefinition board) {
        if (board == null) throw new IllegalArgumentException("board required");
        this.board = board;
    }

    public ManualObservedCircuitEditor placeTerminal(TerminalRef terminal, String holeId) {
        HoleId hole = requireHole(holeId);
        terminalPlacements.put(terminal, hole);
        unknownTerminals.remove(terminal);
        return this;
    }

    public ManualObservedCircuitEditor removeTerminal(TerminalRef terminal) {
        terminalPlacements.remove(terminal);
        return this;
    }

    public ManualObservedCircuitEditor markTerminalUnknown(TerminalRef terminal) {
        terminalPlacements.remove(terminal);
        unknownTerminals.add(terminal);
        return this;
    }

    public ManualObservedCircuitEditor markConstraintUnknown(String constraintId) {
        unknownConstraintIds.add(constraintId);
        return this;
    }

    public ManualObservedCircuitEditor clearConstraintUnknown(String constraintId) {
        unknownConstraintIds.remove(constraintId);
        return this;
    }

    public ManualObservedCircuitEditor addWire(String id, String endpointA, String endpointB) {
        PhysicalWire wire = new PhysicalWire(id, requireHole(endpointA), requireHole(endpointB), 1f);
        wires.put(wire.id, wire);
        return this;
    }

    public ManualObservedCircuitEditor removeWire(String id) {
        wires.remove(id);
        return this;
    }

    public ObservedCircuitGraph build() {
        return new ObservedCircuitGraph(board, terminalPlacements, wires,
                unknownTerminals, unknownConstraintIds);
    }

    private HoleId requireHole(String id) {
        HoleId hole = HoleId.of(id);
        if (!board.contains(hole)) throw new IllegalArgumentException("unknown board hole: " + hole);
        return hole;
    }
}
