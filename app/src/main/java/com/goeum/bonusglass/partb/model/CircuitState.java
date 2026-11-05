package com.goeum.bonusglass.partb.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/** Canonical state after perspective correction: components and connections. */
public final class CircuitState {
    public final List<String> facts;

    public CircuitState(List<String> facts) {
        ArrayList<String> copy = new ArrayList<>(facts);
        Collections.sort(copy);
        this.facts = Collections.unmodifiableList(copy);
    }

    public static CircuitState empty() {
        return new CircuitState(Collections.emptyList());
    }

    @Override public boolean equals(Object other) {
        return other instanceof CircuitState && facts.equals(((CircuitState) other).facts);
    }

    @Override public int hashCode() {
        return Objects.hash(facts);
    }
}
