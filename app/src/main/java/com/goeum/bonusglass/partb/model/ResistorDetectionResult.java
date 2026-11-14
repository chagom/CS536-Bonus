package com.goeum.bonusglass.partb.model;

/**
 * A resistor body observed on the board, with its two leads snapped to physical holes.
 */
public final class ResistorDetectionResult {
    public final boolean detected;
    public final String terminalA;
    public final String terminalB;
    /**
     * Two normalized frame-space points: A x/y followed by B x/y.
     */
    public final float[] imageEndpoints;
    public final float confidence;
    public final String detail;

    public ResistorDetectionResult(boolean detected, String terminalA, String terminalB,
                                   float[] imageEndpoints, float confidence, String detail) {
        this.detected = detected;
        this.terminalA = terminalA;
        this.terminalB = terminalB;
        this.imageEndpoints = imageEndpoints == null ? null : imageEndpoints.clone();
        this.confidence = confidence;
        this.detail = detail;
    }

    public static ResistorDetectionResult none(String detail) {
        return new ResistorDetectionResult(false, null, null, null, 0f, detail);
    }
}
