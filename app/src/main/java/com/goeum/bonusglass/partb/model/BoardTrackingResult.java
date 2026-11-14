package com.goeum.bonusglass.partb.model;

/**
 * Immutable result of one markerless planar-board tracking attempt.
 */
public final class BoardTrackingResult {
    public enum State {DETECTED, TRACKING, LOW_CONFIDENCE, LOST}

    public final State state;
    public final float confidence;
    /**
     * Quad around the detected hole grid; the wire detector's coordinate frame.
     */
    public final float[] boardCorners;
    /**
     * The whole board including the power rails, estimated from the terminal rows; may be null.
     */
    public final float[] outlineCorners;
    /**
     * True when the board is not visible (usually a hand over it) and its last pose is being
     * carried along with the head motion. Good for drawing, not for analysis.
     */
    public final boolean poseHeld;
    public final float[] regionCorners;
    public final float[] holeCenters;
    public final long processingTimeMs;
    public final String detail;

    public BoardTrackingResult(State state, float confidence, float[] boardCorners,
                               float[] regionCorners, float[] holeCenters,
                               long processingTimeMs, String detail) {
        this(state, confidence, boardCorners, null, regionCorners, holeCenters,
                processingTimeMs, detail, false);
    }

    public BoardTrackingResult(State state, float confidence, float[] boardCorners,
                               float[] outlineCorners, float[] regionCorners, float[] holeCenters,
                               long processingTimeMs, String detail, boolean poseHeld) {
        this.poseHeld = poseHeld;
        this.outlineCorners = outlineCorners == null ? null : outlineCorners.clone();
        this.state = state;
        this.confidence = confidence;
        this.boardCorners = boardCorners == null ? null : boardCorners.clone();
        this.regionCorners = regionCorners == null ? null : regionCorners.clone();
        this.holeCenters = holeCenters == null ? null : holeCenters.clone();
        this.processingTimeMs = processingTimeMs;
        this.detail = detail;
    }

    /**
     * The whole-board outline when known, otherwise the hole-grid quad.
     */
    public float[] outlineOrBoard() {
        return outlineCorners != null ? outlineCorners : boardCorners;
    }

    /**
     * Whether there is a pose to draw: a live one, or one held while the board is covered.
     */
    public boolean hasDisplayPose() {
        return (hasReliablePose() || poseHeld) && boardCorners != null;
    }

    public boolean hasReliablePose() {
        return (state == State.DETECTED || state == State.TRACKING)
                && boardCorners != null && regionCorners != null;
    }

    /**
     * A configurable rectangle in normalized breadboard-local coordinates.
     */
    public static final class BoardRegion {
        public final float left;
        public final float top;
        public final float right;
        public final float bottom;

        public BoardRegion(float left, float top, float right, float bottom) {
            if (left < 0f || top < 0f || right > 1f || bottom > 1f
                    || left >= right || top >= bottom) {
                throw new IllegalArgumentException("Invalid normalized board region");
            }
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
        }
    }
}
