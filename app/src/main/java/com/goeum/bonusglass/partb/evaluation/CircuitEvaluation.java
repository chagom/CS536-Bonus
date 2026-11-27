package com.goeum.bonusglass.partb.evaluation;

import com.goeum.bonusglass.partb.circuit.CircuitDefinition.ElectricalConstraint;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import com.goeum.bonusglass.partb.circuit.TerminalRef;

import java.util.LinkedHashSet;
import java.util.Set;

public final class CircuitEvaluation {
    public final List<ElectricalConstraint> satisfied;
    public final List<ElectricalConstraint> missing;
    public final List<ElectricalConstraint> unknown;
    public final List<IncorrectConnection> incorrect;
    public final float coverage;
    public final boolean complete;

    CircuitEvaluation(List<ElectricalConstraint> satisfied,
                      List<ElectricalConstraint> missing,
                      List<ElectricalConstraint> unknown,
                      List<IncorrectConnection> incorrect,
                      float coverage, boolean complete) {
        this.satisfied = immutable(satisfied);
        this.missing = immutable(missing);
        this.unknown = immutable(unknown);
        this.incorrect = Collections.unmodifiableList(new ArrayList<>(incorrect));
        this.coverage = coverage;
        this.complete = complete;
    }

    private static List<ElectricalConstraint> immutable(List<ElectricalConstraint> source) {
        return Collections.unmodifiableList(new ArrayList<>(source));
    }

    /** An observed conductive component that merges incompatible reference nets. */
    public static final class IncorrectConnection {
        public final Set<TerminalRef> terminals;
        public final Set<String> referenceNetIds;
        public final String reason;

        IncorrectConnection(Set<TerminalRef> terminals, Set<String> referenceNetIds,
                            String reason) {
            this.terminals = Collections.unmodifiableSet(new LinkedHashSet<>(terminals));
            this.referenceNetIds = Collections.unmodifiableSet(
                    new LinkedHashSet<>(referenceNetIds));
            this.reason = reason;
        }
    }
}
