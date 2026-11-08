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

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Finds jumper wires lying on the board: strongly colored, elongated blobs with both ends on
 * the board (a wire leaving the board is a supply lead, see {@link PowerLeadDetector}). Each
 * end is snapped to the nearest terminal or rail hole. Wires may be bent, so the ends are the
 * two blob points furthest apart.
 *
 * The resistor's blue body is excluded by masking the body area reported by the resistor
 * detector; blue jumpers longer than a resistor are still found.
 */
public final class JumperWireDetector {
    public static final class Jumper {
        public final String holeA, holeB;
        public final float[] framePoints;   // A x/y then B x/y, normalized
        public final String color;
        Jumper(String holeA, String holeB, float[] framePoints, String color) {
            this.holeA = holeA;
            this.holeB = holeB;
            this.framePoints = framePoints;
            this.color = color;
        }
        /** Same wire whichever end was found first. */
        public String key() {
            return holeA.compareTo(holeB) < 0 ? holeA + "-" + holeB : holeB + "-" + holeA;
        }

        Jumper withColor(String newColor) {
            return new Jumper(holeA, holeB, framePoints, newColor);
        }
    }

    private static final int PITCH = 12;
    private static final double MARGIN_COLUMNS = 1.5, MARGIN_ROWS = 5.5;   // rails at -3.9 / 14.9
    // A wire is confirmed when it appears in CONFIRMATION_FRAMES of the last VOTE_WINDOW frames.
    private static final int CONFIRMATION_FRAMES = 3;
    private static final int VOTE_WINDOW = 6;
    private final java.util.ArrayDeque<java.util.Set<String>> recentFrames = new java.util.ArrayDeque<>();
    private static final int MISSES_BEFORE_CLEAR = 4;
    private static final int MAX_WIRES = 6;
    private static final double MAX_WIRE_GAP_PITCHES = 2.5, MIN_CONTINUATION = .85;
    private static final double RESISTOR_BODY_MAX_PITCHES = 7;

    private final Map<String, Jumper> confirmed = new LinkedHashMap<>();
    private final Map<String, Integer> misses = new LinkedHashMap<>();
    private static final double BLACK_OF_BOARD_BRIGHTNESS = .45, MIN_BLACK_WIRE_PITCHES = 3.5;
    // A black wire from a supply rail to the nearest row is only about 3 pitches long. One end in
    // a rail is what a shadow or a button's plunger never has, so such a wire may be shorter.
    private static final double MIN_BLACK_RAIL_WIRE_PITCHES = 2.3;

    /** Areas of known part bodies, as lattice polygons {column, row, column, row, ...}. */
    private List<double[]> excludedAreas = new ArrayList<>();

    /**
     * Part bodies found elsewhere (a large button's black base, a display's dark glass and blue
     * board) look like wires; their areas are left out of the next detections.
     */
    public synchronized void setExcludedAreas(List<double[]> areas) {
        excludedAreas = areas == null ? new ArrayList<>() : new ArrayList<>(areas);
    }
    // Color votes per wire across frames; the reported color is the most frequent one.
    private final Map<String, Map<String, Integer>> colorVotes = new LinkedHashMap<>();
    private String lastDetail = "";

    public synchronized void reset() {
        confirmed.clear();
        misses.clear();
        colorVotes.clear();
        recentFrames.clear();
    }

    public synchronized String lastDetail() {
        return lastDetail;
    }

    /**
     * @param excludedFramePoints frame points to ignore around (e.g. both resistor leads), or null
     */
    public synchronized List<Jumper> detect(Bitmap frame, BreadboardLattice lattice,
                                           float[] excludedFramePoints) {
        if (lattice == null) return update(new ArrayList<>());
        Mat canonical = canonical(frame, lattice), hsv = new Mat(), mask = new Mat();
        List<Jumper> seen = new ArrayList<>();
        try {
            Imgproc.cvtColor(canonical, hsv, Imgproc.COLOR_RGB2HSV);
            // The board is white/beige (low saturation); insulation is strongly colored.
            Core.inRange(hsv, new Scalar(0, 110, 70), new Scalar(180, 255, 255), mask);
            if (excludedFramePoints != null) maskOutBody(mask, lattice, excludedFramePoints);
            maskOutAreas(mask, excludedAreas);
            StringBuilder detail = new StringBuilder();
            collectWires(mask, hsv, lattice, null, seen, detail);
            // Black insulation has no saturation to find; it is much darker than the board.
            mask.setTo(new Scalar(0));
            Scalar brightness = Core.mean(hsv);
            Core.inRange(hsv, new Scalar(0, 0, 0),
                    new Scalar(180, 255, brightness.val[2] * BLACK_OF_BOARD_BRIGHTNESS), mask);
            maskOutAreas(mask, excludedAreas);
            collectWires(mask, hsv, lattice, "black", seen, detail);
            mergeBrokenWires(seen, lattice);
            lastDetail = detail.length() == 0 ? "no jumper" : detail.toString().trim();
        } finally {
            canonical.release();
            hsv.release();
            mask.release();
        }
        return update(seen);
    }

