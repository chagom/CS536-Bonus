package com.goeum.bonusglass.partb.vision;

import android.graphics.Bitmap;
import android.graphics.Color;

import com.goeum.bonusglass.partb.board.BreadboardLattice;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Wires that leave the board across a rail (to the Arduino), found by following each wire's own
 * color: a wire crossing the desk just past the outer rail stands out from the desk, so its color
 * is read there, then followed onto the board until it ends in a hole. A white wire on the white
 * board differs from the board only a little, but it differs consistently, which is enough to
 * follow. Works in lattice units on the frame itself (columns 1..N, row A at 0).
 */
final class OffBoardWireTracer {
    private static final double DESK_GAP = 1.6;          // pitches past the outer rail line
    private static final double SCAN_STEP = .15, TRACE_STEP = .2;
    private static final double MAX_WIRE_WIDTH = 1.2;    // pitches; wider runs are not a wire
    private static final double MIN_DESK_CONTRAST = 45;  // RGB distance from the desk
    private static final double MAX_SIDE_STEP = .45;     // pitches per trace step
    private static final int MAX_MISSES = 2;
    private static final double MIN_TRACE_PITCHES = 2.5; // desk to row A is about 5.5
    private static final double NEARER_THAN_BOARD = .45, MIN_BOARD_CONTRAST = 30;
    private static final double OUTWARD_CHECK = .9, HOLE_DARKNESS = .6;

    private OffBoardWireTracer() {
    }

    /**
     * Wires from the desk on either long side, each as (board hole, OFF).
     * @param partAreas lattice rectangles of part bodies: a white button housing would read as
     *                  more white wire, so a trace stops at their edge
     */
    static List<JumperWireDetector.Jumper> trace(Bitmap frame, BreadboardLattice lattice, List<double[]> partAreas) {
        List<JumperWireDetector.Jumper> found = new ArrayList<>();
        // A side: rows count down past RA2; J side: up past RJ2.
        found.addAll(side(frame, lattice, BreadboardLattice.railPosition("RA2") - DESK_GAP, 1, partAreas));
        found.addAll(side(frame, lattice, BreadboardLattice.railPosition("RJ2") + DESK_GAP, -1, partAreas));
        return found;
    }

    private static boolean inside(List<double[]> areas, double column, double rowPosition) {
        for (double[] a : areas) {
            double minC = Math.min(a[0], a[4]), maxC = Math.max(a[0], a[4]);
            double minR = Math.min(a[1], a[5]), maxR = Math.max(a[1], a[5]);
            if (column >= minC && column <= maxC && rowPosition >= minR && rowPosition <= maxR) return true;
        }
        return false;
    }

    /** @param toBoard +1 when the board lies at larger row positions than the desk line */
    private static List<JumperWireDetector.Jumper> side(Bitmap frame, BreadboardLattice lattice,
                                                        double deskRow, int toBoard, List<double[]> partAreas) {
        List<JumperWireDetector.Jumper> wires = new ArrayList<>();
        List<double[]> line = new ArrayList<>();   // {column, r, g, b}
        for (double c = .5; c <= lattice.columns + .5; c += SCAN_STEP) {
            int[] rgb = sample(frame, lattice, c, deskRow);
            if (rgb != null) line.add(new double[]{c, rgb[0], rgb[1], rgb[2]});
        }
        if (line.size() < 20) return wires;
        double[] desk = median(line);
        double[] board = boardColor(frame, lattice, toBoard > 0 ? 2 : 9);
        int i = 0;
        while (i < line.size()) {
            if (distance(line.get(i), desk) < MIN_DESK_CONTRAST) {
                i++;
                continue;
            }
            int start = i;
            while (i < line.size() && distance(line.get(i), desk) >= MIN_DESK_CONTRAST) i++;
            double width = line.get(i - 1)[0] - line.get(start)[0];
            if (width > MAX_WIRE_WIDTH) continue;
            double[] wire = line.get((start + i - 1) / 2);
            JumperWireDetector.Jumper jumper = follow(frame, lattice, wire, deskRow, toBoard, board, partAreas);
            if (jumper != null) wires.add(jumper);
        }
        return wires;
    }

