package com.goeum.bonusglass.partb.vision;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class AutoZoomTest {
    private static final double[] WIDE = {.5, .5, 1};

    /** A board spanning x0..x1, y0..y1 of the frame. */
    private static float[] board(double x0, double y0, double x1, double y1) {
        return new float[]{(float) x0, (float) y0, (float) x1, (float) y0, (float) x1, (float) y1,
                (float) x0, (float) y1};
    }

    /** The same sensor-fixed board as seen through a window. */
    private static float[] seen(double[] sensor, double[] window) {
        double left = window[0] - window[2] / 2, top = window[1] - window[2] / 2;
        return board((sensor[0] - left) / window[2], (sensor[1] - top) / window[2],
                (sensor[2] - left) / window[2], (sensor[3] - top) / window[2]);
    }

    /** Feeds the board until a change comes; returns it, or null after `limit` samples. */
    private static double[] next(AutoZoom zoom, double[] sensor, boolean confirmed, long[] clock) {
        for (int i = 0; i < 40; i++) {
            clock[0] += 100;
            double[] change = zoom.update(seen(sensor, zoom.window()), confirmed, clock[0]);

            if (change != null) return change;
        }

        return null;
    }

    @Test
    public void smallBoardClosesInOneStepAtATime() {
        AutoZoom zoom = new AutoZoom(WIDE);
        float[] small = board(.6, .6, .8, .75);

        assertNull(zoom.update(small, 0));
        assertNull(zoom.update(small, 100));

        double[] next = zoom.update(small, 200);
        assertNotNull(next);
        assertEquals(1 / AutoZoom.STEP, next[2], 1e-6);
        assertEquals(1 - next[2] / 2, next[0], 1e-6);   // as far toward the board as fits
    }

    @Test
    public void stepsStopWhereTheBoardFillsTheFrame() {
        AutoZoom zoom = new AutoZoom(WIDE);
        double[] sensor = {.6, .6, .8, .75};
        long[] clock = {0};
        double[] last = null;

        for (double[] change; (change = next(zoom, sensor, true, clock)) != null; ) last = change;

        assertNotNull(last);
        assertEquals(.2 / AutoZoom.FILL, last[2], .2 / AutoZoom.FILL * (AutoZoom.RESIZE - 1));
        assertEquals(.7, last[0], .02);
    }

    @Test
    public void zoomStopsAtTheSensorLimit() {
        AutoZoom zoom = new AutoZoom(WIDE);
        double[] sensor = {.5, .5, .52, .52};
        long[] clock = {0};

        while (next(zoom, sensor, true, clock) != null) {
            assertTrue(zoom.window()[2] >= 1 / AutoZoom.MAX_ZOOM - 1e-9);
        }

        assertEquals(1 / AutoZoom.MAX_ZOOM, zoom.window()[2], 1e-6);
    }

    @Test
    public void windowStaysOnTheSensor() {
        AutoZoom zoom = new AutoZoom(WIDE);
        float[] corner = board(.9, .9, 1, 1);

        zoom.update(corner, 0);
        zoom.update(corner, 100);

        double[] next = zoom.update(corner, 200);
        assertTrue(next[0] + next[2] / 2 <= 1 + 1e-9);
        assertTrue(next[1] + next[2] / 2 <= 1 + 1e-9);
    }

    @Test
    public void wellFramedBoardKeepsTheWindow() {
        AutoZoom zoom = new AutoZoom(WIDE);
        float[] framed = board(.2, .25, .8, .75);

        for (int t = 0; t < 10; t++) assertNull(zoom.update(framed, t * 100L));
    }

    @Test
    public void settlingFramesAreIgnored() {
        AutoZoom zoom = new AutoZoom(WIDE);
        float[] small = board(.4, .4, .6, .55);

        zoom.update(small, 0);
        zoom.update(small, 100);
        assertNotNull(zoom.update(small, 200));
        assertTrue(zoom.settling(500));
        assertNull(zoom.update(small, 500));
    }

    @Test
    public void lostBoardStepsBackOneLevelAtATime() {
        double[] base = {.5, .6, .5};
        AutoZoom zoom = new AutoZoom(base);
        double[] sensor = {.48, .58, .52, .62};
        long[] clock = {0};

        assertNotNull(next(zoom, sensor, true, clock));
        assertNotNull(next(zoom, sensor, true, clock));
        double inner = zoom.window()[2];

        long t = clock[0] + AutoZoom.SETTLE_MS;
        assertNull(zoom.update(null, t));

        double[] back = zoom.update(null, t + AutoZoom.LOST_MS + 100);
        assertNotNull(back);
        assertEquals(inner * AutoZoom.STEP, back[2], 1e-6);
        assertTrue(!zoom.atBase());

        t += AutoZoom.LOST_MS + 100 + AutoZoom.SETTLE_MS;
        assertArrayEquals(base, zoom.update(null, t + AutoZoom.LOST_MS + 100), 1e-9);
        assertTrue(zoom.atBase());
        assertNull(zoom.update(null, t + 20_000));
    }

    @Test
    public void aGuessThatTheGridNeverConfirmsStepsBackAndWaits() {
        AutoZoom zoom = new AutoZoom(WIDE);
        double[] sensor = {.45, .45, .55, .55};
        long[] clock = {0};

        assertNotNull(next(zoom, sensor, false, clock));

        // Keep seeing only the guess: after CONFIRM_MS the window widens again.
        double[] back = null;

        for (int i = 0; i < 200 && back == null; i++) {
            clock[0] += 100;
            double[] change = zoom.update(seen(sensor, zoom.window()), false, clock[0]);

            if (change != null && change[2] > zoom.window()[2] - 1e-9 && zoom.atBase()) {
                back = change;
            } else if (change != null && change[2] >= 1 - 1e-9) {
                back = change;
            }
        }

        assertNotNull(back);
        assertTrue(zoom.atBase());

        // Backing off: no closing in right away.
        clock[0] += AutoZoom.SETTLE_MS;

        for (int i = 0; i < 5; i++) {
            clock[0] += 100;
            double[] change = zoom.update(seen(sensor, zoom.window()), false, clock[0]);
            assertTrue(change == null || change[2] >= zoom.window()[2] - 1e-9);
        }
    }
}
