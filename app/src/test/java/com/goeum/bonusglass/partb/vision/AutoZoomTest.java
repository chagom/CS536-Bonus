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
        return new float[]{(float) x0, (float) y0, (float) x1, (float) y0, (float) x1, (float) y1, (float) x0, (float) y1};
    }

    @Test
    public void smallBoardIsZoomedAfterSteadyFrames() {
        AutoZoom zoom = new AutoZoom(WIDE);
        float[] small = board(.6, .6, .8, .75);
        assertNull(zoom.update(small, 0));
        assertNull(zoom.update(small, 100));
        double[] next = zoom.update(small, 200);
        assertNotNull(next);
        assertEquals(.2 / AutoZoom.FILL, next[2], 1e-6);
        assertEquals(.7, next[0], 1e-6);
        assertEquals(.675, next[1], 1e-6);
    }

    @Test
    public void zoomStopsAtTheSensorLimit() {
        AutoZoom zoom = new AutoZoom(WIDE);
        float[] tiny = board(.5, .5, .52, .52);
        zoom.update(tiny, 0);
        zoom.update(tiny, 100);
        assertEquals(1 / AutoZoom.MAX_ZOOM, zoom.update(tiny, 200)[2], 1e-6);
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
    public void settlingFramesAreIgnoredAndThenTheBoardIsSeenInTheNewWindow() {
        AutoZoom zoom = new AutoZoom(WIDE);
        float[] small = board(.4, .4, .6, .55);
        zoom.update(small, 0);
        zoom.update(small, 100);
        assertNotNull(zoom.update(small, 200));
        assertTrue(zoom.settling(500));
        assertNull(zoom.update(small, 500));
        // In the new window the same board now fills the frame: nothing more to do.
        for (int t = 1000; t < 2000; t += 100) assertNull(zoom.update(board(.2, .25, .8, .7), t));
    }

    @Test
    public void lostBoardReturnsToTheBase() {
        double[] base = {.5, .6, .5};
        AutoZoom zoom = new AutoZoom(base);
        float[] small = board(.45, .45, .55, .55);
        zoom.update(small, 0);
        zoom.update(small, 100);
        assertNotNull(zoom.update(small, 200));
        assertNull(zoom.update(null, 1000));
        assertArrayEquals(base, zoom.update(null, 200 + AutoZoom.LOST_MS + 1000), 1e-9);
        assertTrue(zoom.atBase());
        assertNull(zoom.update(null, 20_000));
    }
}
