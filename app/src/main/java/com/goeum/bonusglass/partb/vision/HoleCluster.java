package com.goeum.bonusglass.partb.vision;

import static com.goeum.bonusglass.partb.vision.PointMath.distance;
import static com.goeum.bonusglass.partb.vision.PointMath.gridOf;

import com.goeum.bonusglass.partb.board.NeighborGrid;

import org.opencv.core.Point;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** The board's holes: the largest group of hole candidates on a regular pitch. */
final class HoleCluster {
    static final int MIN_HOLES = 35;

    // wider chained the board to a nearby Arduino
    private static final double LINK_SPACINGS = 2.2;
    private static final int MIN_MERGE_GROUP = 8;   // rails and the center channel split the grid
    private static final double MERGE_DISTANCE_SPACINGS = 7.0;
    private static final double MIN_REGULARITY = .6;   // board pieces .7-1, an Arduino about .3
    private static final int MIN_CORNER_NEIGHBORS = 2;   // lone specks must not drag a corner
    // Pitch guesses among neighbor distances; a small, distant board needs a low one.
    private static final double[] SPACING_QUANTILES = {.5, .3, .15, .7};

    final List<Point> points;
    final double spacing;     // hole pitch in pixels
    final double spacingCv;   // spread of nearest-neighbor distances, relative

    private HoleCluster(List<Point> points, double spacing, double spacingCv) {
        this.points = points;
        this.spacing = spacing;
        this.spacingCv = spacingCv;
    }

    /** @return the largest regular cluster over several pitch guesses, or null */
    static HoleCluster largest(List<Point> points, int width, int height) {
        if (points.size() < MIN_HOLES) return null;

        double searchRadius = Math.min(width, height) * .08;
        NeighborGrid grid = gridOf(points, searchRadius / 4);
        List<Double> nearest = new ArrayList<>(points.size());

        for (int i = 0; i < points.size(); i++) {
            double d = grid.nearestDistance(i, searchRadius);

            if (d < searchRadius) nearest.add(d);
        }

        if (nearest.size() < MIN_HOLES) return null;

        Collections.sort(nearest);

        HoleCluster best = null;
        double tried = -1;

        for (double q : SPACING_QUANTILES) {
            double spacing = nearest.get((int) (q * (nearest.size() - 1)));

            if (spacing < 2.0 || spacing > Math.min(width, height) * .06) continue;

            if (tried > 0 && Math.abs(spacing / tried - 1) < .15) continue;

            tried = spacing;
            HoleCluster cluster = at(points, spacing);

            if (cluster != null && (best == null || cluster.points.size() > best.points.size()))
                best = cluster;
        }

        return best;
    }

    /** The points with at least two neighbors, so lone specks do not drag a corner. */
    List<Point> withoutIsolatedPoints() {
        double radius = spacing * 1.6;
        NeighborGrid grid = gridOf(points, radius);
        List<Point> kept = new ArrayList<>(points.size());

        for (int i = 0; i < points.size(); i++) {
            if (grid.neighbors(i, radius).size() >= MIN_CORNER_NEIGHBORS) kept.add(points.get(i));
        }

        return kept;
    }

    private static HoleCluster at(List<Point> points, double spacing) {
        double link = spacing * LINK_SPACINGS;
        List<List<Point>> groups = connectedGroups(points, link);

        // Only a regular group can be the board: a hand can leave the Arduino's points the largest.
        List<Point> seed = null;

        for (List<Point> group : groups) {
            if (group.size() >= MIN_MERGE_GROUP && (seed == null || group.size() > seed.size())
                    && regularity(group, spacing) >= MIN_REGULARITY) {
                seed = group;
            }
        }

        if (seed == null) return null;

        List<Point> board = mergeNearby(seed, groups, spacing * MERGE_DISTANCE_SPACINGS, spacing);

        if (board.size() < MIN_HOLES) return null;

        double sum = 0, sumSquares = 0;
        NeighborGrid grid = gridOf(board, spacing);

        for (int i = 0; i < board.size(); i++) {
            double d = grid.nearestDistance(i, link);

            if (d == Double.MAX_VALUE) d = link;

            sum += d;
            sumSquares += d * d;
        }

        double mean = sum / board.size();
        double variance = Math.max(0, sumSquares / board.size() - mean * mean);

        return new HoleCluster(board, spacing, Math.sqrt(variance) / Math.max(.001, mean));
    }

    /** Groups of points chained within the link distance, in discovery order. */
    private static List<List<Point>> connectedGroups(List<Point> points, double link) {
        NeighborGrid grid = gridOf(points, link);
        boolean[] visited = new boolean[points.size()];
        List<List<Point>> groups = new ArrayList<>();
        ArrayDeque<Integer> queue = new ArrayDeque<>();

        for (int start = 0; start < points.size(); start++) {
            if (visited[start]) continue;

            List<Point> group = new ArrayList<>();
            visited[start] = true;
            queue.add(start);

            while (!queue.isEmpty()) {
                int current = queue.removeFirst();
                group.add(points.get(current));

                for (int next : grid.neighbors(current, link)) {
                    if (!visited[next]) {
                        visited[next] = true;
                        queue.addLast(next);
                    }
                }
            }

            groups.add(group);
        }

        return groups;
    }

    /** Adds every other regular group within reach of the growing board. */
    private static List<Point> mergeNearby(List<Point> seed, List<List<Point>> groups, double reach,
                                           double spacing) {
        List<Point> merged = new ArrayList<>(seed);
        List<List<Point>> remaining = new ArrayList<>();

        for (List<Point> group : groups) {
            if (group != seed && group.size() >= MIN_MERGE_GROUP &&
                    regularity(group, spacing) >= MIN_REGULARITY)
                remaining.add(group);
        }

        boolean grew = true;

        while (grew) {
            grew = false;

            for (int i = remaining.size() - 1; i >= 0; i--) {
                if (minimumDistance(merged, remaining.get(i)) <= reach) {
                    merged.addAll(remaining.remove(i));
                    grew = true;
                }
            }
        }

        return merged;
    }

    /** Share of points whose nearest neighbor is .8 to 1.25 spacings away. */
    private static double regularity(List<Point> points, double spacing) {
        if (points.size() < 2) return 0;

        NeighborGrid grid = gridOf(points, spacing);
        int regular = 0;

        for (int i = 0; i < points.size(); i++) {
            double d = grid.nearestDistance(i, spacing * 1.5);

            if (d > spacing * .8 && d < spacing * 1.25) regular++;
        }

        return regular / (double) points.size();
    }

    private static double minimumDistance(List<Point> first, List<Point> second) {
        double[] a = bounds(first), b = bounds(second);
        double gapX = Math.max(0, Math.max(a[0] - b[2], b[0] - a[2]));
        double gapY = Math.max(0, Math.max(a[1] - b[3], b[1] - a[3]));
        double boxGap = Math.hypot(gapX, gapY);
        double best = Double.MAX_VALUE;

        for (Point p : first) {
            if (p.x < b[0] - best - 1 && boxGap > 0) continue;

            for (Point q : second) best = Math.min(best, distance(p, q));
        }

        return best;
    }

    /** {minX, minY, maxX, maxY} */
    private static double[] bounds(List<Point> points) {
        double[] box = {Double.MAX_VALUE, Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE};

        for (Point p : points) {
            box[0] = Math.min(box[0], p.x);
            box[1] = Math.min(box[1], p.y);
            box[2] = Math.max(box[2], p.x);
            box[3] = Math.max(box[3], p.y);
        }

        return box;
    }
}
