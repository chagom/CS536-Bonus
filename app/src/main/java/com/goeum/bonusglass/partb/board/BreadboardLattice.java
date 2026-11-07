package com.goeum.bonusglass.partb.board;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Printed-coordinate grid of a breadboard's terminal strip (rows A-J, columns 1..N) fitted to
 * the holes the tracker detected in one video frame. Converts between frame coordinates
 * (normalized 0..1 of the unrotated video frame) and hole names such as "G15", including holes
 * that are hidden under a component.
 *
 * Orientation follows the wearer's view, because the video frame itself is rotated: row A is
 * the terminal row nearest the wearer and column 1 is on the wearer's left. Set
 * {@code turnedAround} when the board lies the other way round.
 *
 * Pure Java so the fit can be unit tested on recorded frames.
 */
public final class BreadboardLattice {
    /** Row positions of A..J in pitches: A-E, the three-pitch center channel, F-J. */
    static final double[] ROW_POSITIONS = {0, 1, 2, 3, 4, 7, 8, 9, 10, 11};
    private static final int RECTIFIED_WIDTH = 640, RECTIFIED_HEIGHT = 400;
    /**
     * Power rails, two per side, measured on the half-size board: the inner rail lies 2.9
     * pitches beyond the outer terminal row (A or J), the outer rail 3.9 pitches. Each rail
     * line is one conductive strip. Names: RA1/RA2 on the row-A side (1 = inner), RJ1/RJ2 on
     * the row-J side; a rail hole is named by its line and nearest column, e.g. "RJ2:12".
     */
    public static final String[] RAIL_LINES = {"RA1", "RA2", "RJ1", "RJ2"};
    static final double[] RAIL_POSITIONS = {-2.9, -3.9, 11 + 2.9, 11 + 3.9};
    private static final int MIN_ROW_HOLES = 8;
    private static final int MIN_COLUMN_HOLES = 3;

    public final int columns;
    /** Why the last fit returned null (debugging aid). */
    public static volatile String lastFailure = "";
    /** Lattice (column, row position) -> frame. */
    private final double[] latticeToFrame;
    private final double[] frameToLattice;

    private BreadboardLattice(int columns, double[] latticeToFrame) {
        this.columns = columns;
        this.latticeToFrame = latticeToFrame;
        this.frameToLattice = invert(latticeToFrame);
    }

    /** Frame point (normalized) of lattice coordinates: column 1..N, row position 0..11 pitches. */
    public float[] framePoint(double column, double rowPosition) {
        return apply(latticeToFrame, column, rowPosition);
    }

    /**
     * The same rail hole on the line that carries the given polarity. As printed on the board in
     * use, + is the inner line on the J side (RJ1) and the outer line on the A side (RA2).
     */
    public static String supplyRailHole(String railHole, boolean positive) {
        boolean jSide = railHole.startsWith("RJ");
        String line = jSide ? (positive ? "RJ1" : "RJ2") : (positive ? "RA2" : "RA1");
        return line + railHole.substring(railHole.indexOf(':'));
    }

    /** Row position (pitches from row A) of row index 0..9. */
    public static double rowPosition(int rowIndex) {
        return ROW_POSITIONS[rowIndex];
    }

    /** Frame point of a hole such as "G15", or null for a name outside the terminal strip. */
    public float[] framePoint(String hole) {
        if (hole == null || hole.length() < 2) return null;
        int row = Character.toUpperCase(hole.charAt(0)) - 'A';
        int column;
        try {
            column = Integer.parseInt(hole.substring(1));
        } catch (NumberFormatException error) {
            return null;
        }
        if (row < 0 || row >= ROW_POSITIONS.length || column < 1 || column > columns) return null;
        return apply(latticeToFrame, column, ROW_POSITIONS[row]);
    }

    /** Lattice coordinates (column, row position in pitches) of a frame point. */
    public double[] latticePoint(float x, float y) {
        float[] p = apply(frameToLattice, x, y);
        return new double[]{p[0], p[1]};
    }

    /** Nearest terminal hole to a frame point, e.g. "G15", or null when off the strip. */
    public String nearestHole(float x, float y) {
        double[] lattice = latticePoint(x, y);
        int column = (int) Math.round(lattice[0]);
        if (column < 1 || column > columns) return null;
        int best = -1;
        double bestGap = Double.MAX_VALUE;
        for (int i = 0; i < ROW_POSITIONS.length; i++) {
            double gap = Math.abs(lattice[1] - ROW_POSITIONS[i]);
            if (gap < bestGap) { bestGap = gap; best = i; }
        }
        if (bestGap > .75) return null;
        return name(best, column);
    }

