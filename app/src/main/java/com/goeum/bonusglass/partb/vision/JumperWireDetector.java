package com.goeum.bonusglass.partb.vision;

import android.graphics.Bitmap;

import com.goeum.bonusglass.partb.board.BreadboardLattice;

import org.opencv.android.Utils;
import org.opencv.core.Core;
import org.opencv.core.Mat;
import org.opencv.core.MatOfPoint;
import org.opencv.core.MatOfPoint2f;
import org.opencv.core.Point;
import org.opencv.core.Scalar;
import org.opencv.core.Size;
import org.opencv.imgproc.Imgproc;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Jumper wires: colored or black elongated blobs with both ends on the board (leads from off the
 * board are {@link PowerLeadDetector}'s). Ends are the two farthest blob points, snapped to holes.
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

        /**
         * Same wire whichever end was found first.
         */
        public String key() {
            return holeA.compareTo(holeB) < 0 ? holeA + "-" + holeB : holeB + "-" + holeA;
        }

        Jumper withColor(String newColor) {
            return new Jumper(holeA, holeB, framePoints, newColor);
        }
    }

    private static final int PITCH = 16;   // about the source video's own hole pitch
    /** A wire end off the board, e.g. at the Arduino header. */
    public static final String OFF = "OFF";
    private static final double OFF_BOARD_PITCHES = .9;
    private static final double MARGIN_COLUMNS = 1.5, MARGIN_ROWS = 5.5;   // rails at -3.9 / 14.9
    private static final int CONFIRMATION_FRAMES = 3, VOTE_WINDOW = 6;
    private static final int MISSES_BEFORE_CLEAR = 4;
    private static final int MAX_WIRES = 10;   // the game circuit has nine
    private static final double MAX_WIRE_GAP_PITCHES = 2.5, MIN_CONTINUATION = .85;
    private static final double RESISTOR_BODY_MAX_PITCHES = 7;
    private static final double WIRE_END_HEIGHT = .8;   // pitches
    private static final double BLACK_OF_BOARD_BRIGHTNESS = .45, MIN_BLACK_WIRE_PITCHES = 3.5;
    // Hue bands (OpenCV 0-180) for red, yellow, green, blue, purple; red wraps around 0.
    private static final double[][] HUE_BANDS = {{0, 13, 165, 180}, {11, 36}, {33, 87}, {84, 136}, {133, 167}};
    // Rail-to-row black wires are ~3 pitches; shadows and plungers never end in a rail.
    private static final double MIN_BLACK_RAIL_WIRE_PITCHES = 2.3;

    private final Map<String, Jumper> confirmed = new LinkedHashMap<>();
    private final Map<String, Integer> misses = new LinkedHashMap<>();
    private final Map<String, Map<String, Integer>> colorVotes = new LinkedHashMap<>();   // per wire
    private final ArrayDeque<List<Jumper>> recentFrames = new ArrayDeque<>();
    private List<double[]> excludedAreas = new ArrayList<>();   // lattice polygons
    private String lastDetail = "";
    private java.io.File debugDirectory;   // the next detection saves its images here

    /** The next detection writes jumper_canonical.png and jumper_black_mask.png. */
    public synchronized void dumpNextDetection(java.io.File directory) {
        debugDirectory = directory;
    }

    private void dumpDebugImages(Mat canonical, Mat blackMask) {
        Mat bgr = new Mat();
        Imgproc.cvtColor(canonical, bgr, Imgproc.COLOR_RGB2BGR);
        org.opencv.imgcodecs.Imgcodecs.imwrite(new java.io.File(debugDirectory, "jumper_canonical.png").getPath(), bgr);
        org.opencv.imgcodecs.Imgcodecs.imwrite(new java.io.File(debugDirectory, "jumper_black_mask.png").getPath(), blackMask);
        bgr.release();
        debugDirectory = null;
    }

    /**
     * Part bodies that look like wires (button bases, the display); skipped from now on.
     */
    public synchronized void setExcludedAreas(List<double[]> areas) {
        excludedAreas = areas == null ? new ArrayList<>() : new ArrayList<>(areas);
    }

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
     * @param excludedFramePoints the resistor's two leads (its body lies between), or null
     */
    public synchronized List<Jumper> detect(Bitmap frame, BreadboardLattice lattice,
                                            float[] excludedFramePoints) {
        if (lattice == null) return update(new ArrayList<>());
        Mat canonical = canonical(frame, lattice), hsv = new Mat(), mask = new Mat();
        List<Jumper> seen = new ArrayList<>();
        try {
            Imgproc.cvtColor(canonical, hsv, Imgproc.COLOR_RGB2HSV);
            // Colored insulation is saturated; the board (yellowish, hue about 20) is not. Blue
            // and purple are far from the board's hue, so their darker, duller wires count too.
            Mat cool = new Mat();
            Core.inRange(hsv, new Scalar(0, 110, 70), new Scalar(180, 255, 255), mask);
            Core.inRange(hsv, new Scalar(84, 60, 40), new Scalar(167, 255, 255), cool);
            Core.bitwise_or(mask, cool, mask);
            cool.release();
            if (excludedFramePoints != null) maskOutBody(mask, lattice, excludedFramePoints);
            maskOutAreas(mask, excludedAreas);
            StringBuilder detail = new StringBuilder();
            // Side by side wires touch in the mask; one color at a time keeps them apart. The
            // bands overlap a little so a wire whose hue drifts with the light stays in one piece.
            Mat band = Mat.zeros(mask.size(), mask.type()), inBand = new Mat();
            for (double[] hues : HUE_BANDS) {
                band.setTo(new Scalar(0));
                for (int i = 0; i + 1 < hues.length; i += 2) {
                    Core.inRange(hsv, new Scalar(hues[i], 0, 0), new Scalar(hues[i + 1], 255, 255), inBand);
                    Core.bitwise_or(band, inBand, band);
                }
                Core.bitwise_and(band, mask, band);
                collectWires(band, hsv, lattice, null, seen, detail);
            }
            band.release();
            inBand.release();
            dropDuplicates(seen);
            // Black insulation: much darker than the board.
            mask.setTo(new Scalar(0));
            Scalar brightness = Core.mean(hsv);
            Core.inRange(hsv, new Scalar(0, 0, 0),
                    new Scalar(180, 255, brightness.val[2] * BLACK_OF_BOARD_BRIGHTNESS), mask);
            maskOutAreas(mask, excludedAreas);
            if (debugDirectory != null) dumpDebugImages(canonical, mask);
            collectWires(mask, hsv, lattice, "black", seen, detail);
            mergeBrokenWires(seen, lattice);
            // Wires to the Arduino that the color masks miss (white on the white board, dull
            // blue next to yellow): follow each one's own color in from the desk.
            for (Jumper traced : OffBoardWireTracer.trace(frame, lattice, excludedAreas)) {
                boolean known = false;
                for (Jumper j : seen) {
                    known |= (j.holeA.equals(OFF) || j.holeB.equals(OFF))
                            && (nearHole(j.holeA, traced.holeA) || nearHole(j.holeB, traced.holeA));
                }
                if (known || seen.size() >= MAX_WIRES) continue;
                seen.add(traced);
                detail.append("traced ").append(traced.color).append(' ').append(traced.key()).append("; ");
            }
            lastDetail = detail.length() == 0 ? "no jumper" : detail.toString().trim();
        } finally {
            canonical.release();
            hsv.release();
            mask.release();
        }
        return update(seen);
    }

    /**
     * @param fixedColor the wire color when the mask already decides it, otherwise null
     */
    private static void collectWires(Mat mask, Mat hsv, BreadboardLattice lattice, String fixedColor,
                                     List<Jumper> seen, StringBuilder detail) {
        boolean black = "black".equals(fixedColor);
        // A thin, arched black wire reads as a dotted line: join the dots before opening.
        if (black) {
            Imgproc.morphologyEx(mask, mask, Imgproc.MORPH_CLOSE,
                    Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, new Size(3, 3)));
        }
        // Opening removes printed stripes and lettering.
        Imgproc.morphologyEx(mask, mask, Imgproc.MORPH_OPEN,
                Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE,
                        fixedColor == null ? new Size(5, 5) : new Size(3, 3)));   // black wires are thin
        Mat labels = new Mat(), stats = new Mat(), centroids = new Mat();
        int count = Imgproc.connectedComponentsWithStats(mask, labels, stats, centroids);
        for (int label = 1; label < count && seen.size() < MAX_WIRES; label++) {
            int area = (int) stats.get(label, Imgproc.CC_STAT_AREA)[0];
            int width = (int) stats.get(label, Imgproc.CC_STAT_WIDTH)[0];
            int height = (int) stats.get(label, Imgproc.CC_STAT_HEIGHT)[0];
            if (area < PITCH * PITCH * .5 || Math.max(width, height) < PITCH * 1.8) continue;
            Jumper jumper = ends(labels, label, hsv, lattice);
            if (jumper == null) continue;
            if (black) {
                // Short dark blobs are plungers and shadows.
                float[] ends = jumper.framePoints;
                boolean toRail = jumper.holeA.startsWith("R") || jumper.holeB.startsWith("R");
                if (lattice.pitchDistance(new float[]{ends[0], ends[1]}, new float[]{ends[2], ends[3]})
                        < (toRail ? MIN_BLACK_RAIL_WIRE_PITCHES : MIN_BLACK_WIRE_PITCHES)) continue;
            }
            if (fixedColor != null) jumper = jumper.withColor(fixedColor);
            seen.add(jumper);
            detail.append(jumper.color).append(' ').append(jumper.key()).append("; ");
        }
        labels.release();
        stats.release();
        centroids.release();
    }

    /** A wire whose hue sits where two bands overlap is found twice: keep one. */
    private static void dropDuplicates(List<Jumper> wires) {
        for (int i = 0; i < wires.size(); i++) {
            for (int j = wires.size() - 1; j > i; j--) {
                if (sameWire(wires.get(i), wires.get(j))) wires.remove(j);
            }
        }
    }

    /**
     * Joins same-color pieces split by glare: nearly touching, and continuing each other.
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
                if (lattice.pitchDistance(end(a, endA), end(b, endB)) > MAX_WIRE_GAP_PITCHES)
                    continue;
                float[] farA = end(a, 1 - endA), farB = end(b, 1 - endB);
                if (lattice.pitchDistance(farA, farB) < (lengthA + lengthB) * MIN_CONTINUATION)
                    continue;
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
            for (int i = 0; i < corners.length; i++)
                corners[i] = toCanonical(area[i * 2], area[i * 2 + 1]);
            Imgproc.fillConvexPoly(mask, new MatOfPoint(corners), new Scalar(0));
        }
    }

    /**
     * Clears the band between the resistor's leads.
     */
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
                if (row[x] == label) {
                    pixels.add(new int[]{x, y});
                    cx += x;
                    cy += y;
                }
            }
        }
        if (pixels.size() < 10) return null;
        cx /= pixels.size();
        cy /= pixels.size();
        int[] a = farthest(pixels, cx, cy);
        int[] b = farthest(pixels, a[0], a[1]);
        if (Math.hypot(a[0] - b[0], a[1] - b[1]) < PITCH * 1.8) return null;
        double length = Math.hypot(a[0] - b[0], a[1] - b[1]);   // thin: little area per length
        if (pixels.size() / length > PITCH * 1.2) return null;
        // A wire to the Arduino leaves the board past the outer rail: that end is OFF. Only a
        // wire into a row counts; leads into a rail are the power lead detector's.
        boolean offA = offBoard(a), offB = offBoard(b);
        if (offA && offB) return null;
        String holeA = offA ? OFF : nearestHole(lattice, a, b), holeB = offB ? OFF : nearestHole(lattice, b, a);
        if (holeA == null || holeB == null || holeA.equals(holeB)) return null;
        if ((offA || offB) && !(offA ? holeB : holeA).matches("[A-J]\\d+")) return null;
        String color = dominantColor(pixels, hsv);
        // A short blue blob is the resistor body.
        if (color.equals("blue") && length < PITCH * RESISTOR_BODY_MAX_PITCHES) return null;
        float[] fa = framePoint(lattice, a), fb = framePoint(lattice, b);
        return new Jumper(holeA, holeB, new float[]{fa[0], fa[1], fb[0], fb[1]}, color);
    }

    /** Beyond the outer rail by more than about a hole (wires leave across the rails). */
    private static boolean offBoard(int[] pixel) {
        double rowPosition = latticeOf(pixel)[1];
        return rowPosition < BreadboardLattice.railPosition("RA2") - OFF_BOARD_PITCHES
                || rowPosition > BreadboardLattice.railPosition("RJ2") + OFF_BOARD_PITCHES;
    }

    private static int[] farthest(List<int[]> pixels, double x, double y) {
        int[] best = pixels.get(0);
        double bestDistance = -1;
        for (int[] p : pixels) {
            double d = Math.hypot(p[0] - x, p[1] - y);
            if (d > bestDistance) {
                bestDistance = d;
                best = p;
            }
        }
        return best;
    }

    /**
     * Terminal or rail hole, whichever is closer to the wire end.
     */
    private static String nearestHole(BreadboardLattice lattice, int[] pixel, int[] otherEnd) {
        double[] seen = latticeOf(pixel), other = latticeOf(otherEnd);
        // An upright wire end looks pushed away from the camera; it shows only at the far end.
        double[] raised = lattice.baseOf(seen[0], seen[1], WIRE_END_HEIGHT);
        double sc = seen[0] - raised[0], sr = seen[1] - raised[1];
        double dc = seen[0] - other[0], dr = seen[1] - other[1];
        double along = (dc * sc + dr * sr) / Math.max(1e-9, Math.hypot(dc, dr) * Math.hypot(sc, sr));
        double k = Math.max(0, along);
        float[] f = lattice.framePoint(seen[0] - sc * k, seen[1] - sr * k);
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

    /**
     * Most common color name over the wire's pixels (one pixel's hue flickers).
     */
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
            if (e.getValue() > bestCount) {
                bestCount = e.getValue();
                best = e.getKey();
            }
        }
        return best;
    }

    static String colorName(double hue) {
        if (hue < 0) return "colored";
        if (hue < 8 || hue >= 170) return "red";
        if (hue < 16) return "orange";   // yellow under warm light reads 18-24
        if (hue < 35) return "yellow";
        if (hue < 85) return "green";
        if (hue < 130) return "blue";
        return "purple";
    }

    /**
     * Confirms wires seen in 3 of 6 frames, keeps them through 3 misses, and votes on color.
     */
    private List<Jumper> update(List<Jumper> seen) {
        Map<String, Jumper> now = new LinkedHashMap<>();
        for (Jumper j : seen) now.put(identity(j), j);
        for (Map.Entry<String, Jumper> entry : now.entrySet()) {
            String key = entry.getKey();
            Jumper jumper = entry.getValue();
            misses.remove(key);
            Map<String, Integer> votes = colorVotes.computeIfAbsent(key, k -> new LinkedHashMap<>());
            votes.merge(jumper.color, 1, Integer::sum);
            jumper = jumper.withColor(majority(votes, jumper.color));
            entry.setValue(jumper);
            if (confirmed.containsKey(key)) {
                confirmed.put(key, jumper);
                continue;
            }
            int frames = 1;
            for (List<Jumper> past : recentFrames) {
                for (Jumper earlier : past) {
                    if (sameWire(earlier, jumper)) {
                        frames++;
                        break;
                    }
                }
            }
            if (frames >= CONFIRMATION_FRAMES) confirmed.put(key, jumper);
        }
        recentFrames.addLast(new ArrayList<>(now.values()));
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

    /** The key of the confirmed wire this one is, else its own: ends wobble as the wire arcs. */
    private String identity(Jumper jumper) {
        for (Map.Entry<String, Jumper> entry : confirmed.entrySet()) {
            if (sameWire(entry.getValue(), jumper)) return entry.getKey();
        }
        return jumper.key();
    }

    /** Same color, and both ends within one hole (or on the same side's rails). */
    public static boolean sameWire(Jumper a, Jumper b) {
        if (!a.color.equals(b.color)) return false;
        return (nearHole(a.holeA, b.holeA) && nearHole(a.holeB, b.holeB))
                || (nearHole(a.holeA, b.holeB) && nearHole(a.holeB, b.holeA));
    }

    /** "RJ1:12" and "RJ2:13" are near (one rail side, one column); so are "E14" and "D15". */
    static boolean nearHole(String a, String b) {
        if (a.equals(OFF) || b.equals(OFF)) return a.equals(b);
        boolean railA = a.startsWith("R"), railB = b.startsWith("R");
        if (railA != railB) return false;
        int columnA = Integer.parseInt(a.substring(railA ? a.indexOf(':') + 1 : 1));
        int columnB = Integer.parseInt(b.substring(railB ? b.indexOf(':') + 1 : 1));
        if (Math.abs(columnA - columnB) > 1) return false;
        if (railA) return a.charAt(1) == b.charAt(1);
        return Math.abs(Character.toUpperCase(a.charAt(0)) - Character.toUpperCase(b.charAt(0))) <= 1;
    }

    // Canonical image of the terminal strip and both rails, PITCH pixels per hole.

    private static Point toCanonical(double column, double rowPosition) {
        return new Point((column + MARGIN_COLUMNS) * PITCH, (11 + MARGIN_ROWS - rowPosition) * PITCH);
    }

    private static float[] framePoint(BreadboardLattice lattice, int[] pixel) {
        double[] at = latticeOf(pixel);
        return lattice.framePoint(at[0], at[1]);
    }

    private static double[] latticeOf(int[] pixel) {
        return new double[]{pixel[0] / (double) PITCH - MARGIN_COLUMNS, 11 + MARGIN_ROWS - pixel[1] / (double) PITCH};
    }

    private static Mat canonical(Bitmap frame, BreadboardLattice lattice) {
        int columns = lattice.columns;
        double minColumn = -MARGIN_COLUMNS, maxColumn = columns + MARGIN_COLUMNS;
        double minRow = -MARGIN_ROWS, maxRow = 11 + MARGIN_ROWS;
        double[][] corners = {
                {minColumn, maxRow}, {maxColumn, maxRow}, {maxColumn, minRow}, {minColumn, minRow}};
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
        rgba.release();
        rgb.release();
        src.release();
        dst.release();
        transform.release();
        return output;
    }
}
