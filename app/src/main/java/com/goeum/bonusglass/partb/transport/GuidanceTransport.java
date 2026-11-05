package com.goeum.bonusglass.partb.transport;

import com.goeum.bonusglass.partb.model.GuidanceDecision;

/** Backchannel to the glasses. A WebSocket/TCP implementation comes next. */
public interface GuidanceTransport {
    void send(GuidanceDecision decision);
}
