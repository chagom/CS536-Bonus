package com.goeum.bonusglass.partb.board;

import java.util.Set;

/**
 * Chooses the holes under a part whose legs are hidden by its body: an LED (two legs one
 * pitch apart, under the dome) or a four-leg push button (legs at the corners of its body).
 * Works in lattice coordinates: column 1..N, row position in pitches from row A.
 * Pure Java for unit tests.
 */
public final class FootprintSelector {
    public static final class Led {
        public final String holeA, holeB;
        public final double offset;
        Led(String holeA, String holeB, double offset) {
            this.holeA = holeA; this.holeB = holeB; this.offset = offset;
        }
    }

    /** Push button: each side's two legs are joined inside the button. */
    public static final class Button {
        public final String[] sideA, sideB;
        public final double offset;
        Button(String[] sideA, String[] sideB, double offset) {
            this.sideA = sideA; this.sideB = sideB; this.offset = offset;
        }
    }

    private FootprintSelector() {}

    /** Two neighboring holes (same row or same strip column) centered under the LED dome. */
    public static Led led(double centerColumn, double centerRow, int columns, Set<String> blocked) {
        LedScorer scorer = new LedScorer(centerColumn, centerRow, blocked);
        for (int row = 0; row < 10; row++) {
            double p = BreadboardLattice.rowPosition(row);
            for (int column = Math.max(1, (int) centerColumn - 3);
                 column <= Math.min(columns, (int) centerColumn + 3); column++) {
                // Legs are one hole apart, or bent to two (e.g. A18 and C18).
                for (int span = 1; span <= 2; span++) {
                    if (column + span <= columns) scorer.consider(row, column, row, column + span, p, p);
                    int other = row + span;
                    if (other < 10 && (row <= 4) == (other <= 4)) {
                        scorer.consider(row, column, other, column, p, BreadboardLattice.rowPosition(other));
                    }
                }
            }
        }
        return scorer.best;
    }

    private static final class LedScorer {
        final double centerColumn, centerRow;
        final Set<String> blocked;
        Led best;
        double bestScore = Double.MAX_VALUE;

        LedScorer(double centerColumn, double centerRow, Set<String> blocked) {
            this.centerColumn = centerColumn; this.centerRow = centerRow;
            this.blocked = blocked;
        }

        void consider(int r1, int c1, int r2, int c2, double p1, double p2) {
            String a = BreadboardLattice.name(r1, c1), b = BreadboardLattice.name(r2, c2);
            if (blocked.contains(a) || blocked.contains(b)) return;
            double offset = Math.hypot((c1 + c2) / 2.0 - centerColumn, (p1 + p2) / 2.0 - centerRow);
            if (offset > 1.3) return;
            // Slight preference for neighbouring holes, the usual way to plug an LED.
            double spread = Math.hypot(c2 - c1, p2 - p1);
            double score = offset + .2 * (spread - 1);
            if (score < bestScore) { bestScore = score; best = new Led(a, b, offset); }
        }
    }

    /**
     * LED legs from how holes changed against the empty board: two changed holes near the
     * dome (legs may be bent up to three holes apart, e.g. A18 and C18), skipping holes the
     * dome itself covers. Falls back to {@link #led} when no pair changed clearly.
     *
     * @param change        [row][column] change 0..1 against the empty board
     * @param coveredRadius holes within this distance (pitches) of the dome center are hidden
     *                      by the dome and say nothing about legs
     */
    public static Led ledFromChanges(double centerColumn, double centerRow, int columns,
                                     Set<String> blocked, double[][] change, double coveredRadius) {
        Led best = null;
        double bestScore = -1;
        for (int r1 = 0; r1 < 10; r1++) {
            for (int c1 = Math.max(1, (int) centerColumn - 4); c1 <= Math.min(columns, (int) centerColumn + 4); c1++) {
                double p1 = BreadboardLattice.rowPosition(r1);
                if (!usable(r1, c1, p1, centerColumn, centerRow, coveredRadius, blocked)) continue;
                for (int r2 = r1; r2 < 10; r2++) {
                    for (int c2 = Math.max(1, c1 - 3); c2 <= Math.min(columns, c1 + 3); c2++) {
                        if (r2 == r1 && c2 <= c1) continue;
                        double p2 = BreadboardLattice.rowPosition(r2);
                        if (Math.hypot(c2 - c1, p2 - p1) > 3.2) continue;
                        if (!usable(r2, c2, p2, centerColumn, centerRow, coveredRadius, blocked)) continue;
                        double offset = Math.hypot((c1 + c2) / 2.0 - centerColumn, (p1 + p2) / 2.0 - centerRow);
                        if (offset > 2.5) continue;
                        double score = Math.min(change[r1][c1], change[r2][c2]) - .05 * offset;
                        if (score > bestScore) {
                            bestScore = score;
                            best = new Led(BreadboardLattice.name(r1, c1), BreadboardLattice.name(r2, c2), offset);
                        }
                    }
                }
            }
        }
        return bestScore >= .3 ? best : led(centerColumn, centerRow, columns, blocked);
    }