    private static JumperWireDetector.Jumper follow(Bitmap frame, BreadboardLattice lattice, double[] start,
                                                    double deskRow, int toBoard, double[] board,
                                                    List<double[]> partAreas) {
        double[] color = {start[1], start[2], start[3]};
        // The board's own edge or lip is not a wire: a wire must look different from the board,
        // and it keeps going out across the desk (a board tab stops at once).
        if (distance3(color, board) < MIN_BOARD_CONTRAST) return null;
        if (!continuesOutward(frame, lattice, color, start[0], deskRow - toBoard * OUTWARD_CHECK)) return null;
        // Accept pixels near the wire's color and clearly nearer to it than to the board: a white
        // wire is close to the board's color, and the trace must stop where the wire ends.
        double accept = .5 * distance3(color, board);
        double c = start[0], r = deskRow, endC = c, endR = r;
        int misses = 0;
        double limit = toBoard > 0 ? BreadboardLattice.rowPosition(4) + .6 : BreadboardLattice.rowPosition(5) - .6;
        while (misses <= MAX_MISSES && (toBoard > 0 ? r < limit : r > limit)) {
            r += toBoard * TRACE_STEP;
            double bestC = c, best = Double.MAX_VALUE, bestToBoard = 0;
            for (double dc = -MAX_SIDE_STEP; dc <= MAX_SIDE_STEP + 1e-9; dc += .075) {
                int[] rgb = sample(frame, lattice, c + dc, r);
                if (rgb == null) continue;
                double[] p = {rgb[0], rgb[1], rgb[2]};
                double d = distance3(color, p);
                if (d < best) {
                    best = d;
                    bestC = c + dc;
                    bestToBoard = distance3(board, p);
                }
            }
            if (inside(partAreas, bestC, r)) break;   // a part body, not more wire
            // A wire hides the holes it covers: a hole showing on its path means it ended there.
            if (holeShows(frame, lattice, bestC, r, board)) break;
            if (best <= accept && best < NEARER_THAN_BOARD * bestToBoard) {
                c = bestC;
                endC = c;
                endR = r;
                misses = 0;
            } else {
                misses++;
            }
        }
        if (Math.abs(endR - deskRow) < MIN_TRACE_PITCHES) return null;
        float[] f = lattice.framePoint(endC, endR);
        String hole = lattice.nearestHole(f[0], f[1]);
        if (hole == null) return null;
        int row = Character.toUpperCase(hole.charAt(0)) - 'A';
        if (toBoard > 0 ? row > 4 : row < 5) return null;   // ends on its own half
        float[] deskPoint = lattice.framePoint(start[0], deskRow);
        return new JumperWireDetector.Jumper(hole, JumperWireDetector.OFF,
                new float[]{f[0], f[1], deskPoint[0], deskPoint[1]}, colorName(color));
    }

    private static boolean continuesOutward(Bitmap frame, BreadboardLattice lattice, double[] color,
                                            double column, double rowPosition) {
        for (double dc = -MAX_SIDE_STEP; dc <= MAX_SIDE_STEP + 1e-9; dc += .075) {
            int[] rgb = sample(frame, lattice, column + dc, rowPosition);
            if (rgb != null && distance3(color, new double[]{rgb[0], rgb[1], rgb[2]}) < MIN_DESK_CONTRAST) return true;
        }
        return false;
    }

    /** True at a terminal hole's center when that hole is visibly dark (uncovered). */
    private static boolean holeShows(Bitmap frame, BreadboardLattice lattice, double column, double rowPosition,
                                     double[] board) {
        int row = -1;
        for (int k = 0; k < 10; k++) {
            if (Math.abs(rowPosition - BreadboardLattice.rowPosition(k)) < TRACE_STEP / 2 + 1e-9) row = k;
        }
        if (row < 0) return false;
        int[] rgb = sample(frame, lattice, Math.round(column), BreadboardLattice.rowPosition(row));
        if (rgb == null) return false;
        double brightness = (rgb[0] + rgb[1] + rgb[2]) / 3.0, plastic = (board[1] + board[2] + board[3]) / 3.0;
        return brightness < HOLE_DARKNESS * plastic;
    }

    static String colorName(double[] rgb) {
        float[] hsv = new float[3];
        Color.RGBToHSV((int) rgb[0], (int) rgb[1], (int) rgb[2], hsv);
        if (hsv[2] < .25f) return "black";
        if (hsv[1] < .2f && hsv[2] > .55f) return "white";
        return JumperWireDetector.colorName(hsv[0] / 2);   // OpenCV hue
    }

    /** Typical plastic color on a terminal row away from the parts' bodies. */
    private static double[] boardColor(Bitmap frame, BreadboardLattice lattice, double row) {
        List<double[]> samples = new ArrayList<>();
        for (double c = 1.5; c < lattice.columns; c += 1) {   // between holes
            int[] rgb = sample(frame, lattice, c, row + .5);
            if (rgb != null) samples.add(new double[]{c, rgb[0], rgb[1], rgb[2]});
        }
        return samples.isEmpty() ? new double[]{0, 200, 200, 200} : median(samples);
    }

    private static int[] sample(Bitmap frame, BreadboardLattice lattice, double column, double rowPosition) {
        float[] f = lattice.framePoint(column, rowPosition);
        int x = Math.round(f[0] * frame.getWidth()), y = Math.round(f[1] * frame.getHeight());
        if (x < 0 || y < 0 || x >= frame.getWidth() || y >= frame.getHeight()) return null;
        int p = frame.getPixel(x, y);
        return new int[]{Color.red(p), Color.green(p), Color.blue(p)};
    }

    /** Median of each color channel; entries are {position, r, g, b}. */
    private static double[] median(List<double[]> rows) {
        double[] out = new double[4];
        for (int k = 1; k < 4; k++) {
            double[] v = new double[rows.size()];
            for (int i = 0; i < v.length; i++) v[i] = rows.get(i)[k];
            Arrays.sort(v);
            out[k] = v[v.length / 2];
        }
        return out;
    }

    private static double distance(double[] a, double[] b) {
        return Math.sqrt(Math.pow(a[1] - b[1], 2) + Math.pow(a[2] - b[2], 2) + Math.pow(a[3] - b[3], 2));
    }

    private static double distance3(double[] a, double[] b) {
        return Math.sqrt(Math.pow(a[0] - b[0], 2) + Math.pow(a[1] - b[1], 2) + Math.pow(a[2] - b[2], 2));
    }
}
