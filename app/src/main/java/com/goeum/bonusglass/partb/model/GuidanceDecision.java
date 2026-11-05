package com.goeum.bonusglass.partb.model;

/** A frame-linked instruction ready to send back to the glasses overlay. */
public final class GuidanceDecision {
    public final long frameId;
    public final long sourceTimestampNs;
    public final int level;
    public final String message;
    public final float[] normalizedTarget;

    public GuidanceDecision(long frameId, long sourceTimestampNs, int level,
                            String message, float[] normalizedTarget) {
        this.frameId = frameId;
        this.sourceTimestampNs = sourceTimestampNs;
        this.level = level;
        this.message = message;
        this.normalizedTarget = normalizedTarget;
    }

    public static GuidanceDecision none(long frameId, long timestampNs, String reason) {
        return new GuidanceDecision(frameId, timestampNs, 0, reason, null);
    }
}
