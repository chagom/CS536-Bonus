package com.goeum.bonusglass.partb.circuit;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.HashSet;

/** User-facing definition loaded before an assembly session starts. */
public final class CircuitDefinition {
    public final String id;
    public final String name;
    public final String description;
    public final String difficulty;
    public final String estimatedTime;

    public final int requiredConnectionCount;
    public final List<String> materials;
    public final List<ComponentDefinition> components;
    public final List<ReferenceNet> referenceNets;
    public final List<ElectricalConstraint> constraints;

    private final Map<String, ComponentDefinition> componentsById;
    private final Map<TerminalRef, String> netByTerminal;

    public CircuitDefinition(String id, String name, String description,
                             String difficulty, String estimatedTime,
                             List<String> materials,
                             List<ComponentDefinition> components,
                             List<ReferenceNet> referenceNets,
                             List<ElectricalConstraint> constraints) {
        this.id = id;
        this.name = name;
        this.description = description;
        this.difficulty = difficulty;
        this.estimatedTime = estimatedTime;

        this.materials = Collections.unmodifiableList(new ArrayList<>(materials));
        this.components = Collections.unmodifiableList(new ArrayList<>(components));
        this.referenceNets = Collections.unmodifiableList(new ArrayList<>(referenceNets));
        this.constraints = Collections.unmodifiableList(new ArrayList<>(constraints));

        this.requiredConnectionCount = countRequired(constraints);
        componentsById = validateComponents(this.components);
        netByTerminal = validateNets(this.referenceNets, componentsById);
        validateConstraints(this.constraints, componentsById);
    }

    /** True when the circuit has at least one component of this type, e.g. "RESISTOR". */
    public boolean hasComponentType(String type) {
        for (ComponentDefinition component : components) {
            if (component.type.equals(type)) return true;
        }

        return false;
    }

    public boolean containsTerminal(TerminalRef terminal) {
        ComponentDefinition component = componentsById.get(terminal.componentId);
        return component != null && component.hasTerminal(terminal.terminalId);
    }

    public String referenceNetOf(TerminalRef terminal) {
        return netByTerminal.get(terminal);
    }

    private static int countRequired(List<ElectricalConstraint> constraints) {
        int count = 0;

        for (ElectricalConstraint constraint : constraints) {
            if (constraint.type == ElectricalConstraint.Type.REQUIRED_SAME_NET) count++;
        }

        return count;
    }

    private static Map<String, ComponentDefinition> validateComponents(
            List<ComponentDefinition> components) {
        Map<String, ComponentDefinition> result = new LinkedHashMap<>();

        for (ComponentDefinition component : components) {
            if (component == null || result.put(component.id, component) != null) {
                throw new IllegalArgumentException("duplicate or null component");
            }
        }

        return Collections.unmodifiableMap(result);
    }

    private static Map<TerminalRef, String> validateNets(
            List<ReferenceNet> nets, Map<String, ComponentDefinition> components) {
        Map<TerminalRef, String> result = new HashMap<>();
        SetValidator netIds = new SetValidator("net");

        for (ReferenceNet net : nets) {
            netIds.add(net.id);

            for (TerminalRef terminal : net.terminals) {
                requireKnownTerminal(terminal, components);

                if (result.put(terminal, net.id) != null) {
                    throw new IllegalArgumentException(
                            "terminal belongs to multiple nets: " + terminal);
                }
            }
        }

        return Collections.unmodifiableMap(result);
    }

    private static void validateConstraints(List<ElectricalConstraint> constraints,
                                            Map<String, ComponentDefinition> components) {
        SetValidator ids = new SetValidator("constraint");

        for (ElectricalConstraint constraint : constraints) {
            ids.add(constraint.id);

            for (TerminalRef terminal : constraint.terminals) {
                requireKnownTerminal(terminal, components);
            }
        }
    }

    private static void requireKnownTerminal(TerminalRef terminal,
                                             Map<String, ComponentDefinition> components) {
        ComponentDefinition component = components.get(terminal.componentId);

        if (component == null || !component.hasTerminal(terminal.terminalId)) {
            throw new IllegalArgumentException("unknown terminal: " + terminal);
        }
    }

    private static final class SetValidator {
        private final Set<String> values = new HashSet<>();
        private final String label;

        SetValidator(String label) {
            this.label = label;
        }

        void add(String value) {
            if (!values.add(value))
                throw new IllegalArgumentException("duplicate " + label + ": " + value);
        }
    }

    /** Logical electrical net; physical hole choice is deliberately absent. */
    public static final class ReferenceNet {
        public final String id;
        public final String label;
        public final Set<TerminalRef> terminals;

        public ReferenceNet(String id, String label, Set<TerminalRef> terminals) {
            this.id = TerminalRef.requireText(id, "net id");
            this.label = TerminalRef.requireText(label, "net label");

            if (terminals == null || terminals.size() < 2) {
                throw new IllegalArgumentException("reference net requires at least two terminals");
            }

            this.terminals = Collections.unmodifiableSet(new LinkedHashSet<>(terminals));
        }
    }

    /** A sequence-independent electrical condition evaluated against observed connectivity. */
    public static final class ElectricalConstraint {
        public enum Type {REQUIRED_SAME_NET, FORBIDDEN_SAME_NET}

        public final String id;
        public final String description;
        public final Type type;
        public final Set<TerminalRef> terminals;

        public ElectricalConstraint(String id, String description, Type type,
                                    Set<TerminalRef> terminals) {
            this.id = TerminalRef.requireText(id, "constraint id");
            this.description = TerminalRef.requireText(description, "constraint description");
            this.type = type;

            if (type == null || terminals == null || terminals.size() < 2) {
                throw new IllegalArgumentException(
                        "constraint requires a type and at least two terminals");
            }

            this.terminals = Collections.unmodifiableSet(new LinkedHashSet<>(terminals));
        }
    }
}
