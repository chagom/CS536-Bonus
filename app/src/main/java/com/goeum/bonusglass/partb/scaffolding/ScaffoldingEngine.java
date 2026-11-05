package com.goeum.bonusglass.partb.scaffolding;

import com.goeum.bonusglass.partb.model.CircuitState;
import com.goeum.bonusglass.partb.model.GuidanceDecision;

public interface ScaffoldingEngine {
    GuidanceDecision decide(long frameId, long timestampNs,
                            CircuitState previous, CircuitState current);
}
