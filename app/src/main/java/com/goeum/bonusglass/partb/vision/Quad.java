package com.goeum.bonusglass.partb.vision;

import static com.goeum.bonusglass.partb.vision.PointMath.mean;
import static com.goeum.bonusglass.partb.vision.PointMath.principalAngle;

import org.opencv.core.Point;

import java.util.Arrays;
import java.util.List;

/** Four corners as {x0, y0, ... x3, y3}, normalized to the frame, clockwise from top-left. */
final class Quad {
    private Quad() {
    }

    /** Rotated rectangle around the points, long side first, or null. */
    static float[] around(List<Point> points, int width, int height) {
        int n = points.size();

        if (n < 4) return extremeCorners(points, width, height);

        double[] mean = mean(points);
        double angle = principalAngle(points, mean);
        double ux = Math.cos(angle), uy = Math.sin(angle);

        if (ux < 0) {
            ux = -ux;
            uy = -uy;
        }

        double vx = -uy, vy = ux;   // u turned a quarter clockwise on screen
        double[] along = new double[n], across = new double[n];

        for (int i = 0; i < n; i++) {
            double dx = points.get(i).x - mean[0], dy = points.get(i).y - mean[1];
            along[i] = dx * ux + dy * uy;
            across[i] = dx * vx + dy * vy;
        }

        Arrays.sort(along);
        Arrays.sort(across);

        int low = (int) Math.floor(n * .01), high = n - 1 - low;
        double u0 = along[low], u1 = along[high], v0 = across[low], v1 = across[high];
        double padU = (u1 - u0) * .04, padV = (v1 - v0) * .04;

        u0 -= padU;
        u1 += padU;
        v0 -= padV;
        v1 += padV;
        double[][] uv = u1 - u0 >= v1 - v0
                ? new double[][]{{u0, v0}, {u1, v0}, {u1, v1}, {u0, v1}}
                : new double[][]{{u0, v1}, {u0, v0}, {u1, v0}, {u1, v1}};
        float[] corners = new float[8];

        for (int i = 0; i < 4; i++) {
            corners[i * 2] = (float) ((mean[0] + uv[i][0] * ux + uv[i][1] * vx) / width);
            corners[i * 2 + 1] = (float) ((mean[1] + uv[i][0] * uy + uv[i][1] * vy) / height);
        }

        return area(corners) > .001f ? corners : null;
    }

    /** Fallback from the extreme points, expanded 8%. */
    private static float[] extremeCorners(List<Point> points, int width, int height) {
        Point topLeft = null, topRight = null, bottomRight = null, bottomLeft = null;
        double minSum = Double.MAX_VALUE, maxSum = -Double.MAX_VALUE;
        double minDiff = Double.MAX_VALUE, maxDiff = -Double.MAX_VALUE;

        for (Point point : points) {
            double sum = point.x + point.y, diff = point.x - point.y;

            if (sum < minSum) {
                minSum = sum;
                topLeft = point;
            }

            if (sum > maxSum) {
                maxSum = sum;
                bottomRight = point;
            }

            if (diff > maxDiff) {
                maxDiff = diff;
                topRight = point;
            }

            if (diff < minDiff) {
                minDiff = diff;
                bottomLeft = point;
            }
        }

        if (topLeft == null) return null;

        Point[] ordered = {topLeft, topRight, bottomRight, bottomLeft};
        double centerX = 0, centerY = 0;

        for (Point point : ordered) {
            centerX += point.x / 4.0;
            centerY += point.y / 4.0;
        }

        float[] corners = new float[8];

        for (int i = 0; i < 4; i++) {
            corners[i * 2] = (float) ((centerX + (ordered[i].x - centerX) * 1.08) / width);
            corners[i * 2 + 1] = (float) ((centerY + (ordered[i].y - centerY) * 1.08) / height);
        }

        return area(corners) > .001f ? corners : null;
    }

