package com.goeum.bonusglass.partb.vision;

import android.graphics.Bitmap;

import org.opencv.android.Utils;
import org.opencv.core.CvType;
import org.opencv.core.Mat;
import org.opencv.core.Point;
import org.opencv.core.Size;
import org.opencv.imgproc.Imgproc;

/** Whole-frame shift between samples, by phase correlation of small gray copies. */
final class HeadMotion {
    private static final Size SIZE = new Size(160, 120);

    private Mat previous;
    private Mat window;

    /** Shift since the last sample, as fractions of width and height; zero on the first. */
    float[] since(Bitmap frame) {
        Bitmap small = Bitmap.createScaledBitmap(frame, (int) SIZE.width, (int) SIZE.height, true);
        Mat rgba = new Mat(), gray = new Mat(), current = new Mat();

        Utils.bitmapToMat(small, rgba);

        if (small != frame) small.recycle();

        Imgproc.cvtColor(rgba, gray, Imgproc.COLOR_RGBA2GRAY);
        gray.convertTo(current, CvType.CV_32F);
        rgba.release();
        gray.release();

        if (window == null) {
            window = new Mat();
            Imgproc.createHanningWindow(window, SIZE, CvType.CV_32F);
        }

        float[] shift = {0f, 0f};

        if (previous != null) {
            Point offset = Imgproc.phaseCorrelate(previous, current, window);
            shift[0] = (float) (offset.x / SIZE.width);
            shift[1] = (float) (offset.y / SIZE.height);
            previous.release();
        }

        previous = current;
        return shift;
    }

    void reset() {
        if (previous != null) previous.release();

        previous = null;
    }
}
