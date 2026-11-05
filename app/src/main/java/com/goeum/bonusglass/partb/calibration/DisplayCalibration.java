package com.goeum.bonusglass.partb.calibration;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Maps camera-frame coordinates (0..1 of the unrotated video frame) to one eye's display
 * coordinates (0..1 of that eye's half of the glasses screen).
 *
 * The board lies on the desk at a roughly constant distance while seated, so one 2D transform
 * per eye registers the overlay with the real board. It is fitted from pairs collected by
 * asking the wearer to place a displayed cross over the middle of the board.
 */
public final class DisplayCalibration {
    public static final int MIN_POINTS = 4;

    private final double[] h;

    private DisplayCalibration(double[] h) {
        this.h = h;
    }

    /**
     * Like {@link #fit(List, List)}, for coordinates normalized to frames that are not square:
     * aspect = width / height of the camera frame and of one eye's display area. The fit runs
     * in proportional units so a rotation does not get squashed.
     */
    public static DisplayCalibration fit(List<float[]> cameraPoints, List<float[]> displayPoints,
                                         float cameraAspect, float displayAspect) {
        List<float[]> camera = new java.util.ArrayList<>(), display = new java.util.ArrayList<>();
        for (float[] p : cameraPoints) camera.add(new float[]{p[0] * cameraAspect, p[1]});
        for (float[] p : displayPoints) display.add(new float[]{p[0] * displayAspect, p[1]});
        DisplayCalibration proportional = fit(camera, display);
        if (proportional == null) return null;
        double[] h = proportional.h.clone();
        h[0] = h[0] * cameraAspect / displayAspect;
        h[1] = h[1] / displayAspect;
        h[2] = h[2] / displayAspect;
        h[3] = h[3] * cameraAspect;
        return new DisplayCalibration(h);
    }

    /**
     * Least-squares similarity transform (uniform scale, rotation, translation, optionally a
     * mirror) from camera points to display points. The camera and the eye are both fixed to
     * the glasses, so this is all the registration needs; a full homography fitted to a few
     * hand-aligned points bends wildly away from them. Returns null for fewer than four pairs
     * or points that do not spread out.
     */
    public static DisplayCalibration fit(List<float[]> cameraPoints, List<float[]> displayPoints) {
        int n = cameraPoints.size();
        if (n < MIN_POINTS || displayPoints.size() != n) return null;
        double cx = 0, cy = 0, dx = 0, dy = 0;
        for (int i = 0; i < n; i++) {
            cx += cameraPoints.get(i)[0] / n;
            cy += cameraPoints.get(i)[1] / n;
            dx += displayPoints.get(i)[0] / n;
            dy += displayPoints.get(i)[1] / n;
        }
        double spread = 0, sxx = 0, sxy = 0, syx = 0, syy = 0;
        for (int i = 0; i < n; i++) {
            double x = cameraPoints.get(i)[0] - cx, y = cameraPoints.get(i)[1] - cy;
            double u = displayPoints.get(i)[0] - dx, v = displayPoints.get(i)[1] - dy;
            spread += x * x + y * y;
            sxx += x * u; sxy += x * v; syx += y * u; syy += y * v;
        }
        if (spread < 1e-8 || isCollinear(cameraPoints, cx, cy)) return null;

        // Rotation+scale: u = a x - b y, v = b x + a y.  Mirrored: u = a x + b y, v = b x - a y.
        double[][] candidates = {
                {(sxx + syy) / spread, (sxy - syx) / spread, 1},
                {(sxx - syy) / spread, (sxy + syx) / spread, -1}};
        DisplayCalibration best = null;
        double bestError = Double.MAX_VALUE;
        for (double[] c : candidates) {
            double a = c[0], b = c[1], mirror = c[2];
            double[] h = mirror > 0
                    ? new double[]{a, -b, 0, b, a, 0, 0, 0, 1}
                    : new double[]{a, b, 0, b, -a, 0, 0, 0, 1};
            h[2] = dx - (h[0] * cx + h[1] * cy);
            h[5] = dy - (h[3] * cx + h[4] * cy);
            DisplayCalibration candidate = new DisplayCalibration(h);
            double error = candidate.rmsError(cameraPoints, displayPoints);
            if (error < bestError) {
                bestError = error;
                best = candidate;
            }
        }
        return best;
    }

    private static boolean isCollinear(List<float[]> points, double cx, double cy) {
        double xx = 0, xy = 0, yy = 0;
        for (float[] p : points) {
            double x = p[0] - cx, y = p[1] - cy;
            xx += x * x; xy += x * y; yy += y * y;
        }
        double trace = xx + yy, det = xx * yy - xy * xy;
        double smallest = trace / 2 - Math.sqrt(Math.max(0, trace * trace / 4 - det));
        return smallest < trace * 1e-3;
    }

    /** Camera point (normalized frame) seen at a display point; the inverse of {@link #map}. */
    public float[] cameraPoint(float u, float v) {
        double a = h[0], b = h[1], c = h[2], d = h[3], e = h[4], f = h[5];
        double det = a * e - b * d;
        double x = (e * (u - c) - b * (v - f)) / det;
        double y = (a * (v - f) - d * (u - c)) / det;
        return new float[]{(float) x, (float) y};
    }

    /**
     * The same registration after the camera's digital zoom changed: old frame coordinates are
     * {@code scale * new + offset} (per axis), so the map is composed with that change.
     */
    public DisplayCalibration forNewCameraWindow(double scaleX, double scaleY, double offsetX, double offsetY) {
        double[] m = {scaleX, 0, offsetX, 0, scaleY, offsetY, 0, 0, 1};
        double[] out = new double[9];
        for (int r = 0; r < 3; r++)
            for (int c = 0; c < 3; c++)
                for (int k = 0; k < 3; k++) out[r * 3 + c] += h[r * 3 + k] * m[k * 3 + c];
        for (int i = 0; i < 9; i++) out[i] /= out[8];
        return new DisplayCalibration(out);
    }

    /** Maps a camera point to display coordinates. */
    public float[] map(float x, float y) {
        double w = h[6] * x + h[7] * y + h[8];
        return new float[]{(float) ((h[0] * x + h[1] * y + h[2]) / w),
                (float) ((h[3] * x + h[4] * y + h[5]) / w)};
    }

    /** Maps x0,y0,x1,y1,... camera points to display coordinates. */
    public float[] mapAll(float[] points) {
        float[] mapped = new float[points.length];
        for (int i = 0; i + 1 < points.length; i += 2) {
            float[] point = map(points[i], points[i + 1]);
            mapped[i] = point[0];
            mapped[i + 1] = point[1];
        }
        return mapped;
    }

    /** Root-mean-square display error over the fitted pairs, in display units. */
    public double rmsError(List<float[]> cameraPoints, List<float[]> displayPoints) {
        double sum = 0;
        for (int i = 0; i < cameraPoints.size(); i++) {
            float[] mapped = map(cameraPoints.get(i)[0], cameraPoints.get(i)[1]);
            double dx = mapped[0] - displayPoints.get(i)[0], dy = mapped[1] - displayPoints.get(i)[1];
            sum += dx * dx + dy * dy;
        }
        return Math.sqrt(sum / Math.max(1, cameraPoints.size()));
    }

    public String serialize() {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < 9; i++) {
            if (i > 0) text.append(',');
            text.append(String.format(Locale.US, "%.10g", h[i]));
        }
        return text.toString();
    }

    public static DisplayCalibration parse(String text) {
        if (text == null) return null;
        String[] parts = text.split(",");
        if (parts.length != 9) return null;
        double[] values = new double[9];
        try {
            for (int i = 0; i < 9; i++) values[i] = Double.parseDouble(parts[i]);
        } catch (NumberFormatException error) {
            return null;
        }
        return new DisplayCalibration(values);
    }




    /** Calibration targets shown to the wearer, spread over the eye's display. */
    public static List<float[]> targets() {
        List<float[]> targets = new ArrayList<>();
        targets.add(new float[]{.5f, .5f});
        targets.add(new float[]{.25f, .3f});
        targets.add(new float[]{.75f, .3f});
        targets.add(new float[]{.75f, .7f});
        targets.add(new float[]{.25f, .7f});
        return targets;
    }
}
