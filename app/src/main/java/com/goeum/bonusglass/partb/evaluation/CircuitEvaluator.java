package com.goeum.bonusglass.partb.evaluation;

import com.goeum.bonusglass.partb.evaluation.CircuitEvaluation.IncorrectConnection;
import com.goeum.bonusglass.partb.board.BreadboardDefinition.HoleId;
import com.goeum.bonusglass.partb.circuit.CircuitDefinition;
import com.goeum.bonusglass.partb.circuit.CircuitDefinition.ElectricalConstraint;
import com.goeum.bonusglass.partb.circuit.TerminalRef;
import com.goeum.bonusglass.partb.observation.ObservedCircuitGraph;
import com.goeum.bonusglass.partb.observation.ObservedCircuitGraph.PhysicalWire;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Rebuilds connectivity from the current snapshot, so wire removal is handled correctly. */
public final class CircuitEvaluator {
    public CircuitEvaluation evaluate(CircuitDefinition reference, ObservedCircuitGraph observed) {
        if (reference == null || observed == null)
            throw new IllegalArgumentException("graphs required");

        Connectivity connectivity = buildConnectivity(observed);
        List<ElectricalConstraint> satisfied = new ArrayList<>();
        List<ElectricalConstraint> missing = new ArrayList<>();
        List<ElectricalConstraint> unknown = new ArrayList<>();
        List<IncorrectConnection> incorrect = new ArrayList<>();

        int requiredCount = 0;
        int satisfiedRequired = 0;

        for (ElectricalConstraint constraint : reference.constraints) {
            if (constraint.type == ElectricalConstraint.Type.REQUIRED_SAME_NET) requiredCount++;

            ConstraintOutcome outcome = evaluateConstraint(constraint, observed, connectivity);

            if (outcome == ConstraintOutcome.UNKNOWN) {
                unknown.add(constraint);
            } else if (outcome == ConstraintOutcome.SATISFIED) {
                satisfied.add(constraint);

                if (constraint.type == ElectricalConstraint.Type.REQUIRED_SAME_NET)
                    satisfiedRequired++;
            } else if (constraint.type == ElectricalConstraint.Type.FORBIDDEN_SAME_NET) {
                incorrect.add(forbiddenViolation(reference, constraint));
            } else {
                missing.add(constraint);
            }
        }

        incorrect.addAll(findCrossNetShorts(reference, observed, connectivity));
        float coverage = requiredCount == 0 ? 1f : satisfiedRequired / (float) requiredCount;
        boolean complete = requiredCount > 0 && satisfiedRequired == requiredCount
                && missing.isEmpty() && unknown.isEmpty() && incorrect.isEmpty();

        return new CircuitEvaluation(satisfied, missing, unknown, incorrect, coverage, complete);
    }

    private IncorrectConnection forbiddenViolation(CircuitDefinition reference,
                                                   ElectricalConstraint constraint) {
        Set<String> netIds = new LinkedHashSet<>();

        for (TerminalRef terminal : constraint.terminals) {
            String netId = reference.referenceNetOf(terminal);

            if (netId != null) netIds.add(netId);
        }

        return new IncorrectConnection(constraint.terminals, netIds,
                "Forbidden terminals are electrically connected: " + constraint.id);
    }

    private ConstraintOutcome evaluateConstraint(ElectricalConstraint constraint,
                                                 ObservedCircuitGraph observed,
                                                 Connectivity connectivity) {
        if (observed.unknownConstraintIds.contains(constraint.id)) return ConstraintOutcome.UNKNOWN;

        for (TerminalRef terminal : constraint.terminals) {
            if (observed.unknownTerminals.contains(terminal)) return ConstraintOutcome.UNKNOWN;

            if (!observed.terminalPlacements.containsKey(terminal)) {
                return constraint.type == ElectricalConstraint.Type.REQUIRED_SAME_NET
                        ? ConstraintOutcome.MISSING : ConstraintOutcome.SATISFIED;
            }
        }

        String firstRoot = null;
        boolean allTogether = true;

        for (TerminalRef terminal : constraint.terminals) {
            String root = connectivity.root(observed.terminalPlacements.get(terminal));

            if (firstRoot == null) firstRoot = root;
            else if (!firstRoot.equals(root)) allTogether = false;
        }

        boolean satisfied = constraint.type == ElectricalConstraint.Type.REQUIRED_SAME_NET
                ? allTogether : !allTogether;
        return satisfied ? ConstraintOutcome.SATISFIED : ConstraintOutcome.MISSING;
    }

    private List<IncorrectConnection> findCrossNetShorts(CircuitDefinition reference,
                                                         ObservedCircuitGraph observed,
                                                         Connectivity connectivity) {
        Map<String, Set<TerminalRef>> terminalsByRoot = new LinkedHashMap<>();

        for (Map.Entry<TerminalRef, HoleId> entry : observed.terminalPlacements.entrySet()) {
            if (!reference.containsTerminal(entry.getKey())) continue;

            String root = connectivity.root(entry.getValue());
            terminalsByRoot.computeIfAbsent(root, unused -> new LinkedHashSet<>()).add(
                    entry.getKey());
        }

        List<IncorrectConnection> result = new ArrayList<>();

        for (Set<TerminalRef> terminals : terminalsByRoot.values()) {
            Set<String> netIds = new LinkedHashSet<>();

            for (TerminalRef terminal : terminals) {
                String netId = reference.referenceNetOf(terminal);

                if (netId != null) netIds.add(netId);
            }

            if (netIds.size() > 1) {
                result.add(new IncorrectConnection(terminals, netIds,
                        "Observed connection shorts distinct reference nets: " + netIds));
            }
        }

        return result;
    }

    private Connectivity buildConnectivity(ObservedCircuitGraph observed) {
        Connectivity result = new Connectivity();
        Map<String, HoleId> firstHoleByFactoryGroup = new HashMap<>();

        for (HoleId hole : observed.board.holes()) {
            result.add(hole);
            String group = observed.board.conductiveGroupOf(hole);
            HoleId first = firstHoleByFactoryGroup.putIfAbsent(group, hole);

            if (first != null) result.union(first, hole);
        }

        for (PhysicalWire wire : observed.wires.values()) {
            result.union(wire.endpointA, wire.endpointB);
        }

        return result;
    }

    private enum ConstraintOutcome {SATISFIED, MISSING, UNKNOWN}

    private static final class Connectivity {
        private final Map<HoleId, HoleId> parent = new HashMap<>();

        void add(HoleId hole) {
            parent.putIfAbsent(hole, hole);
        }

        void union(HoleId first, HoleId second) {
            HoleId firstRoot = find(first);
            HoleId secondRoot = find(second);

            if (!firstRoot.equals(secondRoot)) parent.put(firstRoot, secondRoot);
        }

        String root(HoleId hole) {
            return find(hole).value;
        }

        private HoleId find(HoleId hole) {
            HoleId next = parent.get(hole);

            if (next == null)
                throw new IllegalArgumentException("hole is not part of board: " + hole);

            if (!next.equals(hole)) {
                next = find(next);
                parent.put(hole, next);
            }

            return next;
        }
    }
}
