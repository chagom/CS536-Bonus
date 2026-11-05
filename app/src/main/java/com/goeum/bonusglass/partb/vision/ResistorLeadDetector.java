package com.goeum.bonusglass.partb.vision;

import android.graphics.Bitmap;

import com.goeum.bonusglass.partb.board.BreadboardLattice;
import com.goeum.bonusglass.partb.board.LeadPairSelector;
import com.goeum.bonusglass.partb.model.ResistorDetectionResult;

import org.opencv.android.Utils;
import org.opencv.core.Core;
import org.opencv.core.Mat;
import org.opencv.core.MatOfPoint;
import org.opencv.core.MatOfPoint2f;
import org.opencv.core.Point;
import org.opencv.core.Rect;
import org.opencv.core.RotatedRect;
import org.opencv.core.Scalar;
import org.opencv.core.Size;
import org.opencv.imgproc.Imgproc;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Finds the blue-bodied resistor and names the two holes its leads are in (e.g. G15, I10).
 *
 * The frame is warped into a canonical board image laid out on the printed hole grid
 * ({@link BreadboardLattice}), so every hole has a fixed pixel position whatever the viewing
 * angle. Lead holes are hidden under the leads and cannot be found as holes; instead they are
 * chosen among grid positions symmetric about the body ({@link LeadPairSelector}), using how
 * much each hole changed against the empty-board photo when one has been captured.
 */
public final class ResistorLeadDetector {
    private static final int PITCH = 16;                     // canonical pixels per hole pitch
    private static final double TOP_MARGIN = 1.5;            // pitches above row J / below row A
    // Confirmed when the same pair appears in CONFIRMATION_FRAMES of the last VOTE_WINDOW frames.
    private static final int CONFIRMATION_FRAMES = 3;
    private static final int VOTE_WINDOW = 6;
    private final java.util.ArrayDeque<String> recentKeys = new java.util.ArrayDeque<>();
    private static final int MISSES_BEFORE_CLEAR = 4;
    private static final double MIN_CONFIDENCE = .45;
    private static final double RESISTOR_BODY_HEIGHT = .6;   // pitches above the board

    private Mat baseline;                // canonical gray image of the empty board
    private java.io.File debugDirectory; // when set, the next detection saves its images there
    private volatile boolean sawBody;     // a body was seen in the last frame, leads or not

    /** Whether the last frame showed a resistor body, even if its leads were not settled. */
    public boolean sawBodyLastFrame() {
        return sawBody;
    }
    private int baselineColumns;
    private ResistorDetectionResult confirmed;
    private int misses;

    public synchronized void reset() {
        if (baseline != null) baseline.release();
        baseline = null;
        clearConfirmation();
    }

    /**
     * Saves the empty-board image (board-relative, so it stays valid when the board or head
     * moves) so it survives app restarts. The file name records the column count.
     */
    public synchronized boolean saveBaseline(java.io.File directory) {
        if (baseline == null) return false;
        return org.opencv.imgcodecs.Imgcodecs.imwrite(baselineFile(directory, baselineColumns).getPath(), baseline);
    }

    public synchronized boolean loadBaseline(java.io.File directory, int columns) {
        java.io.File file = baselineFile(directory, columns);
        if (!file.exists()) return false;
        Mat loaded = org.opencv.imgcodecs.Imgcodecs.imread(file.getPath(),
                org.opencv.imgcodecs.Imgcodecs.IMREAD_GRAYSCALE);
        if (loaded.empty()) return false;
        if (baseline != null) baseline.release();
        baseline = loaded;
        baselineColumns = columns;
        return true;
    }

    private static java.io.File baselineFile(java.io.File directory, int columns) {
        return new java.io.File(directory, "empty_board_" + columns + "cols.png");
    }

    /** Debug aid: the next detection writes resistor_canonical.png and resistor_mask.png. */
    public synchronized void dumpNextDetection(java.io.File directory) {
        debugDirectory = directory;
    }