    private static boolean usable(int row, int column, double position, double centerColumn,
                                  double centerRow, double coveredRadius, Set<String> blocked) {
        if (blocked.contains(BreadboardLattice.name(row, column))) return false;
        double distance = Math.hypot(column - centerColumn, position - centerRow);
        return distance > coveredRadius && distance < 3.5;
    }

    /**
     * Four legs at the corners of the body. A 6 mm button spans about 2 x 3 pitches (often
     * straddling the center channel, rows E and F), a 12 mm button about 2 x 5. Legs that are
     * further apart are joined inside; the button switches between the two closer pairs.
     *
     * @param sidePitches measured body side length, in pitches
     */
    public static Button button(double centerColumn, double centerRow, double sidePitches,
                                int columns, Set<String> blocked) {
        return button(centerColumn, centerRow, sidePitches, columns, blocked, null);
    }

    /** @param change [row][column] change 0..1 against the empty board, or null */
    public static Button button(double centerColumn, double centerRow, double sidePitches,
                                int columns, Set<String> blocked, double[][] change) {
        boolean large = sidePitches > 3.6;
        int[][] spans = large ? new int[][]{{2, 5}, {5, 2}} : new int[][]{{2, 3}, {3, 2}, {2, 2}};
        Button best = null;
        double bestScore = Double.MAX_VALUE;
        for (int[] span : spans) {
            int columnSpan = span[0];
            for (int c1 = Math.max(1, (int) centerColumn - columnSpan - 1);
                 c1 + columnSpan <= columns && c1 <= centerColumn + 1; c1++) {
                int c2 = c1 + columnSpan;
                for (int r1 = 0; r1 < 10; r1++) {
                    for (int r2 = r1 + 1; r2 < 10; r2++) {
                        double p1 = BreadboardLattice.rowPosition(r1), p2 = BreadboardLattice.rowPosition(r2);
                        double rowSpan = p2 - p1;
                        if (Math.abs(rowSpan - span[1]) > .01) continue;
                        double offset = Math.hypot((c1 + c2) / 2.0 - centerColumn, (p1 + p2) / 2.0 - centerRow);
                        if (offset > 1.5) continue;
                        String[] corners = {BreadboardLattice.name(r1, c1), BreadboardLattice.name(r2, c1),
                                BreadboardLattice.name(r1, c2), BreadboardLattice.name(r2, c2)};
                        boolean free = true;
                        for (String corner : corners) free &= !blocked.contains(corner);
                        if (!free) continue;
                        // Prefer the footprint whose size matches the body.
                        double sizeMismatch = Math.abs(Math.max(columnSpan, rowSpan) - sidePitches) * .3;
                        double score = offset + sizeMismatch;
                        if (change != null) {
                            // Legs changed the holes they went into.
                            double legs = (change[r1][c1] + change[r2][c1] + change[r1][c2] + change[r2][c2]) / 4;
                            score -= legs * .8;
                        }
                        if (score < bestScore) {
                            bestScore = score;
                            // The longer direction is joined inside: group legs across it.
                            best = rowSpan >= columnSpan
                                    ? new Button(new String[]{corners[0], corners[1]},
                                    new String[]{corners[2], corners[3]}, offset)
                                    : new Button(new String[]{corners[0], corners[2]},
                                    new String[]{corners[1], corners[3]}, offset);
                        }
                    }
                }
            }
        }
        return best;
    }
}
