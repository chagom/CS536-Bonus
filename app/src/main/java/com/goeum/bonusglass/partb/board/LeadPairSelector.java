package com.goeum.bonusglass.partb.board;

import java.util.Locale;

/**
 * Chooses the two holes a two-lead component (resistor, LED) is plugged into, given where its
 * body lies in lattice coordinates. Leads leave the body at both ends, so the holes sit
 * symmetrically about the body center, a little further apart than the body is long, roughly
 * along the body's axis. Hole occupancy (change against the empty board) breaks ties between
 * geometrically similar pairs, e.g. a straight H10-H15 versus a diagonal I10-G15.
 *
 * Lattice coordinates: column 1..N, row position in pitches from row A (see
 * {@link BreadboardLattice#rowPosition}). Pure Java for unit tests.
 */
public final class LeadPairSelector {
    public interface Occupancy {
        /** Evidence that something is plugged into a hole, 0 (unchanged) .. 1 (clearly changed). */
        double of(int rowIndex, int column);
    }

    public static final class Pair {
        public final int rowA, columnA, rowB, columnB;
        public final double score;
        public final String detail;

        Pair(int rowA, int columnA, int rowB, int columnB, double score, String detail) {
            this.rowA = rowA; this.columnA = columnA; this.rowB = rowB; this.columnB = columnB;
            this.score = score;
            this.detail = detail;
        }

        public String holeA() { return BreadboardLattice.name(rowA, columnA); }
        public String holeB() { return BreadboardLattice.name(rowB, columnB); }
    }

    private static final double MAX_MIDPOINT_OFFSET = .9;   // pitches
    private static final double MIN_EXTRA_SPAN = .2;        // pitches beyond the body length
    private static final double MAX_EXTRA_SPAN = 4.5;
    private static final double MAX_ANGLE_DEGREES = 35;

    private LeadPairSelector() {}

    /**
     * @param centerColumn  body center, lattice column
     * @param centerRow     body center, row position in pitches
     * @param axisColumn    body axis direction (any length), column component
     * @param axisRow       body axis direction, row-position component
     * @param bodyLength    body length in pitches
     * @param occupancy     hole change against the empty board, or null when no baseline
     */
    public static Pair select(double centerColumn, double centerRow, double axisColumn,
                              double axisRow, double bodyLength, int columns, Occupancy occupancy) {
        return select(centerColumn, centerRow, axisColumn, axisRow, bodyLength, columns,
                occupancy, java.util.Collections.emptySet());
    }

    /**
     * @param blocked holes already taken by something else (e.g. a jumper wire end); a lead
     *                cannot share a hole, and those holes look "changed" for that reason
     */
    public static Pair select(double centerColumn, double centerRow, double axisColumn,
                              double axisRow, double bodyLength, int columns, Occupancy occupancy,
                              java.util.Set<String> blocked) {
        double axisNorm = Math.hypot(axisColumn, axisRow);
        if (axisNorm < 1e-9) return null;
        double ac = axisColumn / axisNorm, ar = axisRow / axisNorm;
        int reach = (int) Math.ceil(bodyLength / 2 + MAX_EXTRA_SPAN / 2 + 1);
        Pair best = null;
        for (int r1 = 0; r1 < 10; r1++) {
            for (int c1 = Math.max(1, (int) centerColumn - reach);
                 c1 <= Math.min(columns, (int) centerColumn + reach + 1); c1++) {
                double p1 = BreadboardLattice.rowPosition(r1);
                // The partner is the mirror image about the body center.
                double mirrorColumn = 2 * centerColumn - c1, mirrorRow = 2 * centerRow - p1;
                for (int r2 = 0; r2 < 10; r2++) {
                    double p2 = BreadboardLattice.rowPosition(r2);
                    if (Math.abs(p2 - mirrorRow) > 1.6) continue;
                    for (int c2 = (int) Math.floor(mirrorColumn) - 1; c2 <= (int) Math.ceil(mirrorColumn) + 1; c2++) {
                        if (c2 < 1 || c2 > columns || (c2 < c1) || (c2 == c1 && r2 <= r1)) continue;
                        if (blocked.contains(BreadboardLattice.name(r1, c1))
                                || blocked.contains(BreadboardLattice.name(r2, c2))) continue;
                        Pair pair = score(r1, c1, p1, r2, c2, p2, centerColumn, centerRow,
                                ac, ar, bodyLength, occupancy);
                        if (pair != null && (best == null || pair.score > best.score)) best = pair;
                    }
                }
            }
        }
        return best;
    }

    private static Pair score(int r1, int c1, double p1, int r2, int c2, double p2,
                              double centerColumn, double centerRow, double ac, double ar,
                              double bodyLength, Occupancy occupancy) {
        double dc = c2 - c1, dr = p2 - p1, span = Math.hypot(dc, dr);
        if (span < bodyLength + MIN_EXTRA_SPAN || span > bodyLength + MAX_EXTRA_SPAN) return null;
        double midOffset = Math.hypot((c1 + c2) / 2.0 - centerColumn, (p1 + p2) / 2.0 - centerRow);
        if (midOffset > MAX_MIDPOINT_OFFSET) return null;
        double cosine = Math.abs(dc * ac + dr * ar) / span;
        double angle = Math.toDegrees(Math.acos(Math.min(1, cosine)));
        if (angle > MAX_ANGLE_DEGREES) return null;

        double centered = 1 - midOffset / MAX_MIDPOINT_OFFSET;
        double aligned = 1 - angle / MAX_ANGLE_DEGREES;
        // Prefer the shortest span that clears the body: leads are bent right at the body.
        double compact = 1 - (span - bodyLength - MIN_EXTRA_SPAN) / (MAX_EXTRA_SPAN - MIN_EXTRA_SPAN);
        double geometry = .45 * centered + .3 * aligned + .25 * compact;
        double score = geometry;
        String occupied = "no baseline";
        if (occupancy != null) {
            double a = occupancy.of(r1, c1), b = occupancy.of(r2, c2);
            // Both holes changing supports a pair, but hole change flickers with the view and a
            // lead can hide behind the body, so a well-fitting pair must survive without it.
            score = .6 * geometry + .4 * Math.min(a, b);
            occupied = String.format(Locale.US, "occupancy %.2f/%.2f", a, b);
        }
        return new Pair(r1, c1, r2, c2, score, String.format(Locale.US,
                "span %.1f, midpoint off %.2f, angle %.0f deg, %s", span, midOffset, angle, occupied));
    }
}