    /**
     * How much each terminal hole changed against the empty-board photo, 0 (unchanged) .. 1,
     * relative to the typical change across the board; indexed [row 0..9][column 1..N].
     * Null without a matching empty-board photo. Shared with the LED and button detectors.
     */
    public synchronized double[][] holeChangeMap(Bitmap frame, BreadboardLattice lattice) {
        if (lattice == null || baseline == null || baselineColumns != lattice.columns) return null;
        Mat canonical = canonical(frame, lattice);
        Mat current = gray(canonical);
        canonical.release();
        Mat difference = new Mat();
        Core.absdiff(current, baseline, difference);
        current.release();
        int columns = lattice.columns, half = PITCH / 4;
        double[][] change = new double[10][columns + 1];
        double[] all = new double[10 * columns];
        for (int row = 0; row < 10; row++) {
            for (int column = 1; column <= columns; column++) {
                Point hole = canonicalPoint(column, BreadboardLattice.rowPosition(row), columns);
                Rect window = clip(new Rect((int) hole.x - half, (int) hole.y - half,
                        half * 2 + 1, half * 2 + 1), difference.cols(), difference.rows());
                change[row][column] = Core.mean(difference.submat(window)).val[0];
                all[row * columns + column - 1] = change[row][column];
            }
        }
        difference.release();
        java.util.Arrays.sort(all);
        double typical = all[all.length / 2], spread = Math.max(4, all[(int) (all.length * .9)] - typical);
        for (int row = 0; row < 10; row++) {
            for (int column = 1; column <= columns; column++) {
                change[row][column] = Math.max(0, Math.min(1, (change[row][column] - typical) / (spread * 2)));
            }
        }
        return change;
    }

    public synchronized boolean hasBaseline() {
        return baseline != null;
    }

    /** Remembers the empty board so hole changes can show where leads went in. */
    public synchronized boolean captureBaseline(Bitmap frame, BreadboardLattice lattice) {
        if (lattice == null) return false;
        Mat canonical = canonical(frame, lattice);
        if (baseline != null) baseline.release();
        baseline = gray(canonical);
        baselineColumns = lattice.columns;
        canonical.release();
        clearConfirmation();
        return true;
    }

    public synchronized ResistorDetectionResult detect(Bitmap frame, BreadboardLattice lattice) {
        return detect(frame, lattice, java.util.Collections.emptySet());
    }

