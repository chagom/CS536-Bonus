package com.goeum.bonusglass.partb.evaluation;

import com.goeum.bonusglass.partb.circuit.TerminalRef;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/** An observed conductive component that merges incompatible reference nets. */
public final class IncorrectConnection {
    public final Set<TerminalRef> terminals;
    public final Set<String> referenceNetIds;
    public final String reason;

    IncorrectConnection(Set<TerminalRef> terminals, Set<String> referenceNetIds, String reason) {
        this.terminals = Collections.unmodifiableSet(new LinkedHashSet<>(terminals));
        this.referenceNetIds = Collections.unmodifiableSet(new LinkedHashSet<>(referenceNetIds));
        this.reason = reason;
    }
}
