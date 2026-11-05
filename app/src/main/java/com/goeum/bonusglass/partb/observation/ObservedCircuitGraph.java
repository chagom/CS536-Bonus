package com.goeum.bonusglass.partb.observation;

import com.goeum.bonusglass.partb.board.BreadboardDefinition;
import com.goeum.bonusglass.partb.board.HoleId;
import com.goeum.bonusglass.partb.circuit.TerminalRef;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/** Immutable snapshot of physical observations before electrical evaluation. */
public final class ObservedCircuitGraph {
    public final BreadboardDefinition board;
    public final Map<TerminalRef, HoleId> terminalPlacements;
    public final Map<String, PhysicalWire> wires;
    public final Set<TerminalRef> unknownTerminals;
    public final Set<String> unknownConstraintIds;

    ObservedCircuitGraph(BreadboardDefinition board,
                         Map<TerminalRef, HoleId> terminalPlacements,
                         Map<String, PhysicalWire> wires,
                         Set<TerminalRef> unknownTerminals,
                         Set<String> unknownConstraintIds) {
        this.board = board;
        this.terminalPlacements = Collections.unmodifiableMap(new LinkedHashMap<>(terminalPlacements));
        this.wires = Collections.unmodifiableMap(new LinkedHashMap<>(wires));
        this.unknownTerminals = Collections.unmodifiableSet(new LinkedHashSet<>(unknownTerminals));
        this.unknownConstraintIds = Collections.unmodifiableSet(new LinkedHashSet<>(unknownConstraintIds));
    }
}