    /** Nearest power-rail hole to a frame point, e.g. "RJ2:12", or null when not on a rail. */
    public String nearestRailHole(float x, float y) {
        double[] lattice = latticePoint(x, y);
        int column = (int) Math.round(lattice[0]);
        if (column < 1 || column > columns) return null;
        int best = -1;
        double bestGap = Double.MAX_VALUE;
        for (int i = 0; i < RAIL_POSITIONS.length; i++) {
            double gap = Math.abs(lattice[1] - RAIL_POSITIONS[i]);
            if (gap < bestGap) { bestGap = gap; best = i; }
        }
        return bestGap > .6 ? null : RAIL_LINES[best] + ":" + column;
    }

    /** Row position (pitches from row A) of a rail line, or NaN for an unknown name. */
    public static double railPosition(String railLine) {
        for (int i = 0; i < RAIL_LINES.length; i++) {
            if (RAIL_LINES[i].equals(railLine)) return RAIL_POSITIONS[i];
        }
        return Double.NaN;
    }

    /**
     * Factory connections of a half-size style board: in each column A-E are joined and F-J
     * are joined, and every rail line is one strip. Rail holes are named per terminal column.
     */
    public static BreadboardDefinition definition(int columns) {
        BreadboardDefinition.Builder builder = BreadboardDefinition.builder("half-" + columns);
        for (int column = 1; column <= columns; column++) {
            for (int row = 0; row < ROW_POSITIONS.length; row++) {
                builder.addHole(name(row, column), (row < 5 ? "AE" : "FJ") + column);
            }
            for (String rail : RAIL_LINES) builder.addHole(rail + ":" + column, rail);
        }
        return builder.build();
    }

    // Frame width / height of the unrotated video (1280 x 960); needed to undo the anisotropic
    // normalized coordinates when recovering the camera's view of the board.
    private static final double FRAME_ASPECT = 4.0 / 3.0;
    // Camera focal length in frame heights at the usual zoom of about 2.7. Recovering it from
    // the grid measured 0.68 on the recording, which made the viewing-angle shift 5x too large:
    // this board is seen too frontally for that estimate to hold.
    private static final double FOCAL_HEIGHTS = 2.5;

    /**
     * Where on the board a point really stands when something {@code heightPitches} tall is
     * seen at lattice position (column, rowPosition). Tall parts (LED domes, button bodies)
     * appear shifted away from their legs when the board is seen at an angle; the camera's
     * view of the board (rotation, distance) is recovered from the grid's homography, so the shift follows the head's current viewing angle.
     */
    public double[] baseOf(double column, double rowPosition, double heightPitches) {
        double[] base = {column, rowPosition};
        for (int i = 0; i < 4; i++) {
            double[] shift = heightShift(base[0], base[1], heightPitches);
            if (shift == null) return new double[]{column, rowPosition};
            base = new double[]{column - shift[0], rowPosition - shift[1]};
        }
        return base;
    }

    /** Debug: recovered focal length (frame heights), board tilt and distance (pitches). */
    public String poseSummary() {
        double[] pose = cameraPose();
        if (pose == null) return "no pose";
        double[] r3 = {pose[6], pose[7], pose[8]};
        double tilt = Math.toDegrees(Math.acos(Math.min(1, Math.abs(r3[2]) / norm(r3))));
        return String.format(Locale.US, "focal %.2f heights, tilt %.0f deg, distance %.0f pitches",
                pose[12], tilt, norm(new double[]{pose[9], pose[10], pose[11]}));
    }

    /** Apparent lattice displacement of a point raised {@code heightPitches} above (column, row). */
    double[] heightShift(double column, double rowPosition, double heightPitches) {
        double[] pose = cameraPose();
        if (pose == null) return null;
        // pose = r1(3), r2(3), r3(3), t(3), focal
        double f = pose[12];
        double[] point = new double[3];
        for (int k = 0; k < 3; k++) {
            point[k] = column * pose[k] + rowPosition * pose[3 + k] + heightPitches * pose[6 + k] + pose[9 + k];
        }
        if (point[2] <= 1e-9) return null;
        // Back to normalized frame coordinates, then onto the board plane.
        double px = f * point[0] / point[2], py = f * point[1] / point[2];
        float x = (float) ((px + FRAME_ASPECT / 2) / FRAME_ASPECT), y = (float) (py + .5);
        double[] apparent = latticePoint(x, y);
        return new double[]{apparent[0] - column, apparent[1] - rowPosition};
    }

