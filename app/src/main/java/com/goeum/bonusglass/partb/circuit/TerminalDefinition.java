package com.goeum.bonusglass.partb.circuit;

public final class TerminalDefinition {
    public enum Polarity { NONE, POSITIVE, NEGATIVE }

    public final String id;
    public final String label;
    public final Polarity polarity;

    public TerminalDefinition(String id, String label, Polarity polarity) {
        this.id = TerminalRef.requireText(id, "terminal id");
        this.label = TerminalRef.requireText(label, "terminal label");
        this.polarity = polarity == null ? Polarity.NONE : polarity;
    }
}
