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
import org.opencv.imgcodecs.Imgcodecs;
import org.opencv.imgproc.Imgproc;

import java.io.File;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Finds the blue resistor body and names its two lead holes (e.g. G15, I10). The frame is warped
 * onto the printed grid, so holes sit at fixed pixels; leads hide their holes, so the pair is
 * chosen around the body ({@link LeadPairSelector}), helped by change against the empty board.
 */
public final class ResistorLeadDetector {
    private static final int PITCH = 16;   // canonical pixels per hole pitch
    private static final double TOP_MARGIN = 1.5;   // pitches beyond rows A and J
    private static final int CONFIRMATION_FRAMES = 3, VOTE_WINDOW = 6;
    private static final int MISSES_BEFORE_CLEAR = 4;
    private static final double MIN_CONFIDENCE = .45;
    private static final double RESISTOR_BODY_HEIGHT = .6;   // pitches above the board

    private final ArrayDeque<String> recentKeys = new ArrayDeque<>();
    private Mat baseline;   // gray canonical image of the empty board
    private int baselineColumns;
    private File debugDirectory;   // the next detection saves its images here
    private volatile boolean sawBody;
    private ResistorDetectionResult confirmed;
    private int misses;

    /**
     * Whether the last frame showed a resistor body, leads settled or not.
     */
    public boolean sawBodyLastFrame() {
        return sawBody;
    }

    public synchronized void reset() {
        if (baseline != null) baseline.release();
        baseline = null;
        clearConfirmation();
    }

    public synchronized boolean hasBaseline() {
        return baseline != null;
    }

    /**
     * Remembers the empty board so hole changes show where leads went in.
     */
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

    /**
     * Board-relative, so it stays valid across restarts and head moves.
     */
    public synchronized boolean saveBaseline(File directory) {
        if (baseline == null) return false;
        return Imgcodecs.imwrite(baselineFile(directory, baselineColumns).getPath(), baseline);
    }

    public synchronized boolean loadBaseline(File directory, int columns) {
        File file = baselineFile(directory, columns);
        if (!file.exists()) return false;
        Mat loaded = Imgcodecs.imread(file.getPath(), Imgcodecs.IMREAD_GRAYSCALE);
        if (loaded.empty()) return false;
        if (baseline != null) baseline.release();
        baseline = loaded;
        baselineColumns = columns;
        return true;
    }

    private static File baselineFile(File directory, int columns) {
        return new File(directory, "empty_board_" + columns + "cols.png");
    }

    /**
     * The next detection writes resistor_canonical.png and resistor_mask.png.
     */
    public synchronized void dumpNextDetection(File directory) {
        debugDirectory = directory;
    }

    public synchronized ResistorDetectionResult detect(Bitmap frame, BreadboardLattice lattice) {
        return detect(frame, lattice, Collections.emptySet());
    }

    /**
     * @param blockedHoles holes taken by other parts (jumper ends); never chosen as leads
     */
    public synchronized ResistorDetectionResult detect(Bitmap frame, BreadboardLattice lattice,
                                                       Set<String> blockedHoles) {
        if (lattice == null) {
            sawBody = false;
            return miss("hole grid not fitted");
        }
        Mat canonical = canonical(frame, lattice);
        Mat mask = blueMask(canonical), hierarchy = new Mat();
        List<MatOfPoint> contours = new ArrayList<>();
        try {
            if (debugDirectory != null) dumpDebugImages(canonical, mask);
            Imgproc.findContours(mask, contours, hierarchy,
                    Imgproc.RETR_EXTERNAL, Imgproc.CHAIN_APPROX_SIMPLE);
            Body body = bestBody(contours);
            sawBody = body != null;
            if (body == null) return miss("no blue resistor body");

            LeadPairSelector.Occupancy occupancy = null;
            if (baseline != null && baselineColumns == lattice.columns) {
                occupancy = leadEvidence(canonical, mask, contours, body, lattice.columns);
            }
            // The body sits above the board; undo the viewing-angle shift.
            double[] base = lattice.baseOf(body.column, body.rowPosition, RESISTOR_BODY_HEIGHT);
            LeadPairSelector.Pair pair = LeadPairSelector.select(base[0], base[1],
                    body.axisColumn, body.axisRow, body.lengthPitches, lattice.columns,
                    occupancy, blockedHoles);
            if (pair == null || pair.score < MIN_CONFIDENCE) {
                return miss(pair == null
                        ? "no hole pair fits the body" : "weak hole evidence: " + pair.detail);
            }
            float[] a = lattice.framePoint(pair.holeA()), b = lattice.framePoint(pair.holeB());
            return confirm(new ResistorDetectionResult(true, pair.holeA(), pair.holeB(),
                    new float[]{a[0], a[1], b[0], b[1]}, (float) Math.min(.99, pair.score),
                    String.format(Locale.US, "body %.1f pitches at %.1f/%.1f | %s",
                            body.lengthPitches, body.column, body.rowPosition, pair.detail)));
        } finally {
            for (MatOfPoint contour : contours) contour.release();
            canonical.release();
            mask.release();
            hierarchy.release();
        }
    }