    /**
     * Camera pose from the homography with a known focal length (principal point at the frame
     * center, square pixels): {r1, r2, r3, t, f} with r3 pointing from the board toward the
     * camera, in pitch units. Coordinates are frame-height units centered on the frame.
     */
    private double[] cameraPose() {
        // G: lattice -> centered frame coordinates (x scaled by the aspect, y in heights).
        double[] g = latticeToFrame.clone();
        double ax = FRAME_ASPECT;
        for (int c = 0; c < 3; c++) {
            g[c] = ax * g[c] - (ax / 2) * g[6 + c];
            g[3 + c] = g[3 + c] - .5 * g[6 + c];
        }
        double f = FOCAL_HEIGHTS;
        double[] h1 = {g[0] / f, g[3] / f, g[6]}, h2 = {g[1] / f, g[4] / f, g[7]}, h3 = {g[2] / f, g[5] / f, g[8]};
        double scale = 2 / (norm(h1) + norm(h2));
        double[] r1 = times(h1, scale), r2 = times(h2, scale), t = times(h3, scale);
        if (t[2] < 0) { r1 = times(r1, -1); r2 = times(r2, -1); t = times(t, -1); }
        double[] r3 = {r1[1] * r2[2] - r1[2] * r2[1], r1[2] * r2[0] - r1[0] * r2[2], r1[0] * r2[1] - r1[1] * r2[0]};
        double length = norm(r3);
        r3 = times(r3, 1 / length);
        // "Up" from the board must point toward the camera (the camera sits at the origin).
        if (r3[0] * t[0] + r3[1] * t[1] + r3[2] * t[2] > 0) r3 = times(r3, -1);
        // r1/r2 have the pitch length; give the normal the same length so heights are in pitches.
        r3 = times(r3, (norm(r1) + norm(r2)) / 2);
        return new double[]{r1[0], r1[1], r1[2], r2[0], r2[1], r2[2], r3[0], r3[1], r3[2],
                t[0], t[1], t[2], f};
    }

