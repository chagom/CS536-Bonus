package com.goeum.bonusglass.partb.calibration;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class DisplayCalibrationTest {
    /** Sensor mounted a quarter turn from the eye: rotate 90 degrees, scale, shift. */
    private static float[] truth(float x, float y) {
        return new float[]{1.5f * (1 - y) - .3f, 1.5f * x - .2f};
    }

    @Test public void recoversRotatedScaledMap() {
        List<float[]> camera = new ArrayList<>(), display = new ArrayList<>();
        float[][] samples = {{.3f, .4f}, {.6f, .45f}, {.62f, .7f}, {.28f, .68f}, {.45f, .55f}};
        for (float[] s : samples) {
            camera.add(s);
            display.add(truth(s[0], s[1]));
        }
        DisplayCalibration calibration = DisplayCalibration.fit(camera, display);
        assertNotNull(calibration);
        assertEquals(0, calibration.rmsError(camera, display), 1e-4);
        float[] expected = truth(.5f, .5f), actual = calibration.map(.5f, .5f);
        assertEquals(expected[0], actual[0], 1e-4);
        assertEquals(expected[1], actual[1], 1e-4);
    }

    @Test public void handAlignmentNoiseStaysLocal() {
        // Wearers place the cross a little off each time; the fit must not bend away from it.
        float[][] samples = {{.45f, .5f}, {.38f, .62f}, {.38f, .38f}, {.62f, .38f}, {.62f, .62f}};
        float[][] noise = {{.01f, -.008f}, {-.012f, .006f}, {.009f, .011f}, {-.007f, -.01f}, {.004f, .009f}};
        List<float[]> camera = new ArrayList<>(), display = new ArrayList<>();
        for (int i = 0; i < samples.length; i++) {
            camera.add(samples[i]);
            float[] t = truth(samples[i][0], samples[i][1]);
            display.add(new float[]{t[0] + noise[i][0], t[1] + noise[i][1]});
        }
        DisplayCalibration calibration = DisplayCalibration.fit(camera, display);
        assertNotNull(calibration);
        // A board corner outside the sampled area still lands within ~2% of the true spot.
        float[] expected = truth(.3f, .7f), actual = calibration.map(.3f, .7f);
        assertEquals(expected[0], actual[0], .02);
        assertEquals(expected[1], actual[1], .02);
    }

    @Test public void rotationBetweenNonSquareFramesIsNotSquashed() {
        // In pixels: camera 1280x960, eye 640x400; display = camera rotated 90 deg, half size.
        float camAspect = 1280f / 960f, eyeAspect = 640f / 400f;
        List<float[]> camera = new ArrayList<>(), display = new ArrayList<>();
        float[][] samples = {{.4f, .4f}, {.6f, .4f}, {.6f, .6f}, {.4f, .6f}, {.5f, .5f}};
        for (float[] c : samples) {
            camera.add(c);
            display.add(rotatedPixels(c[0], c[1]));
        }
        DisplayCalibration calibration = DisplayCalibration.fit(camera, display, camAspect, eyeAspect);
        assertNotNull(calibration);
        float[] expected = rotatedPixels(.2f, .8f), actual = calibration.map(.2f, .8f);
        assertEquals(expected[0], actual[0], 1e-3);
        assertEquals(expected[1], actual[1], 1e-3);
    }

    private static float[] rotatedPixels(float x, float y) {
        float px = x * 1280, py = y * 960;
        float u = 320 + (480 - py) * .5f, v = 200 + (px - 640) * .5f;
        return new float[]{u / 640, v / 400};
    }

    @Test public void cameraPointInvertsAndWindowChangeKeepsTheRegistration() {
        List<float[]> camera = Arrays.asList(new float[]{.3f, .4f}, new float[]{.6f, .45f},
                new float[]{.62f, .7f}, new float[]{.28f, .68f});
        List<float[]> display = new ArrayList<>();
        for (float[] c : camera) display.add(truth(c[0], c[1]));
        DisplayCalibration calibration = DisplayCalibration.fit(camera, display);
        float[] back = calibration.cameraPoint(.5f, .5f), forth = calibration.map(back[0], back[1]);
        assertEquals(.5, forth[0], 1e-4);
        assertEquals(.5, forth[1], 1e-4);
        // Zooming in 2x on the window's upper-left quarter: old = 0.5 * new + 0.
        DisplayCalibration zoomed = calibration.forNewCameraWindow(.5, .5, 0, 0);
        float[] viaOld = calibration.map(.2f, .3f), viaNew = zoomed.map(.4f, .6f);
        assertEquals(viaOld[0], viaNew[0], 1e-4);
        assertEquals(viaOld[1], viaNew[1], 1e-4);
    }

    @Test public void survivesSerialization() {
        List<float[]> camera = Arrays.asList(new float[]{.3f, .4f}, new float[]{.6f, .45f},
                new float[]{.62f, .7f}, new float[]{.28f, .68f});
        List<float[]> display = new ArrayList<>();
        for (float[] c : camera) display.add(truth(c[0], c[1]));
        DisplayCalibration original = DisplayCalibration.fit(camera, display);
        DisplayCalibration restored = DisplayCalibration.parse(original.serialize());
        float[] a = original.map(.4f, .5f), b = restored.map(.4f, .5f);
        assertEquals(a[0], b[0], 1e-6);
        assertEquals(a[1], b[1], 1e-6);
    }

    @Test public void rejectsTooFewOrCollinearPoints() {
        List<float[]> three = Arrays.asList(new float[]{0, 0}, new float[]{1, 0}, new float[]{0, 1});
        assertNull(DisplayCalibration.fit(three, three));
        List<float[]> line = Arrays.asList(new float[]{0, 0}, new float[]{.2f, .2f},
                new float[]{.4f, .4f}, new float[]{.6f, .6f});
        assertNull(DisplayCalibration.fit(line, line));
    }
}
