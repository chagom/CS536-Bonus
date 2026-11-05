package com.goeum.bonusglass.partb.scaffolding;

import com.goeum.bonusglass.partb.model.CircuitState;
import com.goeum.bonusglass.partb.model.GuidanceDecision;

/** Placeholder for the task model, error history, and level-escalation policy. */
public final class SkeletonScaffoldingEngine implements ScaffoldingEngine {
    @Override public GuidanceDecision decide(long frameId, long timestampNs,
                                             CircuitState previous, CircuitState current) {
        if (current.equals(previous))
            return GuidanceDecision.none(frameId, timestampNs, "stable");
        return new GuidanceDecision(frameId, timestampNs, 2,
                "Circuit state changed; task policy is not configured", null);
    }
}
