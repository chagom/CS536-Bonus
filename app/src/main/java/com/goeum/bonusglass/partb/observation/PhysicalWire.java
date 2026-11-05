package com.goeum.bonusglass.partb.observation;

import com.goeum.bonusglass.partb.board.HoleId;

/** A confirmed physical jumper. It does not claim which logical net it belongs to. */
public final class PhysicalWire {
    public final String id;
    public final HoleId endpointA;
    public final HoleId endpointB;
    public final float confidence;

    public PhysicalWire(String id, HoleId endpointA, HoleId endpointB, float confidence) {
        if (id == null || id.trim().isEmpty() || endpointA == null || endpointB == null
                || endpointA.equals(endpointB) || confidence < 0f || confidence > 1f) {
            throw new IllegalArgumentException("invalid physical wire");
        }
        this.id = id.trim();
        this.endpointA = endpointA;
        this.endpointB = endpointB;
        this.confidence = confidence;
    }
}
