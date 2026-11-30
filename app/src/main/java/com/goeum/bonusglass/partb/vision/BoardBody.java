package com.goeum.bonusglass.partb.vision;

import android.graphics.Bitmap;

import org.opencv.android.Utils;
import org.opencv.core.Core;
import org.opencv.core.Mat;
import org.opencv.core.Point;
import org.opencv.core.Rect;
import org.opencv.core.Scalar;
import org.opencv.core.Size;
import org.opencv.imgproc.Imgproc;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * Where the board is while its holes are too small for a regular grid: the densest patch of
 * hole-like dots on a light, grey surface. Enough to zoom in on, not to read the board.
 */
public final class BoardBody {
    private static final int MAX_WIDTH = 1280;
    private static final int CELLS_ACROSS = 48;
    private static final int DENSE = 3;   // hole blobs in one cell
    private static final int MIN_CELLS = 3, MIN_HOLES = 20;
    private static final double MIN_AREA = .002, MAX_AREA = .25;   // of the frame
    private static final double MAX_SATURATION = 70;

    private BoardBody() {
    }

    /** Corners (0..1, clockwise from top-left) of the most board-like patch, or null. */
    public static float[] find(Bitmap frame) {
        double scale = Math.min(1.0, MAX_WIDTH / (double) frame.getWidth());
        int width = Math.max(1, (int) Math.round(frame.getWidth() * scale));
        int height = Math.max(1, (int) Math.round(frame.getHeight() * scale));
        List<Point> holes = HoleFinder.find(frame, width, height);

        int cell = Math.max(8, width / CELLS_ACROSS);
        int cols = (width + cell - 1) / cell, rows = (height + cell - 1) / cell;
        List<List<Point>> cells = new ArrayList<>();

        for (int i = 0; i < cols * rows; i++) cells.add(new ArrayList<>());

        for (Point p : holes) {
            int c = Math.min(cols - 1, (int) (p.x / cell));
            int r = Math.min(rows - 1, (int) (p.y / cell));
            cells.get(r * cols + c).add(p);
        }

        Mat hsv = lightHsv(frame, cols, rows);
        double sceneValue = Core.mean(hsv).val[2];
        boolean[] seen = new boolean[cols * rows];
        List<Point> best = null;

        try {
            for (int start = 0; start < cols * rows; start++) {
                if (seen[start] || cells.get(start).size() < DENSE) continue;

                List<Point> points = new ArrayList<>();
                int count = grow(start, cols, rows, cells, seen, points);

                if (count < MIN_CELLS || points.size() < MIN_HOLES) continue;

                if (best != null && points.size() <= best.size()) continue;

                float[] quad = Quad.around(points, width, height);

                if (quad != null && boardLike(quad, hsv, sceneValue)) best = points;
            }
        } finally {
            hsv.release();
        }

        return best == null ? null : Quad.around(best, width, height);
    }

    /** Dense cells joined to start (8-neighbours); their holes go into points. */
    private static int grow(int start, int cols, int rows, List<List<Point>> cells,
                            boolean[] seen, List<Point> points) {
        ArrayDeque<Integer> queue = new ArrayDeque<>();
        queue.add(start);
        seen[start] = true;
        int count = 0;

        while (!queue.isEmpty()) {
            int at = queue.poll(), c = at % cols, r = at / cols;
            count++;
            points.addAll(cells.get(at));

            for (int dr = -1; dr <= 1; dr++) {
                for (int dc = -1; dc <= 1; dc++) {
                    int nc = c + dc, nr = r + dr, next = nr * cols + nc;

                    if (nc < 0 || nr < 0 || nc >= cols || nr >= rows || seen[next]) continue;

                    if (cells.get(next).size() < DENSE) continue;

                    seen[next] = true;
                    queue.add(next);
                }
            }
        }

        return count;
    }

    /** The right size and shape, lighter than the scene and nearly grey. */
    private static boolean boardLike(float[] quad, Mat hsv, double sceneValue) {
        float area = Quad.area(quad);
        float[] side = Quad.sides(quad);
        float aspect = Math.max(side[0], side[1]) / Math.max(.001f, Math.min(side[0], side[1]));

        if (area < MIN_AREA || area > MAX_AREA || aspect > 6.5f) return false;

        double minX = 1, minY = 1, maxX = 0, maxY = 0;

        for (int i = 0; i < 8; i += 2) {
            minX = Math.min(minX, quad[i]);
            maxX = Math.max(maxX, quad[i]);
            minY = Math.min(minY, quad[i + 1]);
            maxY = Math.max(maxY, quad[i + 1]);
        }

        int left = clamp((int) (minX * hsv.cols()), hsv.cols() - 1);
        int top = clamp((int) (minY * hsv.rows()), hsv.rows() - 1);
        int right = Math.max(left + 1, clamp((int) Math.ceil(maxX * hsv.cols()), hsv.cols()));
        int bottom = Math.max(top + 1, clamp((int) Math.ceil(maxY * hsv.rows()), hsv.rows()));
        Mat patch = hsv.submat(new Rect(left, top, right - left, bottom - top));
        Scalar mean = Core.mean(patch);
        patch.release();

        return mean.val[2] > sceneValue && mean.val[1] < MAX_SATURATION;
    }

    /** HSV averaged to one pixel per cell. */
    private static Mat lightHsv(Bitmap frame, int cols, int rows) {
        Mat rgba = new Mat(), rgb = new Mat(), hsv = new Mat();

        try {
            Utils.bitmapToMat(frame, rgba);
            Imgproc.resize(rgba, rgba, new Size(cols, rows), 0, 0, Imgproc.INTER_AREA);
            Imgproc.cvtColor(rgba, rgb, Imgproc.COLOR_RGBA2RGB);
            Imgproc.cvtColor(rgb, hsv, Imgproc.COLOR_RGB2HSV);
            return hsv;
        } finally {
            rgba.release();
            rgb.release();
        }
    }

    private static int clamp(int value, int high) {
        return Math.max(0, Math.min(high, value));
    }
}