    private static double norm(double[] v) {
        return Math.sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]);
    }

    private static double[] times(double[] v, double k) {
        return new double[]{v[0] * k, v[1] * k, v[2] * k};
    }

    /** For tests: a lattice from a known lattice -> frame homography. */
    static BreadboardLattice fromHomography(int columns, double[] latticeToFrame) {
        return new BreadboardLattice(columns, latticeToFrame);
    }

    /** Distance between two frame points in hole pitches. */
    public double pitchDistance(float[] a, float[] b) {
        double[] p = latticePoint(a[0], a[1]), q = latticePoint(b[0], b[1]);
        return Math.hypot(p[0] - q[0], p[1] - q[1]);
    }

    public static String name(int rowIndex, int column) {
        return String.format(Locale.US, "%c%d", (char) ('A' + rowIndex), column);
    }

    /**
     * Fits the lattice.
     * @param holes        detected hole centers x0,y0,x1,y1,... (normalized frame coordinates)
     * @param boardCorners the tracker's quad around the hole grid (normalized frame coordinates)
     * @param columns      terminal columns on this board (30 for a half-size board)
     * @param rotation     video rotation that makes the frame upright for the wearer (0 or 90)
     * @param turnedAround true when the board lies with row A away from the wearer
     * @return the lattice, or null when rows A-J or all columns cannot be found
     */
    public static BreadboardLattice fit(float[] holes, float[] boardCorners, int columns,
                                        int rotation, boolean turnedAround) {
        return fit(holes, boardCorners, columns, rotation, turnedAround, null);
    }

    /**
     * Like {@link #fit(float[], float[], int, int, boolean)}, using the previous frame's
     * lattice to settle which detected column is column 1 when the printed row letters at
     * the row ends are seen in one frame and missed in the next.
     */
    public static BreadboardLattice fit(float[] holes, float[] boardCorners, int columns,
                                        int rotation, boolean turnedAround,
                                        BreadboardLattice previous) {
        if (holes == null || boardCorners == null || holes.length < 2 * MIN_ROW_HOLES * 4) {
            lastFailure = "too few holes";
            return null;
        }
        double[] frameToRect = squareToQuadInverse(boardCorners);
        if (frameToRect == null) return null;
        int n = holes.length / 2;
        double[][] uv = new double[n][];
        for (int i = 0; i < n; i++) {
            float[] p = apply(frameToRect, holes[i * 2], holes[i * 2 + 1]);
            uv[i] = new double[]{p[0] * RECTIFIED_WIDTH, p[1] * RECTIFIED_HEIGHT};
        }
        double pitch = medianNeighborDistance(uv);
        if (pitch <= 0) return null;
        // The tracker's quad is a rectangle, not an exact perspective fit, so rows and columns
        // can lean a little in rectified space. Measure the lean from chains of neighboring
        // holes and work in de-skewed coordinates, where rows are flat and columns upright.
        double uCenter = 0, vCenter = 0;
        for (double[] p : uv) { uCenter += p[0] / n; vCenter += p[1] / n; }
        double rowSlope = chainSlope(uv, pitch, true);      // dv/du along a row
        double columnSlope = chainSlope(uv, pitch, false);  // du/dv along a column
        for (double[] p : uv) {
            double u = p[0], v = p[1];
            p[0] = u - columnSlope * (v - vCenter);
            p[1] = v - rowSlope * (u - uCenter);
        }

        // Rows: chains of neighboring holes along the row direction, so a row stays one row
        // even where perspective makes rows converge; chains at the same height are merged.
        // Then match the A..J pattern (which also tells terminal rows from rail rows).
        List<double[]> rows = rowChains(uv, pitch, uCenter);   // {center v, count}
        double[] rowFit = fitRowPattern(rows, pitch);
        if (rowFit == null) {
            StringBuilder groups = new StringBuilder();
            for (double[] row : rows) {
                groups.append(String.format(Locale.US, " %.1f(%d)", row[0] / pitch, (int) row[1]));
            }
            lastFailure = String.format(Locale.US, "rows A-J not matched: pitch %.1f px, slopes %.2f/%.2f, row groups at (pitches):%s",
                    pitch, rowSlope, columnSlope, groups);
            return null;
        }
        double vFirst = rowFit[0], rowPitch = rowFit[1];

        // Columns: holes on the ten terminal rows, indexed by a common column pitch and phase.
        List<double[]> terminal = new ArrayList<>();
        List<List<Double>> rowUs = new ArrayList<>();
        for (int r = 0; r < ROW_POSITIONS.length; r++) rowUs.add(new ArrayList<>());
        for (double[] p : uv) {
            for (int r = 0; r < ROW_POSITIONS.length; r++) {
                if (Math.abs(p[1] - (vFirst + ROW_POSITIONS[r] * rowPitch)) < rowPitch * .35) {
                    terminal.add(p);
                    rowUs.get(r).add(p[0]);
                    break;
                }
            }
        }
        double columnPitch = columnPitch(rowUs, pitch);
        double phase = circularPhase(terminal, columnPitch);
        int minIndex = Integer.MAX_VALUE, maxIndex = Integer.MIN_VALUE;
        for (double[] p : terminal) {
            int k = (int) Math.round((p[0] - phase) / columnPitch);
            minIndex = Math.min(minIndex, k);
            maxIndex = Math.max(maxIndex, k);
        }
        if (minIndex > maxIndex) return null;
        int[] counts = new int[maxIndex - minIndex + 1];
        for (double[] p : terminal) counts[(int) Math.round((p[0] - phase) / columnPitch) - minIndex]++;
        int[] run = longestRun(counts);
        int found = run[1] - run[0] + 1;
        if (found < columns) {
            lastFailure = "only " + found + " of " + columns + " columns found";
            return null;
        }
        // Row letters are printed at both ends of every row and look like faint holes, so the
        // surplus is split between the two ends.
        int extra = found - columns, trimStart = extra / 2;
        if (extra % 2 == 1 && counts[run[0]] < counts[run[1]]) trimStart++;
        if (previous != null && extra > 0) {
            trimStart = closestToPrevious(previous, frameToRect, rowSlope, columnSlope, uCenter,
                    vCenter, phase + (minIndex + run[0]) * columnPitch, columnPitch, extra,
                    vFirst + 5.5 * rowPitch, columns, trimStart);
        }
        double uFirst = phase + (minIndex + run[0] + trimStart) * columnPitch;
        double uLast = uFirst + (columns - 1) * columnPitch;
        double vLast = vFirst + ROW_POSITIONS[ROW_POSITIONS.length - 1] * rowPitch;

        // Decide which end is column 1 and which side is row A, in the wearer's view.
        double[] rectToFrame = multiply(invert(frameToRect), multiply(
                new double[]{1.0 / RECTIFIED_WIDTH, 0, 0, 0, 1.0 / RECTIFIED_HEIGHT, 0, 0, 0, 1},
                invert(new double[]{1, -columnSlope, columnSlope * vCenter,
                        -rowSlope, 1, rowSlope * uCenter, 0, 0, 1})));
        // rectToFrame now takes de-skewed rectified pixels.
        boolean flipColumns = !increasesTowardWearerRight(rectToFrame, uFirst, uLast,
                (vFirst + vLast) / 2, rotation, true);
        boolean flipRows = !increasesTowardWearerRight(rectToFrame, vFirst, vLast,
                (uFirst + uLast) / 2, rotation, false);
        if (turnedAround) { flipColumns = !flipColumns; flipRows = !flipRows; }
        double u1 = flipColumns ? uLast : uFirst, uStep = flipColumns ? -columnPitch : columnPitch;
        double vA = flipRows ? vLast : vFirst, vStep = flipRows ? -rowPitch : rowPitch;

        // lattice (c, p) -> de-skewed pixels -> rectified pixels -> normalized rectified -> frame
        double[] latticeToDeskewed = {uStep, 0, u1 - uStep, 0, vStep, vA, 0, 0, 1};
        // De-skewing was u' = u - cs (v - vc), v' = v - rs (u - uc); undo it.
        double[] skew = {1, -columnSlope, columnSlope * vCenter,
                -rowSlope, 1, rowSlope * uCenter, 0, 0, 1};
        double[] toNormalized = {1.0 / RECTIFIED_WIDTH, 0, 0, 0, 1.0 / RECTIFIED_HEIGHT, 0, 0, 0, 1};
        double[] latticeToRect = multiply(toNormalized, multiply(invert(skew), latticeToDeskewed));
        BreadboardLattice initial = new BreadboardLattice(columns, multiply(invert(frameToRect), latticeToRect));
        return refine(initial, holes, columns);
    }

    /**
     * The first fit spaces columns and rows evenly in the rectified board, which drifts toward
     * the ends when the board is seen in perspective. Each detected hole is matched to its
     * nearest named hole and a full homography (lattice -> frame) is fitted to those pairs;
     * a few rounds with a tightening match radius follow the perspective across the board.
     */
    private static BreadboardLattice refine(BreadboardLattice lattice, float[] holes, int columns) {
        double[] radii = {.4, .32, .25};
        for (double radius : radii) {
            List<double[]> pairs = new ArrayList<>();   // {column, rowPosition, x, y}
            for (int i = 0; i + 1 < holes.length; i += 2) {
                double[] at = lattice.latticePoint(holes[i], holes[i + 1]);
                int column = (int) Math.round(at[0]);
                if (column < 1 || column > columns) continue;
                double bestGap = Double.MAX_VALUE, bestRow = 0;
                for (double position : ROW_POSITIONS) {
                    double gap = Math.abs(at[1] - position);
                    if (gap < bestGap) { bestGap = gap; bestRow = position; }
                }
                if (Math.hypot(at[0] - column, bestGap) > radius) continue;
                pairs.add(new double[]{column, bestRow, holes[i], holes[i + 1]});
            }
            if (pairs.size() < 40) return lattice;
            double[] h = fitHomography(pairs);
            if (h == null) return lattice;
            lattice = new BreadboardLattice(columns, h);
        }
        return lattice;
    }

    /** Least-squares homography (normalized DLT, h33 = 1) from {u, v, x, y} pairs. */
    private static double[] fitHomography(List<double[]> pairs) {
        int n = pairs.size();
        double[] su = normalizer(pairs, 0), sx = normalizer(pairs, 2);
        double[][] ata = new double[8][8];
        double[] atb = new double[8];
        for (double[] p : pairs) {
            double u = (p[0] - su[0]) * su[2], v = (p[1] - su[1]) * su[2];
            double x = (p[2] - sx[0]) * sx[2], y = (p[3] - sx[1]) * sx[2];
            double[][] rows = {{u, v, 1, 0, 0, 0, -x * u, -x * v}, {0, 0, 0, u, v, 1, -y * u, -y * v}};
            double[] rhs = {x, y};
            for (int r = 0; r < 2; r++) {
                for (int a = 0; a < 8; a++) {
                    atb[a] += rows[r][a] * rhs[r];
                    for (int b = 0; b < 8; b++) ata[a][b] += rows[r][a] * rows[r][b];
                }
            }
        }
        double[] solution = solve(ata, atb);
        if (solution == null || n < 4) return null;
        double[] hn = {solution[0], solution[1], solution[2], solution[3], solution[4], solution[5],
                solution[6], solution[7], 1};
        // H = Tx^-1 * Hn * Tu
        double[] tu = {su[2], 0, -su[2] * su[0], 0, su[2], -su[2] * su[1], 0, 0, 1};
        double[] txInverse = {1 / sx[2], 0, sx[0], 0, 1 / sx[2], sx[1], 0, 0, 1};
        double[] h = multiply(txInverse, multiply(hn, tu));
        if (Math.abs(h[8]) < 1e-12) return null;
        for (int i = 0; i < 9; i++) h[i] /= h[8];
        return h;
    }

    /** {meanX, meanY, scale} so the points have mean distance sqrt(2) from the origin. */
    private static double[] normalizer(List<double[]> pairs, int offset) {
        double mx = 0, my = 0;
        for (double[] p : pairs) { mx += p[offset]; my += p[offset + 1]; }
        mx /= pairs.size();
        my /= pairs.size();
        double mean = 0;
        for (double[] p : pairs) mean += Math.hypot(p[offset] - mx, p[offset + 1] - my);
        mean /= pairs.size();
        return new double[]{mx, my, mean < 1e-12 ? 1 : Math.sqrt(2) / mean};
    }

    private static double[] solve(double[][] matrix, double[] rhs) {
        int n = rhs.length;
        double[][] a = new double[n][n + 1];
        for (int r = 0; r < n; r++) {
            System.arraycopy(matrix[r], 0, a[r], 0, n);
            a[r][n] = rhs[r];
        }
        for (int col = 0; col < n; col++) {
            int pivot = col;
            for (int r = col + 1; r < n; r++) if (Math.abs(a[r][col]) > Math.abs(a[pivot][col])) pivot = r;
            if (Math.abs(a[pivot][col]) < 1e-12) return null;
            double[] swap = a[col]; a[col] = a[pivot]; a[pivot] = swap;
            for (int r = 0; r < n; r++) {
                if (r == col) continue;
                double f = a[r][col] / a[col][col];
                for (int c = col; c <= n; c++) a[r][c] -= f * a[col][c];
            }
        }
        double[] x = new double[n];
        for (int r = 0; r < n; r++) x[r] = a[r][n] / a[r][r];
        return x;
    }

    /**
     * Picks how many detected columns to drop at the start so the strip's two end columns land
     * where the previous lattice had its end columns (1 and N, in either order).
     */
    private static int closestToPrevious(BreadboardLattice previous, double[] frameToRect,
                                         double rowSlope, double columnSlope, double uCenter,
                                         double vCenter, double runStartU, double columnPitch,
                                         int extra, double vMiddle, int columns, int fallback) {
        double[] deskewedToFrame = multiply(invert(frameToRect), multiply(
                new double[]{1.0 / RECTIFIED_WIDTH, 0, 0, 0, 1.0 / RECTIFIED_HEIGHT, 0, 0, 0, 1},
                invert(new double[]{1, -columnSlope, columnSlope * vCenter,
                        -rowSlope, 1, rowSlope * uCenter, 0, 0, 1})));
        int best = fallback;
        double bestError = Double.MAX_VALUE;
        for (int trim = 0; trim <= extra; trim++) {
            double first = runStartU + trim * columnPitch, last = first + (columns - 1) * columnPitch;
            float[] a = apply(deskewedToFrame, first, vMiddle), b = apply(deskewedToFrame, last, vMiddle);
            double ca = previous.latticePoint(a[0], a[1])[0], cb = previous.latticePoint(b[0], b[1])[0];
            double error = Math.min(Math.abs(ca - 1) + Math.abs(cb - columns),
                    Math.abs(ca - columns) + Math.abs(cb - 1));
            if (error < bestError) { bestError = error; best = trim; }
        }
        // Only trust the previous frame when it clearly agrees (the board barely moved).
        return bestError < 1.0 ? best : fallback;
    }

    /**
     * Column axis: true when the direction from {@code first} to {@code last} points to the
     * wearer's right. Row axis (columnsAxis=false): true when it points away from the wearer,
     * so that row A ends up nearest the wearer.
     */
    private static boolean increasesTowardWearerRight(double[] rectToFrame, double first,
                                                      double last, double across, int rotation,
                                                      boolean columnsAxis) {
        double[] a = columnsAxis ? new double[]{first, across} : new double[]{across, first};
        double[] b = columnsAxis ? new double[]{last, across} : new double[]{across, last};
        float[] fa = apply(rectToFrame, a[0], a[1]);
        float[] fb = apply(rectToFrame, b[0], b[1]);
        double[] ua = upright(fa, rotation), ub = upright(fb, rotation);
        double dx = ub[0] - ua[0], dy = ub[1] - ua[1];
        if (columnsAxis) return Math.abs(dx) >= Math.abs(dy) ? dx > 0 : dy < 0;
        // Away from the wearer is up on the upright view.
        return Math.abs(dy) >= Math.abs(dx) ? dy < 0 : dx > 0;
    }

    /** Frame point in the wearer's upright view (normalized), for a clockwise video rotation. */
    static double[] upright(float[] frame, int rotation) {
        switch (((rotation % 360) + 360) % 360) {
            case 90: return new double[]{1 - frame[1], frame[0]};
            case 180: return new double[]{1 - frame[0], 1 - frame[1]};
            case 270: return new double[]{frame[1], 1 - frame[0]};
            default: return new double[]{frame[0], frame[1]};
        }
    }

    /**
     * Median slope of chains of neighboring holes: dv/du along rows (rows=true) or du/dv
     * along columns. Chains link holes within 1.45 pitches whose offset is within 18 degrees
     * of the axis; only chains of at least five holes count.
     */
    private static double chainSlope(double[][] points, double pitch, boolean rows) {
        int n = points.length;
        int[] parent = new int[n];
        for (int i = 0; i < n; i++) parent[i] = i;
        double reach = pitch * 1.45, minAlignment = Math.cos(Math.toRadians(18));
        double[] xs = new double[n], ys = new double[n];
        for (int i = 0; i < n; i++) { xs[i] = points[i][0]; ys[i] = points[i][1]; }
        new NeighborGrid(xs, ys, reach).forEachPairWithin(reach, (i, j, du, dv, length) -> {
            if (length < 1e-6 || Math.abs(rows ? du : dv) / length < minAlignment) return;
            parent[find(parent, i)] = find(parent, j);
        });
        java.util.Map<Integer, List<double[]>> chains = new java.util.HashMap<>();
        for (int i = 0; i < n; i++) chains.computeIfAbsent(find(parent, i), k -> new ArrayList<>()).add(points[i]);
        List<Double> slopes = new ArrayList<>();
        for (List<double[]> chain : chains.values()) {
            if (chain.size() < 5) continue;
            double mx = 0, my = 0;
            for (double[] p : chain) { mx += (rows ? p[0] : p[1]) / chain.size(); my += (rows ? p[1] : p[0]) / chain.size(); }
            double sxx = 0, sxy = 0;
            for (double[] p : chain) {
                double x = (rows ? p[0] : p[1]) - mx, y = (rows ? p[1] : p[0]) - my;
                sxx += x * x; sxy += x * y;
            }
            if (sxx > 1e-6) slopes.add(sxy / sxx);
        }
        if (slopes.isEmpty()) return 0;
        Collections.sort(slopes);
        return slopes.get(slopes.size() / 2);
    }

    private static int find(int[] parent, int i) {
        while (parent[i] != i) {
            parent[i] = parent[parent[i]];
            i = parent[i];
        }
        return i;
    }

    /**
     * Row groups {v at uCenter, hole count}: holes linked to neighbors within 1.45 pitches and
     * 18 degrees of the row direction form chains; each chain's line is evaluated at uCenter,
     * and chains whose lines meet there within 0.4 pitch are one row.
     */
    private static List<double[]> rowChains(double[][] uv, double pitch, double uCenter) {
        int n = uv.length;
        int[] parent = new int[n];
        for (int i = 0; i < n; i++) parent[i] = i;
        double reach = pitch * 1.45, minAlignment = Math.cos(Math.toRadians(18));
        double[] xs = new double[n], ys = new double[n];
        for (int i = 0; i < n; i++) { xs[i] = uv[i][0]; ys[i] = uv[i][1]; }
        new NeighborGrid(xs, ys, reach).forEachPairWithin(reach, (i, j, du, dv, length) -> {
            if (length > 1e-6 && Math.abs(du) / length >= minAlignment) parent[find(parent, i)] = find(parent, j);
        });
        java.util.Map<Integer, List<double[]>> chains = new java.util.HashMap<>();
        for (int i = 0; i < n; i++) chains.computeIfAbsent(find(parent, i), k -> new ArrayList<>()).add(uv[i]);
        List<double[]> lines = new ArrayList<>();   // {v at uCenter, count}
        for (List<double[]> chain : chains.values()) {
            if (chain.size() < 3) continue;
            double mu = 0, mv = 0;
            for (double[] p : chain) { mu += p[0] / chain.size(); mv += p[1] / chain.size(); }
            double suu = 0, suv = 0;
            for (double[] p : chain) { suu += (p[0] - mu) * (p[0] - mu); suv += (p[0] - mu) * (p[1] - mv); }
            double slope = suu > 1e-6 ? suv / suu : 0;
            // Short chains carry little slope information; do not extrapolate them far.
            if (chain.size() < 6) slope = 0;
            lines.add(new double[]{mv + slope * (uCenter - mu), chain.size()});
        }
        lines.sort((x, y) -> Double.compare(x[0], y[0]));
        List<double[]> rows = new ArrayList<>();
        for (double[] line : lines) {
            double[] last = rows.isEmpty() ? null : rows.get(rows.size() - 1);
            if (last != null && line[0] - last[0] < pitch * .4) {
                last[0] = (last[0] * last[1] + line[0] * line[1]) / (last[1] + line[1]);
                last[1] += line[1];
            } else {
                rows.add(line.clone());
            }
        }
        List<double[]> kept = new ArrayList<>();
        for (double[] row : rows) if (row[1] >= MIN_ROW_HOLES) kept.add(row);
        return kept;
    }

    /** {first row center, row pitch} for the best match of the A..J pattern, or null. */
    private static double[] fitRowPattern(List<double[]> rows, double pitch) {
        if (rows.size() < 6) return null;
        int bestMatches = 0;
        double bestScore = -1, bestOffset = 0, bestScale = pitch;
        for (double factor = .8; factor <= 1.21; factor += .02) {
            double scale = pitch * factor;
            for (double[] anchor : rows) {
                for (double slot : ROW_POSITIONS) {
                    double offset = anchor[0] - slot * scale;
                    int matches = 0;
                    double score = 0;
                    for (double position : ROW_POSITIONS) {
                        double target = offset + position * scale;
                        double nearest = Double.MAX_VALUE, count = 0;
                        for (double[] row : rows) {
                            double gap = Math.abs(row[0] - target);
                            if (gap < nearest) { nearest = gap; count = row[1]; }
                        }
                        if (nearest < scale * .3) {
                            matches++;
                            score += count * (1 - nearest / (scale * .3));
                        }
                    }
                    if (matches > bestMatches || (matches == bestMatches && score > bestScore)) {
                        bestMatches = matches;
                        bestScore = score;
                        bestOffset = offset;
                        bestScale = scale;
                    }
                }
            }
        }
        return bestMatches >= 7 ? new double[]{bestOffset, bestScale} : null;
    }

    /** Median spacing between neighboring holes along the rows. */
    private static double columnPitch(List<List<Double>> rowUs, double fallback) {
        List<Double> gaps = new ArrayList<>();
        for (List<Double> us : rowUs) {
            List<Double> sorted = new ArrayList<>(us);
            Collections.sort(sorted);
            for (int i = 1; i < sorted.size(); i++) {
                double gap = sorted.get(i) - sorted.get(i - 1);
                if (gap > fallback * .6 && gap < fallback * 1.6) gaps.add(gap);
            }
        }
        if (gaps.isEmpty()) return fallback;
        Collections.sort(gaps);
        return gaps.get(gaps.size() / 2);
    }

    private static double circularPhase(List<double[]> points, double period) {
        double s = 0, c = 0;
        for (double[] p : points) {
            double angle = 2 * Math.PI * p[0] / period;
            s += Math.sin(angle);
            c += Math.cos(angle);
        }
        double phase = Math.atan2(s, c) / (2 * Math.PI) * period;
        return phase < 0 ? phase + period : phase;
    }

    /** Longest stretch of columns with enough holes, allowing single-column gaps. */
    private static int[] longestRun(int[] counts) {
        int bestStart = 0, bestEnd = -1, start = -1, lastGood = -1;
        for (int i = 0; i <= counts.length; i++) {
            boolean good = i < counts.length && counts[i] >= MIN_COLUMN_HOLES;
            if (good) {
                if (start < 0 || i - lastGood > 2) start = i;
                lastGood = i;
                if (lastGood - start > bestEnd - bestStart) { bestStart = start; bestEnd = lastGood; }
            }
        }
        return new int[]{bestStart, bestEnd};
    }

    private static double medianNeighborDistance(double[][] points) {
        if (points.length < 2) return -1;
        double[] xs = new double[points.length], ys = new double[points.length];
        double minX = Double.MAX_VALUE, maxX = -Double.MAX_VALUE;
        for (int i = 0; i < points.length; i++) {
            xs[i] = points[i][0]; ys[i] = points[i][1];
            minX = Math.min(minX, xs[i]); maxX = Math.max(maxX, xs[i]);
        }
        // Holes are spaced about 1/30 of the board; cells of 1/20 keep neighbors one ring away.
        NeighborGrid grid = new NeighborGrid(xs, ys, Math.max(4, (maxX - minX) / 20));
        List<Double> nearest = new ArrayList<>();
        for (int i = 0; i < points.length; i++) {
            double best = grid.nearestDistance(i, RECTIFIED_WIDTH);
            if (best < Double.MAX_VALUE) nearest.add(best);
        }
        if (nearest.isEmpty()) return -1;
        Collections.sort(nearest);
        return nearest.get(nearest.size() / 2);
    }

    // ---- 3x3 homographies, row-major ----

    /** Homography from normalized frame to the unit square spanned by the quad. */
    private static double[] squareToQuadInverse(float[] q) {
        double[][] a = new double[8][9];
        double[] sx = {0, 1, 1, 0}, sy = {0, 0, 1, 1};
        for (int i = 0; i < 4; i++) {
            double x = q[i * 2], y = q[i * 2 + 1], u = sx[i], v = sy[i];
            a[i * 2] = new double[]{x, y, 1, 0, 0, 0, -u * x, -u * y, u};
            a[i * 2 + 1] = new double[]{0, 0, 0, x, y, 1, -v * x, -v * y, v};
        }
        for (int col = 0; col < 8; col++) {
            int pivot = col;
            for (int r = col + 1; r < 8; r++) if (Math.abs(a[r][col]) > Math.abs(a[pivot][col])) pivot = r;
            if (Math.abs(a[pivot][col]) < 1e-12) return null;
            double[] swap = a[col]; a[col] = a[pivot]; a[pivot] = swap;
            for (int r = 0; r < 8; r++) {
                if (r == col) continue;
                double f = a[r][col] / a[col][col];
                for (int c = col; c < 9; c++) a[r][c] -= f * a[col][c];
            }
        }
        double[] h = new double[9];
        for (int r = 0; r < 8; r++) h[r] = a[r][8] / a[r][r];
        h[8] = 1;
        return h;
    }

    static float[] apply(double[] h, double x, double y) {
        double w = h[6] * x + h[7] * y + h[8];
        return new float[]{(float) ((h[0] * x + h[1] * y + h[2]) / w),
                (float) ((h[3] * x + h[4] * y + h[5]) / w)};
    }

    private static double[] multiply(double[] a, double[] b) {
        double[] out = new double[9];
        for (int r = 0; r < 3; r++)
            for (int c = 0; c < 3; c++)
                for (int k = 0; k < 3; k++) out[r * 3 + c] += a[r * 3 + k] * b[k * 3 + c];
        return out;
    }

    private static double[] invert(double[] m) {
        double a = m[0], b = m[1], c = m[2], d = m[3], e = m[4], f = m[5], g = m[6], h = m[7], i = m[8];
        double A = e * i - f * h, B = -(d * i - f * g), C = d * h - e * g;
        double det = a * A + b * B + c * C;
        return new double[]{
                A / det, -(b * i - c * h) / det, (b * f - c * e) / det,
                B / det, (a * i - c * g) / det, -(a * f - c * d) / det,
                C / det, -(a * h - b * g) / det, (a * e - b * d) / det};
    }
}