    /**
     * Blue body pixels (hue 78-125), with the strip margins cleared of rail stripes.
     */
    private static Mat blueMask(Mat canonical) {
        Mat hsv = new Mat(), mask = new Mat();
        Mat kernel = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, new Size(5, 5));
        Imgproc.cvtColor(canonical, hsv, Imgproc.COLOR_RGB2HSV);
        Core.inRange(hsv, new Scalar(78, 42, 20), new Scalar(125, 255, 255), mask);
        int margin = (int) (PITCH * .8);
        Imgproc.rectangle(mask, new Point(0, 0), new Point(mask.cols(), margin), new Scalar(0), -1);
        Imgproc.rectangle(mask, new Point(0, mask.rows() - margin),
                new Point(mask.cols(), mask.rows()), new Scalar(0), -1);
        Imgproc.morphologyEx(mask, mask, Imgproc.MORPH_CLOSE, kernel);
        hsv.release();
        kernel.release();
        return mask;
    }

    private void dumpDebugImages(Mat canonical, Mat mask) {
        Mat bgr = new Mat();
        Imgproc.cvtColor(canonical, bgr, Imgproc.COLOR_RGB2BGR);
        Imgcodecs.imwrite(new File(debugDirectory, "resistor_canonical.png").getPath(), bgr);
        Imgcodecs.imwrite(new File(debugDirectory, "resistor_mask.png").getPath(), mask);
        bgr.release();
        debugDirectory = null;
    }

    private LeadPairSelector.Occupancy leadEvidence(Mat canonical, Mat mask, List<MatOfPoint> contours,
                                                    Body body, int columns) {
        Mat current = gray(canonical);
        Mat cover = Mat.zeros(mask.size(), mask.type());
        Imgproc.drawContours(cover, contours, body.contourIndex, new Scalar(255), -1);
        // A bit larger than the blob: its edge holes are covered too.
        Imgproc.dilate(cover, cover, Imgproc.getStructuringElement(
                Imgproc.MORPH_ELLIPSE, new Size(PITCH / 2 + 1, PITCH / 2 + 1)));
        LeadPairSelector.Occupancy occupancy = holeChanges(current, baseline, cover, columns, body);
        cover.release();
        current.release();
        return occupancy;
    }

    /**
     * Lead evidence per hole: change at the hole, and (weaker) along the path from the nearer body
     * end. Holes under the body are skipped; they changed because the body covers them.
     */
    private static LeadPairSelector.Occupancy holeChanges(Mat current, Mat empty, Mat bodyCover,
                                                          int columns, Body body) {
        Mat difference = new Mat();
        Core.absdiff(current, empty, difference);
        double[][] change = new double[10][columns + 1];
        boolean[][] covered = new boolean[10][columns + 1];
        List<Double> uncovered = new ArrayList<>();
        Point endA = body.end(1), endB = body.end(-1);
        for (int row = 0; row < 10; row++) {
            for (int column = 1; column <= columns; column++) {
                Point hole = canonicalPoint(column, BreadboardLattice.rowPosition(row));
                if (inside(bodyCover, hole)) {
                    covered[row][column] = true;
                    continue;
                }
                double atHole = meanAround(difference, hole);
                Point end = distance(hole, endA) < distance(hole, endB) ? endA : endB;
                // A path toward a neighboring hole crosses the real lead too, so it only supports.
                change[row][column] = Math.max(atHole, pathChange(difference, bodyCover, end, hole) * .6);
                uncovered.add(atHole);
            }
        }
        difference.release();
        if (uncovered.isEmpty()) return (row, column) -> 0;
        Collections.sort(uncovered);
        double typical = uncovered.get(uncovered.size() / 2);
        double spread = Math.max(4, uncovered.get((int) (uncovered.size() * .9)) - typical);
        return (row, column) -> column < 1 || column > columns || covered[row][column]
                ? 0 : scaled(change[row][column], typical, spread);
    }

    private static double scaled(double value, double typical, double spread) {
        return Math.max(0, Math.min(1, (value - typical) / (spread * 2)));
    }

    /**
     * Mean of a half-pitch window around a hole.
     */
    private static double meanAround(Mat image, Point hole) {
        int half = PITCH / 4;
        Rect window = clip(new Rect((int) hole.x - half, (int) hole.y - half, half * 2 + 1, half * 2 + 1),
                image.cols(), image.rows());
        return Core.mean(image.submat(window)).val[0];
    }

    /**
     * Mean change along the segment from a body end to a hole, outside the body.
     */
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

    /**
     * The largest elongated blob of resistor size.
     */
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
            double angle = Math.toRadians(rect.angle)
                    + (rect.size.width < rect.size.height ? Math.PI / 2 : 0);
            Body candidate = new Body(index, rect.center, angle, length, area);
            if (best == null || candidate.area > best.area) best = candidate;
        }
        return best;
    }

    /**
     * Confirmed after 3 of 6 frames; the old answer stays while a new one gathers votes.
     */
    private ResistorDetectionResult confirm(ResistorDetectionResult candidate) {
        misses = 0;
        String key = candidate.terminalA + "-" + candidate.terminalB;
        remember(key);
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
        return confirmed != null ? confirmed
                : ResistorDetectionResult.none("resistor " + key + " " + votes + "/" + CONFIRMATION_FRAMES);
    }

    /**
     * A missed frame (hand, blur) keeps the confirmed answer for a while.
     */
    private ResistorDetectionResult miss(String detail) {
        remember("");
        if (confirmed != null && ++misses < MISSES_BEFORE_CLEAR) return confirmed;
        confirmed = null;
        misses = 0;
        return ResistorDetectionResult.none(detail);
    }

    private void remember(String key) {
        recentKeys.addLast(key);
        while (recentKeys.size() > VOTE_WINDOW) recentKeys.removeFirst();
    }

    private void clearConfirmation() {
        recentKeys.clear();
        confirmed = null;
        misses = 0;
    }

    // Canonical board image: row A at the bottom, column 1 at the left, PITCH pixels per hole.

    private static Point canonicalPoint(double column, double rowPosition) {
        return new Point(column * PITCH, (11 + TOP_MARGIN - rowPosition) * PITCH);
    }

    private static Mat canonical(Bitmap frame, BreadboardLattice lattice) {
        int columns = lattice.columns;
        double[][] lattices = {{1, 0}, {columns, 0}, {columns, 11}, {1, 11}};
        Point[] source = new Point[4], target = new Point[4];
        for (int i = 0; i < 4; i++) {
            float[] f = lattice.framePoint(lattices[i][0], lattices[i][1]);
            source[i] = new Point(f[0] * frame.getWidth(), f[1] * frame.getHeight());
            target[i] = canonicalPoint(lattices[i][0], lattices[i][1]);
        }
        Mat rgba = new Mat(), rgb = new Mat(), output = new Mat();
        Utils.bitmapToMat(frame, rgba);
        Imgproc.cvtColor(rgba, rgb, Imgproc.COLOR_RGBA2RGB);
        MatOfPoint2f src = new MatOfPoint2f(source), dst = new MatOfPoint2f(target);
        Mat transform = Imgproc.getPerspectiveTransform(src, dst);
        Size size = new Size(PITCH * (columns + 1), (int) Math.round(PITCH * (11 + 2 * TOP_MARGIN)));
        Imgproc.warpPerspective(rgb, output, transform, size);
        rgba.release();
        rgb.release();
        src.release();
        dst.release();
        transform.release();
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
        return new Rect(x, y, Math.max(1, Math.min(r.width, width - x)),
                Math.max(1, Math.min(r.height, height - y)));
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
            axisColumn = Math.cos(angle);
            axisRow = -Math.sin(angle);   // canonical y grows toward row A
            lengthPitches = length / PITCH;
            this.area = area;
        }

        /**
         * @param side 1 or -1
         */
        Point end(int side) {
            double half = side * lengthPixels / 2;
            return new Point(centerX + dirX * half, centerY + dirY * half);
        }
    }
}
