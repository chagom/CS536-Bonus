package com.goeum.bonusglass.partb.vision;

import com.goeum.bonusglass.partb.board.NeighborGrid;

import org.opencv.core.Point;

import java.util.List;

/** Small helpers for point sets in frame pixels. */
final class PointMath {
    private PointMath() {
    }

    static NeighborGrid gridOf(List<Point> points, double cell) {
        double[] xs = new double[points.size()], ys = new double[points.size()];

        for (int i = 0; i < points.size(); i++) {
            xs[i] = points.get(i).x;
            ys[i] = points.get(i).y;
        }

        return new NeighborGrid(xs, ys, cell);
    }

    static double[] mean(List<Point> points) {
        int n = points.size();
        double mx = 0, my = 0;

        for (Point p : points) {
            mx += p.x / n;
            my += p.y / n;
        }

        return new double[]{mx, my};
    }

    /** Angle (radians) of the points' long axis. */
    static double principalAngle(List<Point> points, double[] mean) {
        double xx = 0, xy = 0, yy = 0;

        for (Point p : points) {
            double dx = p.x - mean[0], dy = p.y - mean[1];
            xx += dx * dx;
            xy += dx * dy;
            yy += dy * dy;
        }

        return .5 * Math.atan2(2 * xy, xx - yy);
    }

    static double distance(Point a, Point b) {
        return Math.hypot(a.x - b.x, a.y - b.y);
    }
}