    /** @param fixedColor the wire color when the mask already decides it, otherwise null */
    private static void collectWires(Mat mask, Mat hsv, BreadboardLattice lattice, String fixedColor,
                                     List<Jumper> seen, StringBuilder detail) {
        // Opening removes printed rail stripes and lettering; insulation survives.
        Imgproc.morphologyEx(mask, mask, Imgproc.MORPH_OPEN,
                Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, new Size(4, 4)));
        Mat labels = new Mat(), stats = new Mat(), centroids = new Mat();
        int count = Imgproc.connectedComponentsWithStats(mask, labels, stats, centroids);
        for (int label = 1; label < count && seen.size() < MAX_WIRES; label++) {
            int area = (int) stats.get(label, Imgproc.CC_STAT_AREA)[0];
            int width = (int) stats.get(label, Imgproc.CC_STAT_WIDTH)[0];
            int height = (int) stats.get(label, Imgproc.CC_STAT_HEIGHT)[0];
            if (area < PITCH * PITCH * .5 || Math.max(width, height) < PITCH * 1.8) continue;
            Jumper jumper = ends(labels, label, hsv, lattice);
            if (jumper == null) continue;
            if (fixedColor != null) {
                // A dark blob this short is the button's plunger and shadow, not a wire.
                float[] ends = jumper.framePoints;
                boolean toRail = jumper.holeA.startsWith("R") || jumper.holeB.startsWith("R");
                if (lattice.pitchDistance(new float[]{ends[0], ends[1]}, new float[]{ends[2], ends[3]})
                        < (toRail ? MIN_BLACK_RAIL_WIRE_PITCHES : MIN_BLACK_WIRE_PITCHES)) continue;
                jumper = jumper.withColor(fixedColor);
            }
            seen.add(jumper);
            detail.append(jumper.color).append(' ').append(jumper.key()).append("; ");
        }
        labels.release();
        stats.release();
        centroids.release();
    }

    /**
     * Glare or a part can split one wire into two blobs. Two pieces of one color are the same
     * wire when they nearly touch and continue each other: their far ends are about as far
     * apart as the pieces are long together. Parallel wires fail this test.
     */
    private static void mergeBrokenWires(List<Jumper> wires, BreadboardLattice lattice) {
        for (int i = 0; i < wires.size(); i++) {
            for (int j = wires.size() - 1; j > i; j--) {
                Jumper merged = joined(wires.get(i), wires.get(j), lattice);
                if (merged == null) continue;
                wires.set(i, merged);
                wires.remove(j);
                j = wires.size();   // the longer wire may now reach another piece
            }
        }
    }

    private static Jumper joined(Jumper a, Jumper b, BreadboardLattice lattice) {
        if (!a.color.equals(b.color)) return null;
        double lengthA = pieceLength(a, lattice), lengthB = pieceLength(b, lattice);
        for (int endA = 0; endA < 2; endA++) {
            for (int endB = 0; endB < 2; endB++) {
                if (lattice.pitchDistance(end(a, endA), end(b, endB)) > MAX_WIRE_GAP_PITCHES) continue;
                float[] farA = end(a, 1 - endA), farB = end(b, 1 - endB);
                if (lattice.pitchDistance(farA, farB) < (lengthA + lengthB) * MIN_CONTINUATION) continue;
                return new Jumper(endA == 0 ? a.holeB : a.holeA, endB == 0 ? b.holeB : b.holeA,
                        new float[]{farA[0], farA[1], farB[0], farB[1]}, a.color);
            }
        }
        return null;
    }

    private static float[] end(Jumper wire, int which) {
        return new float[]{wire.framePoints[which * 2], wire.framePoints[which * 2 + 1]};
    }

    private static double pieceLength(Jumper wire, BreadboardLattice lattice) {
        return lattice.pitchDistance(end(wire, 0), end(wire, 1));
    }

    private static void maskOutAreas(Mat mask, List<double[]> areas) {
        for (double[] area : areas) {
            if (area.length < 6) continue;
            Point[] corners = new Point[area.length / 2];
            for (int i = 0; i < corners.length; i++) corners[i] = toCanonical(area[i * 2], area[i * 2 + 1]);
            Imgproc.fillConvexPoly(mask, new org.opencv.core.MatOfPoint(corners), new Scalar(0));
        }
    }

    /** Clears a disk around each excluded point (the resistor body sits between its leads). */
    private static void maskOutBody(Mat mask, BreadboardLattice lattice, float[] points) {
        if (points.length < 4) return;
        double[] a = lattice.latticePoint(points[0], points[1]);
        double[] b = lattice.latticePoint(points[2], points[3]);
        Point pa = toCanonical(a[0], a[1]), pb = toCanonical(b[0], b[1]);
        Imgproc.line(mask, pa, pb, new Scalar(0), (int) (PITCH * 1.6));
    }

    private static Jumper ends(Mat labels, int label, Mat hsv, BreadboardLattice lattice) {
        List<int[]> pixels = new ArrayList<>();
        int[] row = new int[labels.cols()];
        double cx = 0, cy = 0;
        for (int y = 0; y < labels.rows(); y++) {
            labels.get(y, 0, row);
            for (int x = 0; x < labels.cols(); x++) {
                if (row[x] == label) { pixels.add(new int[]{x, y}); cx += x; cy += y; }
            }
        }
        if (pixels.size() < 10) return null;
        cx /= pixels.size();
        cy /= pixels.size();
        int[] a = farthest(pixels, cx, cy);
        int[] b = farthest(pixels, a[0], a[1]);
        if (Math.hypot(a[0] - b[0], a[1] - b[1]) < PITCH * 1.8) return null;
        // Thin and long, not a blob: a wire covers little of its bounding length.
        double length = Math.hypot(a[0] - b[0], a[1] - b[1]);
        if (pixels.size() / length > PITCH * 1.2) return null;
        String holeA = nearestHole(lattice, a), holeB = nearestHole(lattice, b);
        if (holeA == null || holeB == null || holeA.equals(holeB)) return null;
        String color = dominantColor(pixels, hsv);
        // A short blue blob is the resistor body, not a wire (also when the resistor detector
        // could not pin down its leads in this frame).
        if (color.equals("blue") && length < PITCH * RESISTOR_BODY_MAX_PITCHES) return null;
        float[] fa = framePoint(lattice, a), fb = framePoint(lattice, b);
        return new Jumper(holeA, holeB, new float[]{fa[0], fa[1], fb[0], fb[1]}, color);
    }

    private static int[] farthest(List<int[]> pixels, double x, double y) {
        int[] best = pixels.get(0);
        double bestDistance = -1;
        for (int[] p : pixels) {
            double d = Math.hypot(p[0] - x, p[1] - y);
            if (d > bestDistance) { bestDistance = d; best = p; }
        }
        return best;
    }

    /** Terminal or rail hole, whichever is closer to the wire end. */
    private static String nearestHole(BreadboardLattice lattice, int[] pixel) {
        float[] f = framePoint(lattice, pixel);
        String terminal = lattice.nearestHole(f[0], f[1]);
        String rail = lattice.nearestRailHole(f[0], f[1]);
        if (terminal == null) return rail;
        if (rail == null) return terminal;
        double[] at = lattice.latticePoint(f[0], f[1]);
        double railGap = Math.abs(at[1] - BreadboardLattice.railPosition(rail.split(":")[0]));
        double terminalRow = Math.abs(at[1] - rowPositionOf(terminal));
        return railGap < terminalRow ? rail : terminal;
    }

    private static double rowPositionOf(String hole) {
        return BreadboardLattice.rowPosition(Character.toUpperCase(hole.charAt(0)) - 'A');
    }

    /** Most common color name over the wire's pixels (one pixel's hue flickers). */
    private static String dominantColor(List<int[]> pixels, Mat hsv) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        int step = Math.max(1, pixels.size() / 200);
        for (int i = 0; i < pixels.size(); i += step) {
            double[] value = hsv.get(pixels.get(i)[1], pixels.get(i)[0]);
            if (value == null) continue;
            counts.merge(colorName(value[0]), 1, Integer::sum);
        }
        return majority(counts, "colored");
    }

    private static String majority(Map<String, Integer> counts, String fallback) {
        String best = fallback;
        int bestCount = 0;
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            if (e.getValue() > bestCount) { bestCount = e.getValue(); best = e.getKey(); }
        }
        return best;
    }

    private static String colorName(double hue) {
        if (hue < 0) return "colored";
        if (hue < 8 || hue >= 170) return "red";
        // Yellow insulation under warm indoor light reads around hue 18-24.
        if (hue < 16) return "orange";
        if (hue < 35) return "yellow";
        if (hue < 85) return "green";
        if (hue < 130) return "blue";
        return "purple";
    }

    private List<Jumper> update(List<Jumper> seen) {
        Map<String, Jumper> now = new LinkedHashMap<>();
        for (Jumper j : seen) now.put(j.key(), j);
        for (Map.Entry<String, Jumper> entry : now.entrySet()) {
            String key = entry.getKey();
            misses.remove(key);
            Map<String, Integer> votes = colorVotes.computeIfAbsent(key, k -> new LinkedHashMap<>());
            votes.merge(entry.getValue().color, 1, Integer::sum);
            entry.setValue(entry.getValue().withColor(majority(votes, entry.getValue().color)));
            if (confirmed.containsKey(key)) { confirmed.put(key, entry.getValue()); continue; }
            int frames = 1;
            for (java.util.Set<String> past : recentFrames) if (past.contains(key)) frames++;
            if (frames >= CONFIRMATION_FRAMES) confirmed.put(key, entry.getValue());
        }
        recentFrames.addLast(new java.util.HashSet<>(now.keySet()));
        while (recentFrames.size() > VOTE_WINDOW - 1) recentFrames.removeFirst();
        for (String key : new ArrayList<>(confirmed.keySet())) {
            if (now.containsKey(key)) continue;
            int missed = misses.getOrDefault(key, 0) + 1;
            if (missed >= MISSES_BEFORE_CLEAR) {
                confirmed.remove(key);
                misses.remove(key);
                colorVotes.remove(key);
            } else {
                misses.put(key, missed);
            }
        }
        return new ArrayList<>(confirmed.values());
    }

    // ---- canonical image covering the terminal strip and both rails ----

    private static Point toCanonical(double column, double rowPosition) {
        return new Point((column + MARGIN_COLUMNS) * PITCH, (11 + MARGIN_ROWS - rowPosition) * PITCH);
    }

    private static float[] framePoint(BreadboardLattice lattice, int[] pixel) {
        return lattice.framePoint(pixel[0] / (double) PITCH - MARGIN_COLUMNS,
                11 + MARGIN_ROWS - pixel[1] / (double) PITCH);
    }

    private static Mat canonical(Bitmap frame, BreadboardLattice lattice) {
        int columns = lattice.columns;
        double minColumn = -MARGIN_COLUMNS, maxColumn = columns + MARGIN_COLUMNS;
        double minRow = -MARGIN_ROWS, maxRow = 11 + MARGIN_ROWS;
        double[][] corners = {{minColumn, maxRow}, {maxColumn, maxRow}, {maxColumn, minRow}, {minColumn, minRow}};
        Point[] source = new Point[4], target = new Point[4];
        for (int i = 0; i < 4; i++) {
            float[] f = lattice.framePoint(corners[i][0], corners[i][1]);
            source[i] = new Point(f[0] * frame.getWidth(), f[1] * frame.getHeight());
            target[i] = toCanonical(corners[i][0], corners[i][1]);
        }
        Mat rgba = new Mat(), rgb = new Mat(), output = new Mat();
        Utils.bitmapToMat(frame, rgba);
        Imgproc.cvtColor(rgba, rgb, Imgproc.COLOR_RGBA2RGB);
        MatOfPoint2f src = new MatOfPoint2f(source), dst = new MatOfPoint2f(target);
        Mat transform = Imgproc.getPerspectiveTransform(src, dst);
        Imgproc.warpPerspective(rgb, output, transform,
                new Size((columns + 2 * MARGIN_COLUMNS) * PITCH, (11 + 2 * MARGIN_ROWS) * PITCH),
                Imgproc.INTER_LINEAR, Core.BORDER_CONSTANT, new Scalar(255, 255, 255));
        rgba.release(); rgb.release(); src.release(); dst.release(); transform.release();
        return output;
    }
}
