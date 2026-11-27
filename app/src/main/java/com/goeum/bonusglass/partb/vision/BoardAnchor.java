package com.goeum.bonusglass.partb.vision;

/** Points pinned to the board quad, so they follow it while the hole grid is lost. */
public final class BoardAnchor {
    private BoardAnchor() {
    }

    /** Frame points as x,y pairs into the board's unit square, or null. */
    public static float[] toBoard(float[] board, float[] points) {
        double[] h = board == null ? null : Quad.homography(board);

        if (h == null || points == null) return null;

        float[] out = new float[points.length];

        for (int i = 0; i < points.length; i += 2) {
            double u = points[i], v = points[i + 1];

            // Solve h(x, y) = (u, v) for x and y.
            double a = h[0] - u * h[6], b = h[1] - u * h[7], c = u - h[2];
            double d = h[3] - v * h[6], e = h[4] - v * h[7], f = v - h[5];
            double det = a * e - b * d;

            if (Math.abs(det) < 1e-12) return null;

            out[i] = (float) ((c * e - b * f) / det);
            out[i + 1] = (float) ((a * f - c * d) / det);
        }

        return out;
    }

    /** Unit-square points back into the frame through the board's current corners, or null. */
    public static float[] toFrame(float[] board, float[] unit) {
        double[] h = board == null ? null : Quad.homography(board);

        if (h == null || unit == null) return null;

        float[] out = new float[unit.length];

        for (int i = 0; i < unit.length; i += 2) {
            double x = unit[i], y = unit[i + 1], w = h[6] * x + h[7] * y + 1;
            out[i] = (float) ((h[0] * x + h[1] * y + h[2]) / w);
            out[i + 1] = (float) ((h[3] * x + h[4] * y + h[5]) / w);
        }

        return out;
    }
}
