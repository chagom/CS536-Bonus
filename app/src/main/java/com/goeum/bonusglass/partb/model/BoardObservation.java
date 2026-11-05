package com.goeum.bonusglass.partb.model;

/** Result of locating and rectifying a markerless breadboard in one frame. */
public final class BoardObservation {
    public enum Status { NOT_CONFIGURED, NOT_FOUND, OCCLUDED, VISIBLE }

    public final Status status;
    public final float confidence;
    public final float[] normalizedCorners;

    public BoardObservation(Status status, float confidence, float[] normalizedCorners) {
        this.status = status;
        this.confidence = confidence;
        this.normalizedCorners = normalizedCorners;
    }

    public static BoardObservation notConfigured() {
        return new BoardObservation(Status.NOT_CONFIGURED, 0f, null);
    }
}
