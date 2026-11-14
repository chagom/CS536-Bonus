package com.goeum.bonusglass.partb.vision;

import android.graphics.Bitmap;

import com.goeum.bonusglass.partb.board.BreadboardLattice;

import org.opencv.android.Utils;
import org.opencv.core.Core;
import org.opencv.core.Mat;
import org.opencv.core.MatOfPoint2f;
import org.opencv.core.Point;
import org.opencv.core.Scalar;
import org.opencv.core.Size;
import org.opencv.imgproc.Imgproc;

import java.util.Locale;

/**
 * Supply leads, by convention: a wire entering from off the board into a power rail; red is +5 V,
 * black is GND. Uses a grid-aligned image that reaches past the rails.
 */
public final class PowerLeadDetector {
    /** Ends this far beyond row A or J (pitches; rails at 2.9 and 3.9) are on that side's rails. */
    static final double RAIL_SIDE_MARGIN = 1.5;
    public static final class Lead {
        public final String railHole;      // e.g. "RJ2:12"
        public final float[] framePoint;   // where it enters the rail, normalized frame coords

        Lead(String railHole, float[] framePoint) {
            this.railHole = railHole;
            this.framePoint = framePoint;
        }
    }

    public static final class Result {
        public final Lead positive;   // red
        public final Lead ground;     // black
        public final String detail;

        Result(Lead positive, Lead ground, String detail) {
            this.positive = positive;
            this.ground = ground;
            this.detail = detail;
        }

        public String summary() {
            return PowerLeadDetector.summary(positive, ground);
        }
    }

    public static String summary(Lead positive, Lead ground) {
        return "+5V " + (positive == null ? "not seen" : "red wire into " + positive.railHole)
                + ", GND " + (ground == null ? "not seen" : "black wire into " + ground.railHole);
    }

    private static final int PITCH = 16;   // about the source video's own hole pitch
    private static final double OUTSIDE_COLUMNS = 3, OUTSIDE_ROWS = 7;   // margin past the board
    // On-board area: terminal columns and both rails, with a little slack.
    private static final double BOARD_MIN_COLUMN = .2, BOARD_MAX_EXTRA = .8;
    private static final double BOARD_MIN_ROW = -4.5, BOARD_MAX_ROW = 11 + 4.5;
    private static final double MAX_WIRE_WIDTH_PITCHES = 1.2;
    private static final int CONFIRMATION_FRAMES = 3;
    private static final int MISSES_BEFORE_CLEAR = 4;

    private final Tracker red = new Tracker(), black = new Tracker();

    public synchronized void reset() {
        red.reset();
        black.reset();
    }

    private java.io.File debugDirectory;

    /** The next detection writes power_canonical.png and power_red_mask.png. */
    public synchronized void dumpNextDetection(java.io.File directory) {
        debugDirectory = directory;
    }

    public synchronized Result detect(Bitmap frame, BreadboardLattice lattice) {
        if (lattice == null) return new Result(red.miss(), black.miss(), "hole grid not fitted");
        int columns = lattice.columns;
        Mat canonical = canonical(frame, lattice), hsv = new Mat();
        try {
            Imgproc.cvtColor(canonical, hsv, Imgproc.COLOR_RGB2HSV);
            Mat redMask = new Mat(), upper = new Mat(), blackMask = new Mat();
            Core.inRange(hsv, new Scalar(0, 100, 60), new Scalar(9, 255, 255), redMask);
            Core.inRange(hsv, new Scalar(170, 100, 60), new Scalar(180, 255, 255), upper);
            Core.bitwise_or(redMask, upper, redMask);
            Core.inRange(hsv, new Scalar(0, 0, 0), new Scalar(180, 255, 55), blackMask);
            upper.release();
            if (debugDirectory != null) {
                Mat bgr = new Mat();
                Imgproc.cvtColor(canonical, bgr, Imgproc.COLOR_RGB2BGR);
                org.opencv.imgcodecs.Imgcodecs.imwrite(new java.io.File(debugDirectory, "power_canonical.png").getPath(), bgr);
                org.opencv.imgcodecs.Imgcodecs.imwrite(new java.io.File(debugDirectory, "power_red_mask.png").getPath(), redMask);
                bgr.release();
                debugDirectory = null;
            }
            Candidate r = offBoardWire(redMask, columns), b = offBoardWire(blackMask, columns);
            redMask.release();
            blackMask.release();
            Lead positive = red.update(toLead(r, lattice, true));
            Lead ground = black.update(toLead(b, lattice, false));
            return new Result(positive, ground, String.format(Locale.US, "red %s, black %s",
                    r == null ? "none" : r.detail, b == null ? "none" : b.detail));
        } finally {
            canonical.release();
            hsv.release();
        }
    }

