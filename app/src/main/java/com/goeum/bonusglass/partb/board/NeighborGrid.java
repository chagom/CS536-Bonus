package com.goeum.bonusglass.partb.board;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Bucket grid for "which holes are near this hole" queries. Hole detection yields a few
 * hundred points per frame; comparing all pairs costs ~100k distance checks per pass and was
 * the main per-frame cost. With cells as large as the search radius only the 3x3 surrounding
 * cells are visited. Pure Java.
 */
public final class NeighborGrid {
    public interface PairVisitor {
        /** Called once per unordered pair (i < j) closer than the radius. */
        void visit(int i, int j, double dx, double dy, double distance);
    }

    private final double[] xs, ys;
    private final double cell;
    private final Map<Long, List<Integer>> cells = new HashMap<>();

    public NeighborGrid(double[] xs, double[] ys, double cellSize) {
        this.xs = xs;
        this.ys = ys;
        this.cell = Math.max(1e-6, cellSize);
        for (int i = 0; i < xs.length; i++) {
            cells.computeIfAbsent(key(cellOf(xs[i]), cellOf(ys[i])), k -> new ArrayList<>()).add(i);
        }
    }

    public static NeighborGrid of(List<double[]> points, double cellSize) {
        double[] xs = new double[points.size()], ys = new double[points.size()];
        for (int i = 0; i < points.size(); i++) { xs[i] = points.get(i)[0]; ys[i] = points.get(i)[1]; }
        return new NeighborGrid(xs, ys, cellSize);
    }

    public int size() {
        return xs.length;
    }

    /** Visits every pair closer than {@code radius} (radius must not exceed the cell size). */
    public void forEachPairWithin(double radius, PairVisitor visitor) {
        for (int i = 0; i < xs.length; i++) {
            int cx = cellOf(xs[i]), cy = cellOf(ys[i]);
            for (int gx = cx - 1; gx <= cx + 1; gx++) {
                for (int gy = cy - 1; gy <= cy + 1; gy++) {
                    List<Integer> bucket = cells.get(key(gx, gy));
                    if (bucket == null) continue;
                    for (int j : bucket) {
                        if (j <= i) continue;
                        double dx = xs[j] - xs[i], dy = ys[j] - ys[i];
                        double distance = Math.hypot(dx, dy);
                        if (distance <= radius) visitor.visit(i, j, dx, dy, distance);
                    }
                }
            }
        }
    }

    /**
     * Distance from point i to its nearest other point, searching outward ring by ring up to
     * {@code maxRadius}; Double.MAX_VALUE when there is none that close.
     */
    public double nearestDistance(int i, double maxRadius) {
        int cx = cellOf(xs[i]), cy = cellOf(ys[i]);
        int rings = (int) Math.ceil(maxRadius / cell);
        double best = Double.MAX_VALUE;
        for (int ring = 0; ring <= rings; ring++) {
            for (int gx = cx - ring; gx <= cx + ring; gx++) {
                for (int gy = cy - ring; gy <= cy + ring; gy++) {
                    if (Math.max(Math.abs(gx - cx), Math.abs(gy - cy)) != ring) continue;
                    List<Integer> bucket = cells.get(key(gx, gy));
                    if (bucket == null) continue;
                    for (int j : bucket) {
                        if (j == i) continue;
                        best = Math.min(best, Math.hypot(xs[j] - xs[i], ys[j] - ys[i]));
                    }
                }
            }
            // Anything in a further ring is at least ring * cell away.
            if (best <= ring * cell) break;
        }
        return best <= maxRadius ? best : Double.MAX_VALUE;
    }

    /** Indices of points within {@code radius} of point i (radius at most one cell). */
    public List<Integer> neighbors(int i, double radius) {
        List<Integer> result = new ArrayList<>();
        int cx = cellOf(xs[i]), cy = cellOf(ys[i]);
        for (int gx = cx - 1; gx <= cx + 1; gx++) {
            for (int gy = cy - 1; gy <= cy + 1; gy++) {
                List<Integer> bucket = cells.get(key(gx, gy));
                if (bucket == null) continue;
                for (int j : bucket) {
                    if (j != i && Math.hypot(xs[j] - xs[i], ys[j] - ys[i]) <= radius) result.add(j);
                }
            }
        }
        return result;
    }

    private int cellOf(double v) {
        return (int) Math.floor(v / cell);
    }

    private static long key(int x, int y) {
        return ((long) x << 32) ^ (y & 0xffffffffL);
    }
}
