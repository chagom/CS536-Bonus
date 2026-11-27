package com.goeum.bonusglass.partb.vision;

import static com.goeum.bonusglass.partb.vision.PointMath.gridOf;
import static com.goeum.bonusglass.partb.vision.PointMath.mean;
import static com.goeum.bonusglass.partb.vision.PointMath.principalAngle;

import org.opencv.core.Point;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Whole-board outline with the rails, scaled from rows A-J. */
final class BoardOutline {
    // Half and full-size boards are 1.95x the A-J span wide, 1.10x the columns long.
    private static final double ACROSS_RATIO = 1.95;
    private static final double ALONG_RATIO = 1.10;
    private static final float TERMINAL_ROW_FILL = .45f;
    private static final int MIN_TERMINAL_ROWS = 6;
    // Rows A-E and F-J in pitches; the center channel spans three.
    private static final double[] TERMINAL_ROW_PATTERN = {0, 1, 2, 3, 4, 7, 8, 9, 10, 11};

    final float[] corners;   // normalized, clockwise from top-left; null when not found
    final String reason;     // "ok", or why not, for the log

    private BoardOutline(float[] corners, String reason) {
        this.corners = corners;
        this.reason = reason;
    }

    private static BoardOutline failed(String reason) {
        return new BoardOutline(null, reason);
    }

    static BoardOutline fit(List<Point> points, double spacing, int width, int height) {
        if (points.size() < HoleCluster.MIN_HOLES) return failed("few holes");

        double[] directions = gridDirections(points, spacing);

        if (directions == null) return failed("no grid directions");

        double[] mean = mean(points);
        double[][] axes = {{Math.cos(directions[0]), Math.sin(directions[0])},
                {Math.cos(directions[1]), Math.sin(directions[1])}};
        double[][] coords = toGrid(points, mean, axes);

        if (coords == null) return failed("parallel axes");

        if (extent(coords, 0) < extent(coords, 1)) {   // rows along the longer extent
            double[] swap = axes[0];
            axes[0] = axes[1];
            axes[1] = swap;
            coords = toGrid(points, mean, axes);
        }

        // Row axis points right, column axis down.
        if (axes[0][0] < 0) flip(axes[0], coords, 0);

        if (axes[1][1] < 0) flip(axes[1], coords, 1);

        double rowPitch = pitchAlong(points, axes[1], spacing);
        List<Double> centers = terminalRowCenters(points, coords, axes[0], spacing, rowPitch);
        double[] rows = fitTerminalRows(centers, rowPitch);

        if (rows == null) {
            StringBuilder found = new StringBuilder();

            for (double c : centers) found.append(String.format(Locale.US, "%.1f ", c / rowPitch));

            return failed(String.format(Locale.US, "no A-J pattern: pitch=%.1f rows(pitches)=%s",
                    rowPitch, found.toString().trim()));
        }

        double rowA = rows[0], rowJ = rows[1];
        List<Double> along = new ArrayList<>();

        for (double[] c : coords) {
            if (c[1] >= rowA - rowPitch * .5 && c[1] <= rowJ + rowPitch * .5) along.add(c[0]);
        }

        if (along.size() < HoleCluster.MIN_HOLES) return failed("few terminal holes");

        Collections.sort(along);
        int trim = (int) Math.floor(along.size() * .01);
        double a0 = along.get(trim), a1 = along.get(along.size() - 1 - trim);

        double centerB = (rowA + rowJ) / 2, halfB = (rowJ - rowA) * ACROSS_RATIO / 2;
        double centerA = (a0 + a1) / 2, halfA = (a1 - a0) * ALONG_RATIO / 2;
        double[][] ab = {{centerA - halfA, centerB - halfB}, {centerA + halfA, centerB - halfB},
                {centerA + halfA, centerB + halfB}, {centerA - halfA, centerB + halfB}};
        float[] corners = new float[8];

        for (int i = 0; i < 4; i++) {
            corners[i * 2] = (float) ((mean[0] + ab[i][0] * axes[0][0] + ab[i][1] * axes[1][0]) /
                    width);
            corners[i * 2 + 1] = (float) (
                    (mean[1] + ab[i][0] * axes[0][1] + ab[i][1] * axes[1][1]) / height);
        }

        return new BoardOutline(corners, "ok");
    }

