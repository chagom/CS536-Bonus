package com.goeum.bonusglass.partb.circuit;

import java.util.Objects;

/** Stable identity of one terminal on one component instance. */
public final class TerminalRef implements Comparable<TerminalRef> {
    public final String componentId;
    public final String terminalId;

    public TerminalRef(String componentId, String terminalId) {
        this.componentId = requireText(componentId, "componentId");
        this.terminalId = requireText(terminalId, "terminalId");
    }

    public static TerminalRef of(String componentId, String terminalId) {
        return new TerminalRef(componentId, terminalId);
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) return true;

        if (!(other instanceof TerminalRef)) return false;

        TerminalRef that = (TerminalRef) other;
        return componentId.equals(that.componentId) && terminalId.equals(that.terminalId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(componentId, terminalId);
    }

    @Override
    public int compareTo(TerminalRef other) {
        int componentComparison = componentId.compareTo(other.componentId);
        return componentComparison != 0 ? componentComparison :
                terminalId.compareTo(other.terminalId);
    }

    @Override
    public String toString() {
        return componentId + "." + terminalId;
    }

    static String requireText(String value, String name) {
        if (value == null || value.trim().isEmpty()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }

        return value.trim();
    }
}
