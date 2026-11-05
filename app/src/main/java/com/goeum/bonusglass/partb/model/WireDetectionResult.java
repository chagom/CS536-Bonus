package com.goeum.bonusglass.partb.model;

/** One observed physical wire, before assigning it to a logical circuit net. */
public final class WireDetectionResult {
    public final boolean detected;
    public final String endpointA;
    public final String endpointB;
    public final float[] imageEndpoints;
    public final float confidence;
    public final String detail;

    public WireDetectionResult(boolean detected, String endpointA, String endpointB,
                               float[] imageEndpoints, float confidence, String detail) {
        this.detected = detected;
        this.endpointA = endpointA;
        this.endpointB = endpointB;
        this.imageEndpoints = imageEndpoints == null ? null : imageEndpoints.clone();
        this.confidence = confidence;
        this.detail = detail;
    }

    public static WireDetectionResult none(String detail) {
        return new WireDetectionResult(false, null, null, null, 0f, detail);
    }
}