    /** Across-row positions of well-filled rows. */
    private static List<Double> terminalRowCenters(List<Point> points, double[][] coords,
                                                   double[] rowAxis,
                                                   double spacing, double rowPitch) {
        int n = points.size();
        double reach = spacing * 1.45, minAlignment = Math.cos(Math.toRadians(18));
        int[] parent = new int[n];

        for (int i = 0; i < n; i++) parent[i] = i;

        gridOf(points, reach).forEachPairWithin(reach, (i, j, dx, dy, length) -> {
            if (length < 1e-6 ||
                    Math.abs(dx * rowAxis[0] + dy * rowAxis[1]) / length < minAlignment)
                return;

            parent[root(parent, i)] = root(parent, j);
        });
        Map<Integer, List<Integer>> chains = new HashMap<>();

        for (int i = 0; i < n; i++)
            chains.computeIfAbsent(root(parent, i), k -> new ArrayList<>()).add(i);

        List<double[]> chainRows = new ArrayList<>();   // {center, count}

        for (List<Integer> chain : chains.values()) {
            if (chain.size() < 3) continue;

            double center = 0;

            for (int i : chain) center += coords[i][1] / chain.size();

            chainRows.add(new double[]{center, chain.size()});
        }

        chainRows.sort((x, y) -> Double.compare(x[0], y[0]));
        List<double[]> rows = new ArrayList<>();

        for (double[] row : chainRows) {
            double[] last = rows.isEmpty() ? null : rows.get(rows.size() - 1);

            if (last != null && row[0] - last[0] < rowPitch * .4) {
                last[0] = (last[0] * last[1] + row[0] * row[1]) / (last[1] + row[1]);
                last[1] += row[1];
            } else {
                rows.add(row.clone());
            }
        }

        double fullest = 0;

        for (double[] row : rows) fullest = Math.max(fullest, row[1]);

        List<Double> centers = new ArrayList<>();

        for (double[] row : rows) if (row[1] >= fullest * TERMINAL_ROW_FILL) centers.add(row[0]);

        return centers;
    }

    /** Fits row centers to the A-J pattern, pitch within ±18%. @return {rowA, rowJ}, or null */
    private static double[] fitTerminalRows(List<Double> centers, double pitch) {
        if (centers.size() < MIN_TERMINAL_ROWS) return null;

        int bestMatches = 0;
        double bestError = Double.MAX_VALUE, bestOffset = 0, bestScale = pitch;

        for (double factor = .82; factor <= 1.18; factor += .03) {
            double scale = pitch * factor;

            for (double center : centers) {
                for (double slot : TERMINAL_ROW_PATTERN) {
                    double offset = center - slot * scale;
                    int matches = 0;
                    double error = 0;

                    for (double expected : TERMINAL_ROW_PATTERN) {
                        double target = offset + expected * scale, nearest = Double.MAX_VALUE;

                        for (double c : centers) nearest = Math.min(nearest, Math.abs(c - target));

                        if (nearest < scale * .3) {
                            matches++;
                            error += nearest;
                        }
                    }

                    if (matches > bestMatches || (matches == bestMatches && error < bestError)) {
                        bestMatches = matches;
                        bestError = error;
                        bestOffset = offset;
                        bestScale = scale;
                    }
                }
            }
        }

        if (bestMatches < MIN_TERMINAL_ROWS) return null;

        double last = TERMINAL_ROW_PATTERN[TERMINAL_ROW_PATTERN.length - 1];
        return new double[]{bestOffset, bestOffset + last * bestScale};
    }

