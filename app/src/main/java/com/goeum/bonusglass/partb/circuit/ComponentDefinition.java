package com.goeum.bonusglass.partb.circuit;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** One component instance and the terminals that must be observed on the board. */
public final class ComponentDefinition {
    public final String id;
    public final String type;
    public final String label;
    public final List<TerminalDefinition> terminals;

    public ComponentDefinition(String id, String type, String label,
                               List<TerminalDefinition> terminals) {
        this.id = TerminalRef.requireText(id, "component id");
        this.type = TerminalRef.requireText(type, "component type");
        this.label = TerminalRef.requireText(label, "component label");

        if (terminals == null || terminals.isEmpty()) {
            throw new IllegalArgumentException("component terminals must not be empty");
        }

        Set<String> ids = new HashSet<>();

        for (TerminalDefinition terminal : terminals) {
            if (terminal == null || !ids.add(terminal.id)) {
                throw new IllegalArgumentException("duplicate or null terminal on " + id);
            }
        }

        this.terminals = Collections.unmodifiableList(new ArrayList<>(terminals));
    }

    public boolean hasTerminal(String terminalId) {
        for (TerminalDefinition terminal : terminals) {
            if (terminal.id.equals(terminalId)) return true;
        }

        return false;
    }

    public static final class TerminalDefinition {
        public enum Polarity {NONE, POSITIVE, NEGATIVE}

        public final String id;
        public final String label;
        public final Polarity polarity;

        public TerminalDefinition(String id, String label, Polarity polarity) {
            this.id = TerminalRef.requireText(id, "terminal id");
            this.label = TerminalRef.requireText(label, "terminal label");
            this.polarity = polarity == null ? Polarity.NONE : polarity;
        }
    }
}
