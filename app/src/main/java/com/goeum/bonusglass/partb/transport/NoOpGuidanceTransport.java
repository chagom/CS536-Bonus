package com.goeum.bonusglass.partb.transport;

import com.goeum.bonusglass.partb.model.GuidanceDecision;

public final class NoOpGuidanceTransport implements GuidanceTransport {
    @Override public void send(GuidanceDecision decision) {
        // Intentionally empty until the glasses return channel is implemented.
    }
}
