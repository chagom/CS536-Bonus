package com.goeum.bonusglass.partb.circuit;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/** A sequence-independent electrical condition evaluated against observed connectivity. */
public final class ElectricalConstraint {
    public enum Type { REQUIRED_SAME_NET, FORBIDDEN_SAME_NET }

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
            throw new IllegalArgumentException("constraint requires a type and at least two terminals");
        }
        this.terminals = Collections.unmodifiableSet(new LinkedHashSet<>(terminals));
    }
}
