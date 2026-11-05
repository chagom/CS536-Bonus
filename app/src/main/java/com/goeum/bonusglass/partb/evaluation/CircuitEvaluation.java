package com.goeum.bonusglass.partb.evaluation;

import com.goeum.bonusglass.partb.circuit.ElectricalConstraint;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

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
}