    /** @param blockedHoles holes taken by other parts (jumper ends); never chosen as leads */
    public synchronized ResistorDetectionResult detect(Bitmap frame, BreadboardLattice lattice,
                                                       java.util.Set<String> blockedHoles) {

        if (lattice == null) { sawBody = false; return miss("hole grid not fitted"); }
        Mat canonical = canonical(frame, lattice);
        Mat hsv = new Mat(), mask = new Mat(), hierarchy = new Mat(), current = null;
        Mat kernel = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, new Size(5, 5));
        List<MatOfPoint> contours = new ArrayList<>();
        try {
            Imgproc.cvtColor(canonical, hsv, Imgproc.COLOR_RGB2HSV);
            // Hue 0..179 in OpenCV; the narrow blue band is the resistor body in this trial.
            Core.inRange(hsv, new Scalar(78, 42, 20), new Scalar(125, 255, 255), mask);
            // The rails' blue printed stripes lie outside the canonical strip, but mask the
            // margins anyway so a stripe end cannot pose as a body.
            int margin = (int) (PITCH * .8);
            Imgproc.rectangle(mask, new Point(0, 0), new Point(mask.cols(), margin), new Scalar(0), -1);
            Imgproc.rectangle(mask, new Point(0, mask.rows() - margin),
                    new Point(mask.cols(), mask.rows()), new Scalar(0), -1);
            Imgproc.morphologyEx(mask, mask, Imgproc.MORPH_CLOSE, kernel);
            if (debugDirectory != null) {
                Mat bgr = new Mat();
                Imgproc.cvtColor(canonical, bgr, Imgproc.COLOR_RGB2BGR);
                org.opencv.imgcodecs.Imgcodecs.imwrite(
                        new java.io.File(debugDirectory, "resistor_canonical.png").getPath(), bgr);
                org.opencv.imgcodecs.Imgcodecs.imwrite(
                        new java.io.File(debugDirectory, "resistor_mask.png").getPath(), mask);
                bgr.release();
                debugDirectory = null;
            }
            Imgproc.findContours(mask, contours, hierarchy, Imgproc.RETR_EXTERNAL,
                    Imgproc.CHAIN_APPROX_SIMPLE);
            Body body = bestBody(contours);
            sawBody = body != null;
            if (body == null) return miss("no blue resistor body");

            LeadPairSelector.Occupancy occupancy = null;
            if (baseline != null && baselineColumns == lattice.columns) {
                current = gray(canonical);
                Mat cover = Mat.zeros(mask.size(), mask.type());
                Imgproc.drawContours(cover, contours, body.contourIndex, new Scalar(255), -1);
                // Slightly larger than the blob: its edge holes are covered too.
                Imgproc.dilate(cover, cover, Imgproc.getStructuringElement(
                        Imgproc.MORPH_ELLIPSE, new Size(PITCH / 2 + 1, PITCH / 2 + 1)));
                occupancy = holeChanges(current, baseline, cover, lattice.columns, body);
                cover.release();
            }
            // The body lies a little above the board; undo the viewing-angle shift.
            double[] base = lattice.baseOf(body.column, body.rowPosition, RESISTOR_BODY_HEIGHT);
            LeadPairSelector.Pair pair = LeadPairSelector.select(base[0], base[1],
                    body.axisColumn, body.axisRow, body.lengthPitches, lattice.columns, occupancy,
                    blockedHoles);
            if (pair == null || pair.score < MIN_CONFIDENCE) {
                return miss(pair == null ? "no hole pair fits the body" : "weak hole evidence: " + pair.detail);
            }
            float[] a = lattice.framePoint(pair.holeA()), b = lattice.framePoint(pair.holeB());
            ResistorDetectionResult candidate = new ResistorDetectionResult(true,
                    pair.holeA(), pair.holeB(), new float[]{a[0], a[1], b[0], b[1]},
                    (float) Math.min(.99, pair.score),
                    String.format(Locale.US, "body %.1f pitches at %.1f/%.1f | %s",
                            body.lengthPitches, body.column, body.rowPosition, pair.detail));
            return confirm(candidate);
        } finally {
            for (MatOfPoint contour : contours) contour.release();
            canonical.release();
            hsv.release();
            mask.release();
            hierarchy.release();
            kernel.release();
            if (current != null) current.release();
        }
    }

    /**
     * Evidence that a lead goes into each hole, from the change against the empty board:
     * the hole itself and the lead's path from the nearer body end to it. Holes under the
     * body are excluded (they changed because the body covers them, not because of a lead).
     * Values are relative to the typical change across the board and scaled to 0..1.
     */
    private static LeadPairSelector.Occupancy holeChanges(Mat current, Mat empty, Mat bodyCover,
                                                          int columns, Body body) {
        Mat difference = new Mat();
        Core.absdiff(current, empty, difference);
        double[][] change = new double[10][columns + 1];
        boolean[][] covered = new boolean[10][columns + 1];
        List<Double> uncovered = new ArrayList<>();
        int half = PITCH / 4;
        Point endA = new Point(body.centerX + body.dirX * body.lengthPixels / 2,
                body.centerY + body.dirY * body.lengthPixels / 2);
        Point endB = new Point(body.centerX - body.dirX * body.lengthPixels / 2,
                body.centerY - body.dirY * body.lengthPixels / 2);
        for (int row = 0; row < 10; row++) {
            for (int column = 1; column <= columns; column++) {
                Point hole = canonicalPoint(column, BreadboardLattice.rowPosition(row), columns);
                if (inside(bodyCover, hole)) {
                    covered[row][column] = true;
                    continue;
                }
                Rect window = clip(new Rect((int) hole.x - half, (int) hole.y - half,
                        half * 2 + 1, half * 2 + 1), difference.cols(), difference.rows());
                double atHole = Core.mean(difference.submat(window)).val[0];
                Point end = distance(hole, endA) < distance(hole, endB) ? endA : endB;
                double alongLead = pathChange(difference, bodyCover, end, hole);
                // The hole itself is the main evidence; the lead's path only supports it, since
                // a path toward a neighboring hole crosses the real lead too.
                change[row][column] = Math.max(atHole, alongLead * .6);
                uncovered.add(atHole);
            }
        }
        difference.release();
        if (uncovered.isEmpty()) return (row, column) -> 0;
        java.util.Collections.sort(uncovered);
        double typical = uncovered.get(uncovered.size() / 2);
        double spread = Math.max(4, uncovered.get((int) (uncovered.size() * .9)) - typical);
        return (row, column) -> {
            if (column < 1 || column > columns || covered[row][column]) return 0;
            return Math.max(0, Math.min(1, (change[row][column] - typical) / (spread * 2)));
        };
    }

    /** Mean change along the segment from a body end to a hole, outside the body. */
    private static double pathChange(Mat difference, Mat bodyCover, Point from, Point to) {
        double sum = 0;
        int count = 0;
        for (int i = 1; i < 12; i++) {
            double t = i / 12.0;
            Point p = new Point(from.x + (to.x - from.x) * t, from.y + (to.y - from.y) * t);
            if (p.x < 0 || p.y < 0 || p.x >= difference.cols() || p.y >= difference.rows()
                    || inside(bodyCover, p)) continue;
            sum += difference.get((int) p.y, (int) p.x)[0];
            count++;
        }
        return count >= 2 ? sum / count : 0;
    }

    private static boolean inside(Mat mask, Point p) {
        int x = (int) Math.round(p.x), y = (int) Math.round(p.y);
        return x >= 0 && y >= 0 && x < mask.cols() && y < mask.rows() && mask.get(y, x)[0] > 0;
    }

    private static double distance(Point a, Point b) {
        return Math.hypot(a.x - b.x, a.y - b.y);
    }

    private static Body bestBody(List<MatOfPoint> contours) {
        Body best = null;
        for (int index = 0; index < contours.size(); index++) {
            MatOfPoint contour = contours.get(index);
            double area = Imgproc.contourArea(contour);
            if (area < PITCH * PITCH * .5 || area > PITCH * PITCH * 14) continue;
            MatOfPoint2f points = new MatOfPoint2f(contour.toArray());
            RotatedRect rect = Imgproc.minAreaRect(points);
            points.release();
            double length = Math.max(rect.size.width, rect.size.height);
            double thickness = Math.max(1, Math.min(rect.size.width, rect.size.height));
            if (length < PITCH * 1.2 || length > PITCH * 7 || length / thickness < 1.3) continue;
            double angle = Math.toRadians(rect.angle) + (rect.size.width < rect.size.height ? Math.PI / 2 : 0);
            Body candidate = new Body(index, rect.center, angle, length, area);
            if (best == null || candidate.area > best.area) best = candidate;
        }
        return best;
    }

    private ResistorDetectionResult confirm(ResistorDetectionResult candidate) {
        misses = 0;
        String key = candidate.terminalA + "-" + candidate.terminalB;
        recentKeys.addLast(key);
        while (recentKeys.size() > VOTE_WINDOW) recentKeys.removeFirst();
        if (confirmed != null && key.equals(confirmed.terminalA + "-" + confirmed.terminalB)) {
            confirmed = candidate;
            return confirmed;
        }
        int votes = 0;
        for (String k : recentKeys) if (k.equals(key)) votes++;
        if (votes >= CONFIRMATION_FRAMES) {
            confirmed = candidate;
            return confirmed;
        }
        // Keep showing the previous answer while a different one gathers votes.
        return confirmed != null ? confirmed
                : ResistorDetectionResult.none("resistor " + key + " " + votes + "/" + CONFIRMATION_FRAMES);
    }

    /** A missed frame (hand in the way, blur) keeps the confirmed answer for a while. */
    private ResistorDetectionResult miss(String detail) {
        recentKeys.addLast("");
        while (recentKeys.size() > VOTE_WINDOW) recentKeys.removeFirst();
        if (confirmed != null && ++misses < MISSES_BEFORE_CLEAR) return confirmed;
        confirmed = null;
        misses = 0;
        return ResistorDetectionResult.none(detail);
    }

    private void clearConfirmation() {
        recentKeys.clear();
        confirmed = null;
        misses = 0;
    }

    // ---- canonical board image: hole (column c, row position p) at a fixed pixel ----

    private static int canonicalWidth(int columns) {
        return PITCH * (columns + 1);
    }

    private static int canonicalHeight() {
        return (int) Math.round(PITCH * (11 + 2 * TOP_MARGIN));
    }

    /** Row A at the bottom, column 1 at the left, as the wearer sees the board. */
    private static Point canonicalPoint(double column, double rowPosition, int columns) {
        return new Point(column * PITCH, (11 + TOP_MARGIN - rowPosition) * PITCH);
    }

    private static Mat canonical(Bitmap frame, BreadboardLattice lattice) {
        int columns = lattice.columns;
        double[][] lattices = {{1, 0}, {columns, 0}, {columns, 11}, {1, 11}};
        Point[] source = new Point[4], target = new Point[4];
        for (int i = 0; i < 4; i++) {
            float[] f = lattice.framePoint(lattices[i][0], lattices[i][1]);
            source[i] = new Point(f[0] * frame.getWidth(), f[1] * frame.getHeight());
            target[i] = canonicalPoint(lattices[i][0], lattices[i][1], columns);
        }
        Mat rgba = new Mat(), rgb = new Mat(), output = new Mat();
        Utils.bitmapToMat(frame, rgba);
        Imgproc.cvtColor(rgba, rgb, Imgproc.COLOR_RGBA2RGB);
        MatOfPoint2f src = new MatOfPoint2f(source), dst = new MatOfPoint2f(target);
        Mat transform = Imgproc.getPerspectiveTransform(src, dst);
        Imgproc.warpPerspective(rgb, output, transform,
                new Size(canonicalWidth(columns), canonicalHeight()));
        rgba.release(); rgb.release(); src.release(); dst.release(); transform.release();
        return output;
    }

    private static Mat gray(Mat rgb) {
        Mat gray = new Mat();
        Imgproc.cvtColor(rgb, gray, Imgproc.COLOR_RGB2GRAY);
        Imgproc.GaussianBlur(gray, gray, new Size(3, 3), 0);
        return gray;
    }

    private static Rect clip(Rect r, int width, int height) {
        int x = Math.max(0, Math.min(width - 1, r.x)), y = Math.max(0, Math.min(height - 1, r.y));
        return new Rect(x, y, Math.max(1, Math.min(r.width, width - x)), Math.max(1, Math.min(r.height, height - y)));
    }

    private static final class Body {
        final int contourIndex;
        final double column, rowPosition, axisColumn, axisRow, lengthPitches, area;
        final double centerX, centerY, dirX, dirY, lengthPixels;

        Body(int contourIndex, Point center, double angle, double length, double area) {
            this.contourIndex = contourIndex;
            centerX = center.x;
            centerY = center.y;
            dirX = Math.cos(angle);
            dirY = Math.sin(angle);
            lengthPixels = length;
            column = center.x / PITCH;
            rowPosition = 11 + TOP_MARGIN - center.y / PITCH;
            // Canonical y grows toward row A, so flip the row component.
            axisColumn = Math.cos(angle);
            axisRow = -Math.sin(angle);
            lengthPitches = length / PITCH;
            this.area = area;
        }
    }
}