    /**
     * The largest wire-like blob partly off the board whose board end is in a rail; else the
     * largest at all (for the log). A jumper arching over the rail also crosses the edge.
     */
    private static Candidate offBoardWire(Mat mask, int columns) {
        // A small opening drops specks but keeps thin leads (~4 px); holes fail the size checks.
        Imgproc.morphologyEx(mask, mask, Imgproc.MORPH_OPEN,
                Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, new Size(3, 3)));
        Mat labels = new Mat(), stats = new Mat(), centroids = new Mat();
        int count = Imgproc.connectedComponentsWithStats(mask, labels, stats, centroids);
        Candidate best = null;
        try {
            for (int label = 1; label < count; label++) {
                int area = (int) stats.get(label, Imgproc.CC_STAT_AREA)[0];
                int width = (int) stats.get(label, Imgproc.CC_STAT_WIDTH)[0];
                int height = (int) stats.get(label, Imgproc.CC_STAT_HEIGHT)[0];
                if (area < PITCH * PITCH * .6 || Math.max(width, height) < PITCH * 2.5) continue;
                // Thin: a leaning red LED also crosses the edge but is far wider.
                if (area > Math.max(width, height) * PITCH * MAX_WIRE_WIDTH_PITCHES) continue;
                Candidate candidate = trace(labels, label, area, columns);
                if (candidate == null) continue;
                boolean better = best == null
                        || candidate.inRailZone() && !best.inRailZone()
                        || candidate.inRailZone() == best.inRailZone() && candidate.area > best.area;
                if (better) best = candidate;
            }
        } finally {
            labels.release();
            stats.release();
            centroids.release();
        }
        return best;
    }

    private static Candidate trace(Mat labels, int label, int area, int columns) {
        double outsideX = 0, outsideY = 0;
        int outside = 0, inside = 0;
        int rows = labels.rows(), cols = labels.cols();
        int[] row = new int[cols];
        for (int y = 0; y < rows; y += 2) {
            labels.get(y, 0, row);
            for (int x = 0; x < cols; x += 2) {
                if (row[x] != label) continue;
                if (onBoard(x, y, columns)) inside++;
                else {
                    outside++;
                    outsideX += x;
                    outsideY += y;
                }
            }
        }
        if (outside < 3 || inside < 3) return null;   // must cross the board edge
        outsideX /= outside;
        outsideY /= outside;
        double bestDistance = -1;
        int endX = 0, endY = 0;
        for (int y = 0; y < rows; y += 2) {
            labels.get(y, 0, row);
            for (int x = 0; x < cols; x += 2) {
                if (row[x] != label || !onBoard(x, y, columns)) continue;
                double d = Math.hypot(x - outsideX, y - outsideY);
                if (d > bestDistance) {
                    bestDistance = d;
                    endX = x;
                    endY = y;
                }
            }
        }
        double column = endX / (double) PITCH - OUTSIDE_COLUMNS;
        double rowPosition = 11 + OUTSIDE_ROWS - endY / (double) PITCH;
        return new Candidate(column, rowPosition, area, String.format(Locale.US,
                "wire ends at column %.1f, row position %.1f", column, rowPosition));
    }

    private static boolean onBoard(int x, int y, int columns) {
        double column = x / (double) PITCH - OUTSIDE_COLUMNS;
        double rowPosition = 11 + OUTSIDE_ROWS - y / (double) PITCH;
        return column >= BOARD_MIN_COLUMN && column <= columns + BOARD_MAX_EXTRA
                && rowPosition >= BOARD_MIN_ROW && rowPosition <= BOARD_MAX_ROW;
    }

    /**
     * Rail ends only. An arcing lead hides which of a rail's two lines it is in, so color decides.
     */
    private static Lead toLead(Candidate candidate, BreadboardLattice lattice, boolean positive) {
        if (candidate == null) return null;
        // An arcing lead's visible end can fall short of the rail line, toward the terminals.
        String side = !candidate.inRailZone() ? null : candidate.rowPosition > 0 ? "RJ" : "RA";
        int column = (int) Math.round(candidate.column);
        if (side == null || column < 1 || column > lattice.columns) return null;
        float[] point = lattice.framePoint(candidate.column, candidate.rowPosition);
        return new Lead(BreadboardLattice.supplyRailHole(side + "1:" + column, positive), point);
    }

    private static Mat canonical(Bitmap frame, BreadboardLattice lattice) {
        int columns = lattice.columns;
        double minColumn = -OUTSIDE_COLUMNS, maxColumn = columns + OUTSIDE_COLUMNS;
        double minRow = -OUTSIDE_ROWS, maxRow = 11 + OUTSIDE_ROWS;
        double[][] corners = {
                {minColumn, maxRow}, {maxColumn, maxRow}, {maxColumn, minRow}, {minColumn, minRow}};
        Point[] source = new Point[4], target = new Point[4];
        for (int i = 0; i < 4; i++) {
            float[] f = lattice.framePoint(corners[i][0], corners[i][1]);
            source[i] = new Point(f[0] * frame.getWidth(), f[1] * frame.getHeight());
            target[i] = new Point((corners[i][0] + OUTSIDE_COLUMNS) * PITCH,
                    (11 + OUTSIDE_ROWS - corners[i][1]) * PITCH);
        }
        Mat rgba = new Mat(), rgb = new Mat(), output = new Mat();
        Utils.bitmapToMat(frame, rgba);
        Imgproc.cvtColor(rgba, rgb, Imgproc.COLOR_RGBA2RGB);
        MatOfPoint2f src = new MatOfPoint2f(source), dst = new MatOfPoint2f(target);
        Mat transform = Imgproc.getPerspectiveTransform(src, dst);
        // Outside the camera frame becomes white so it is neither red nor black.
        Imgproc.warpPerspective(rgb, output, transform,
                new Size((columns + 2 * OUTSIDE_COLUMNS) * PITCH, (11 + 2 * OUTSIDE_ROWS) * PITCH),
                Imgproc.INTER_LINEAR, Core.BORDER_CONSTANT, new Scalar(255, 255, 255));
        rgba.release();
        rgb.release();
        src.release();
        dst.release();
        transform.release();
        return output;
    }

    private static final class Candidate {
        final double column, rowPosition;
        final int area;
        final String detail;

        Candidate(double column, double rowPosition, int area, String detail) {
            this.column = column;
            this.rowPosition = rowPosition;
            this.area = area;
            this.detail = detail;
        }

        /** Beyond row A or J far enough to be on that side's rails. */
        boolean inRailZone() {
            return rowPosition >= 11 + RAIL_SIDE_MARGIN || rowPosition <= -RAIL_SIDE_MARGIN;
        }
    }

    /**
     * Confirms a rail over a few frames and keeps it through brief misses.
     */
    private static final class Tracker {
        private String pending;
        private int pendingFrames, misses;
        private Lead confirmed;

        void reset() {
            pending = null;
            pendingFrames = 0;
            misses = 0;
            confirmed = null;
        }

        Lead update(Lead lead) {
            if (lead == null) return miss();
            misses = 0;
            // Same rail line counts as the same answer: the strip is one conductor.
            String line = lead.railHole.substring(0, lead.railHole.indexOf(':'));
            if (confirmed != null && confirmed.railHole.startsWith(line + ":")) {
                confirmed = lead;
                return confirmed;
            }
            if (line.equals(pending)) pendingFrames++;
            else {
                pending = line;
                pendingFrames = 1;
            }
            if (pendingFrames >= CONFIRMATION_FRAMES) {
                confirmed = lead;
                pending = null;
                pendingFrames = 0;
            }
            return confirmed;
        }

        Lead miss() {
            pending = null;
            pendingFrames = 0;
            if (confirmed != null && ++misses < MISSES_BEFORE_CLEAR) return confirmed;
            confirmed = null;
            misses = 0;
            return null;
        }
    }
}
