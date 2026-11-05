package com.goeum.bonusglass.partb.board;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * A synthetic camera looks down at the board at an angle; tall things appear shifted away
 * from their legs. The lattice recovers the camera from its homography alone and undoes the
 * shift.
 */
public class HeightParallaxTest {
    private static final double ASPECT = 4.0 / 3.0, FOCAL = 2.4;   // focal in frame heights

    // Camera: board 45 pitches away along the view axis, tilted 50 degrees, slightly rotated.
    private static final double[][] R;
    private static final double[] T = {-15.5, -2, 60};
    static {
        double tilt = Math.toRadians(50), yaw = Math.toRadians(12);
        double[][] rx = {{1, 0, 0}, {0, Math.cos(tilt), -Math.sin(tilt)}, {0, Math.sin(tilt), Math.cos(tilt)}};
        double[][] rz = {{Math.cos(yaw), -Math.sin(yaw), 0}, {Math.sin(yaw), Math.cos(yaw), 0}, {0, 0, 1}};
        R = multiply(rx, rz);
    }

    /** Normalized frame coordinates of board point (column, rowPosition) raised by height. */
    private static double[] project(double column, double row, double height) {
        // Board "up" is -z in board coordinates so it faces the camera after rotation.
        double[] board = {column, row, -height};
        double[] camera = new double[3];
        for (int i = 0; i < 3; i++) {
            camera[i] = R[i][0] * board[0] + R[i][1] * board[1] + R[i][2] * board[2] + T[i];
        }
        double px = FOCAL * camera[0] / camera[2], py = FOCAL * camera[1] / camera[2];
        return new double[]{(px + ASPECT / 2) / ASPECT, py + .5};
    }

    private static BreadboardLattice lattice() {
        // Homography lattice -> normalized frame from the same camera (height 0).
        double[] h = new double[9];
        double[][] k = {{FOCAL / ASPECT, 0, .5}, {0, FOCAL, .5}, {0, 0, 1}};
        double[][] rt = {{R[0][0], R[0][1], T[0]}, {R[1][0], R[1][1], T[1]}, {R[2][0], R[2][1], T[2]}};
        double[][] m = multiply(k, rt);
        for (int r = 0; r < 3; r++) for (int c = 0; c < 3; c++) h[r * 3 + c] = m[r][c] / m[2][2];
        return BreadboardLattice.fromHomography(30, h);
    }

    @Test public void tallPartShiftIsPredictedAndUndone() {
        BreadboardLattice lattice = lattice();
        // An LED standing on A18/C18 (center 18, 1) with its dome 4 pitches up.
        double[] top = project(18, 1, 4);
        double[] apparent = lattice.latticePoint((float) top[0], (float) top[1]);
        double shift = Math.hypot(apparent[0] - 18, apparent[1] - 1);
        assertTrue("a tall part should look shifted, was " + shift, shift > .8);

        double[] base = lattice.baseOf(apparent[0], apparent[1], 4);
        assertNotNull(base);
        assertEquals(18, base[0], .15);
        assertEquals(1, base[1], .15);
    }

    @Test public void flatThingsAreNotMoved() {
        BreadboardLattice lattice = lattice();
        double[] base = lattice.baseOf(9.5, 6, 0);
        assertEquals(9.5, base[0], 1e-3);
        assertEquals(6, base[1], 1e-3);
    }

    private static double[][] multiply(double[][] a, double[][] b) {
        double[][] out = new double[a.length][b[0].length];
        for (int i = 0; i < a.length; i++)
            for (int j = 0; j < b[0].length; j++)
                for (int k = 0; k < b.length; k++) out[i][j] += a[i][k] * b[k][j];
        return out;
    }
}
