package com.goeum.bonusglass.partb.model;

/** A configurable rectangle in normalized breadboard-local coordinates. */
public final class BoardRegion {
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
