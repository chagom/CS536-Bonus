package com.goeum.bonusglass.partb.vision;

import android.graphics.Bitmap;

import org.opencv.android.Utils;
import org.opencv.core.Core;
import org.opencv.core.CvType;
import org.opencv.core.Mat;
import org.opencv.core.Point;
import org.opencv.core.Scalar;
import org.opencv.core.Size;
import org.opencv.imgproc.Imgproc;

/** Whether a red LED near the board is lit: the densest cluster of bright red pixels. */
public final class LedGlowDetector {
    private LedGlowDetector() {
    }

    private static final Scalar RED_LOW = new Scalar(0, 120, 250);
    private static final Scalar RED_HIGH = new Scalar(20, 255, 255);
    private static final Scalar MAGENTA_LOW = new Scalar(165, 120, 250);
    private static final Scalar MAGENTA_HIGH = new Scalar(180, 255, 255);

    // The found outline can cover only part of the board, and the LED is at its edge.
    private static final double BOARD_LONG = 33, SEARCH = 1.8, WINDOW_PITCHES = 7;

    // demo-stand-kit-03/04: lit 9-20 px, unlit at most 7 px.
    private static final double LIT_MIN_PIXELS = 8, LIT_MIN_SQUARE_PITCHES = .4;

    public static final class Glow {
        public final double pixels, squarePitches;

        Glow(double pixels, double pitch) {
            this.pixels = pixels;
            this.squarePitches = pitch > 0 ? pixels / (pitch * pitch) : 0;
        }

        public boolean lit() {
            return pixels >= LIT_MIN_PIXELS && squarePitches >= LIT_MIN_SQUARE_PITCHES;
        }
    }

    /** @param outline the found board's normalized corners */
    public static Glow glow(Bitmap frame, float[] outline) {
        int w = frame.getWidth(), h = frame.getHeight();
        double cx = 0, cy = 0, longest = 0;

        for (int i = 0; i < 4; i++) {
            cx += outline[i * 2] * w / 4;
            cy += outline[i * 2 + 1] * h / 4;

            int j = (i + 1) % 4;
            longest = Math.max(longest, Math.hypot((outline[i * 2] - outline[j * 2]) * w,
                    (outline[i * 2 + 1] - outline[j * 2 + 1]) * h));
        }

        double pitch = longest / BOARD_LONG;
        double left = w, top = h, right = 0, bottom = 0;

        for (int i = 0; i < 4; i++) {
            double x = cx + (outline[i * 2] * w - cx) * SEARCH;
            double y = cy + (outline[i * 2 + 1] * h - cy) * SEARCH;

            left = Math.min(left, x);
            right = Math.max(right, x);
            top = Math.min(top, y);
            bottom = Math.max(bottom, y);
        }

        int x0 = (int) Math.max(0, left), y0 = (int) Math.max(0, top);
        int x1 = (int) Math.min(w, right), y1 = (int) Math.min(h, bottom);

        if (pitch < 1 || x1 - x0 < 4 || y1 - y0 < 4) return new Glow(0, 0);

        Bitmap crop = Bitmap.createBitmap(frame, x0, y0, x1 - x0, y1 - y0);

        Mat rgba = new Mat();
        Mat hsv = new Mat();
        Mat red = new Mat();
        Mat magenta = new Mat();
        Mat density = new Mat();

        try {
            Utils.bitmapToMat(crop, rgba);
            Imgproc.cvtColor(rgba, hsv, Imgproc.COLOR_RGBA2RGB);
            Imgproc.cvtColor(hsv, hsv, Imgproc.COLOR_RGB2HSV);

            Core.inRange(hsv, RED_LOW, RED_HIGH, red);
            Core.inRange(hsv, MAGENTA_LOW, MAGENTA_HIGH, magenta);
            Core.bitwise_or(red, magenta, red);

            red.convertTo(density, CvType.CV_32F, 1 / 255.0);

            int k = (int) Math.max(3, Math.round(WINDOW_PITCHES * pitch));
            Imgproc.boxFilter(density, density, -1, new Size(k, k), new Point(-1, -1), false);
            return new Glow(Core.minMaxLoc(density).maxVal, pitch);
        } finally {
            if (crop != frame) crop.recycle();

            rgba.release();
            hsv.release();
            red.release();
            magenta.release();
            density.release();
        }
    }
}
