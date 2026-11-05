package com.goeum.bonusglass.partb.circuit;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/** Logical electrical net; physical hole choice is deliberately absent. */
public final class ReferenceNet {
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
