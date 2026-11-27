package com.goeum.bonusglass.partb.observation;

import com.goeum.bonusglass.partb.board.BreadboardDefinition;
import com.goeum.bonusglass.partb.board.BreadboardDefinition.HoleId;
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
        this.terminalPlacements = Collections.unmodifiableMap(
                new LinkedHashMap<>(terminalPlacements));
        this.wires = Collections.unmodifiableMap(new LinkedHashMap<>(wires));
        this.unknownTerminals = Collections.unmodifiableSet(new LinkedHashSet<>(unknownTerminals));
        this.unknownConstraintIds = Collections.unmodifiableSet(
                new LinkedHashSet<>(unknownConstraintIds));
    }

    /** A confirmed physical jumper. It does not claim which logical net it belongs to. */
    public static final class PhysicalWire {
        public final String id;
        public final HoleId endpointA;
        public final HoleId endpointB;
        public final float confidence;

        public PhysicalWire(String id, HoleId endpointA, HoleId endpointB, float confidence) {
            if (id == null || id.trim().isEmpty() || endpointA == null || endpointB == null
                    || endpointA.equals(endpointB) || confidence < 0f || confidence > 1f) {
                throw new IllegalArgumentException("invalid physical wire");
            }

            this.id = id.trim();
            this.endpointA = endpointA;
            this.endpointB = endpointB;
            this.confidence = confidence;
        }
    }

    /** Mutable input; each build() makes an immutable snapshot. */
    public static final class Builder {
        private final BreadboardDefinition board;
        private final Map<TerminalRef, HoleId> terminalPlacements = new LinkedHashMap<>();
        private final Map<String, PhysicalWire> wires = new LinkedHashMap<>();
        private final Set<TerminalRef> unknownTerminals = new LinkedHashSet<>();
        private final Set<String> unknownConstraintIds = new LinkedHashSet<>();

        public Builder(BreadboardDefinition board) {
            if (board == null) throw new IllegalArgumentException("board required");

            this.board = board;
        }

        public Builder placeTerminal(TerminalRef terminal, String holeId) {
            HoleId hole = requireHole(holeId);
            terminalPlacements.put(terminal, hole);
            unknownTerminals.remove(terminal);
            return this;
        }

        public Builder removeTerminal(TerminalRef terminal) {
            terminalPlacements.remove(terminal);
            return this;
        }

        public Builder markTerminalUnknown(TerminalRef terminal) {
            terminalPlacements.remove(terminal);
            unknownTerminals.add(terminal);
            return this;
        }

        public Builder markConstraintUnknown(String constraintId) {
            unknownConstraintIds.add(constraintId);
            return this;
        }

        public Builder clearConstraintUnknown(String constraintId) {
            unknownConstraintIds.remove(constraintId);
            return this;
        }

        public Builder addWire(String id, String endpointA, String endpointB) {
            PhysicalWire wire = new PhysicalWire(id, requireHole(endpointA), requireHole(endpointB),
                    1f);
            wires.put(wire.id, wire);
            return this;
        }

        public Builder removeWire(String id) {
            wires.remove(id);
            return this;
        }

        public ObservedCircuitGraph build() {
            return new ObservedCircuitGraph(board, terminalPlacements, wires,
                    unknownTerminals, unknownConstraintIds);
        }

        private HoleId requireHole(String id) {
            HoleId hole = HoleId.of(id);

            if (!board.contains(hole))
                throw new IllegalArgumentException("unknown board hole: " + hole);

            return hole;
        }
    }
}
