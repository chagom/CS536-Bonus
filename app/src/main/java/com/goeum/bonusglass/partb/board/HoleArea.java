package com.goeum.bonusglass.partb.board;

import java.util.List;
import java.util.Locale;

/**
 * The area the assistant points at, given as hole names such as "E14", as a grid box.
 */
public final class HoleArea {
    private HoleArea() {
    }

    /**
     * @return {column from, row position from, column to, row position to} around the named
     * terminal-strip holes with the margin added, or null when no name is usable
     */
    public static double[] box(List<String> holes, double margin) {
        double c0 = 1e9, r0 = 1e9, c1 = -1e9, r1 = -1e9;
        boolean any = false;
        for (String hole : holes) {
            if (hole == null) continue;
            String h = hole.trim().toUpperCase(Locale.ROOT);
            if (!h.matches("[A-J][0-9]{1,2}"))
                continue;   // rails and Arduino pins are off the grid
            int column = Integer.parseInt(h.substring(1));
            if (column < 1 || column > 63) continue;
            double row = BreadboardLattice.rowPosition(h.charAt(0) - 'A');
            c0 = Math.min(c0, column);
            c1 = Math.max(c1, column);
            r0 = Math.min(r0, row);
            r1 = Math.max(r1, row);
            any = true;
        }
        return any ? new double[]{c0 - margin, r0 - margin, c1 + margin, r1 + margin} : null;
    }
}