    /** Homography from the unit square to the corners (Gaussian elimination), or null. */
    static double[] homography(float[] corners) {
        double[][] matrix = new double[8][9];
        double[] sx = {0, 1, 1, 0}, sy = {0, 0, 1, 1};

        for (int i = 0; i < 4; i++) {
            double x = sx[i], y = sy[i], u = corners[i * 2], v = corners[i * 2 + 1];
            matrix[i * 2] = new double[]{x, y, 1, 0, 0, 0, -u * x, -u * y, u};
            matrix[i * 2 + 1] = new double[]{0, 0, 0, x, y, 1, -v * x, -v * y, v};
        }

        for (int column = 0; column < 8; column++) {
            int pivot = column;

            for (int row = column + 1; row < 8; row++) {
                if (Math.abs(matrix[row][column]) > Math.abs(matrix[pivot][column])) pivot = row;
            }

            if (Math.abs(matrix[pivot][column]) < 1e-9) return null;

            double[] swap = matrix[column];
            matrix[column] = matrix[pivot];
            matrix[pivot] = swap;

            double divisor = matrix[column][column];

            for (int item = column; item < 9; item++) matrix[column][item] /= divisor;

            for (int row = 0; row < 8; row++) {
                if (row == column) continue;

                double factor = matrix[row][column];

                for (int item = column; item < 9; item++)
                    matrix[row][item] -= factor * matrix[column][item];
            }
        }

        double[] h = new double[8];

        for (int row = 0; row < 8; row++) h[row] = matrix[row][8];

        return h;
    }

    static float[] center(float[] corners) {
        return new float[]{(corners[0] + corners[2] + corners[4] + corners[6]) / 4,
                (corners[1] + corners[3] + corners[5] + corners[7]) / 4};
    }

    /** The four unit-square points mapped through the homography. */
    static float[] project(double[] h, float[] source) {
        float[] result = new float[8];

        for (int point = 0; point < 4; point++) {
            double x = source[point * 2], y = source[point * 2 + 1];
            double denominator = h[6] * x + h[7] * y + 1.0;

            result[point * 2] = (float) ((h[0] * x + h[1] * y + h[2]) / denominator);
            result[point * 2 + 1] = (float) ((h[3] * x + h[4] * y + h[5]) / denominator);
        }

        return result;
    }

    static void translate(float[] corners, float[] shift) {
        if (corners == null) return;

        for (int i = 0; i < 4; i++) {
            corners[i * 2] += shift[0];
            corners[i * 2 + 1] += shift[1];
        }
    }

    /** {longer, shorter} mean length of the two pairs of opposite sides. */
    static float[] sides(float[] q) {
        float first = (distance(q, 0, 1) + distance(q, 2, 3)) / 2;
        float second = (distance(q, 1, 2) + distance(q, 3, 0)) / 2;
        return new float[]{Math.max(first, second), Math.min(first, second)};
    }

    static float area(float[] corners) {
        double area = 0;

        for (int i = 0; i < 4; i++) {
            int next = (i + 1) % 4;
            area += corners[i * 2] * corners[next * 2 + 1] - corners[next * 2] * corners[i * 2 + 1];
        }

        return (float) Math.abs(area * .5);
    }

    /** Reorders the corners in place to best match the previous ones, either winding. */
    static void alignOrder(float[] corners, float[] previous) {
        int bestShift = 0, bestStep = 1;
        double bestCost = Double.MAX_VALUE;

        // A flipped winding blends opposite corners and squashes the quad.
        for (int step = 1; step <= 3; step += 2) {
            for (int shift = 0; shift < 4; shift++) {
                double cost = 0;

                for (int i = 0; i < 4; i++) {
                    int j = (shift + i * step) % 4;
                    cost += Math.hypot(corners[j * 2] - previous[i * 2],
                            corners[j * 2 + 1] - previous[i * 2 + 1]);
                }

                if (cost < bestCost) {
                    bestCost = cost;
                    bestShift = shift;
                    bestStep = step;
                }
            }
        }

        if (bestShift == 0 && bestStep == 1) return;

        float[] copy = corners.clone();

        for (int i = 0; i < 4; i++) {
            int j = (bestShift + i * bestStep) % 4;
            corners[i * 2] = copy[j * 2];
            corners[i * 2 + 1] = copy[j * 2 + 1];
        }
    }

    private static float distance(float[] corners, int first, int second) {
        float dx = corners[first * 2] - corners[second * 2];
        float dy = corners[first * 2 + 1] - corners[second * 2 + 1];

        return (float) Math.sqrt(dx * dx + dy * dy);
    }
}