    /** Row and column directions (radians), or null. */
    private static double[] gridDirections(List<Point> points, double spacing) {
        int longAxis = (int) Math.round(Math.toDegrees(principalAngle(points, mean(points))));
        longAxis = ((longAxis % 180) + 180) % 180;

        double reach = spacing * 1.4;   // inside the diagonal distance
        double[] histogram = new double[180];
        gridOf(points, reach).forEachPairWithin(reach, (i, j, dx, dy, length) -> {
            double degrees = Math.toDegrees(Math.atan2(dy, dx));

            if (degrees < 0) degrees += 180;

            histogram[(int) degrees % 180] += 1;
        });
        double[] smoothed = new double[180];

        for (int d = 0; d < 180; d++) {
            for (int k = -2; k <= 2; k++) smoothed[d] += histogram[(d + k + 180) % 180];
        }

        int row = -1;

        for (int d = 0; d < 180; d++) {
            if (angleGap(d, longAxis) > 25) continue;

            if (row < 0 || smoothed[d] > smoothed[row]) row = d;
        }

        if (row < 0 || smoothed[row] <= 0) return null;

        int column = -1;

        for (int d = 0; d < 180; d++) {
            if (angleGap(d, row) < 60) continue;

            if (column < 0 || smoothed[d] > smoothed[column]) column = d;
        }

        double columnDegrees = column >= 0 && smoothed[column] >= smoothed[row] * .15
                ? column + .5 : row + 90.5;
        return new double[]{Math.toRadians(row + .5), Math.toRadians(columnDegrees)};
    }

    /** Median distance between neighbors along a direction. */
    private static double pitchAlong(List<Point> points, double[] axis, double spacing) {
        List<Double> lengths = new ArrayList<>();
        double reach = spacing * 1.7, minAlignment = Math.cos(Math.toRadians(12));
        gridOf(points, reach).forEachPairWithin(reach, (i, j, dx, dy, length) -> {
            if (length > 1e-6 && Math.abs(dx * axis[0] + dy * axis[1]) / length > minAlignment) {
                lengths.add(length);
            }
        });

        if (lengths.isEmpty()) return spacing;

        Collections.sort(lengths);
        return lengths.get(lengths.size() / 2);
    }

    /** (a, b) with p - mean = a*axis0 + b*axis1, or null for nearly parallel axes. */
    private static double[][] toGrid(List<Point> points, double[] mean, double[][] axes) {
        double det = axes[0][0] * axes[1][1] - axes[1][0] * axes[0][1];

        if (Math.abs(det) < .2) return null;

        double[][] coords = new double[points.size()][2];

        for (int i = 0; i < points.size(); i++) {
            double dx = points.get(i).x - mean[0], dy = points.get(i).y - mean[1];
            coords[i][0] = (dx * axes[1][1] - dy * axes[1][0]) / det;
            coords[i][1] = (axes[0][0] * dy - axes[0][1] * dx) / det;
        }

        return coords;
    }

    private static double extent(double[][] coords, int column) {
        double[] values = new double[coords.length];

        for (int i = 0; i < coords.length; i++) values[i] = coords[i][column];

        Arrays.sort(values);
        int trim = (int) Math.floor(values.length * .02);
        return values[values.length - 1 - trim] - values[trim];
    }

    /** Reverses one axis and the matching grid coordinate. */
    private static void flip(double[] axis, double[][] coords, int column) {
        axis[0] = -axis[0];
        axis[1] = -axis[1];

        for (double[] c : coords) c[column] = -c[column];
    }

    private static int root(int[] parent, int i) {
        while (parent[i] != i) {
            parent[i] = parent[parent[i]];
            i = parent[i];
        }

        return i;
    }

    private static int angleGap(int a, int b) {
        int gap = Math.abs(a - b) % 180;
        return Math.min(gap, 180 - gap);
    }
}
