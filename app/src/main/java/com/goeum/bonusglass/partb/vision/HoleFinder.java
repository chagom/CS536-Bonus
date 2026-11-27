package com.goeum.bonusglass.partb.vision;

import android.graphics.Bitmap;

import org.opencv.android.Utils;
import org.opencv.core.Mat;
import org.opencv.core.MatOfPoint;
import org.opencv.core.MatOfPoint2f;
import org.opencv.core.Point;
import org.opencv.core.Rect;
import org.opencv.core.Size;
import org.opencv.imgproc.Imgproc;

import java.util.ArrayList;
import java.util.List;

/** Breadboard hole candidates: small round dark blobs. */
final class HoleFinder {
    private HoleFinder() {
    }

    /** Blob centers in pixels of the frame scaled to width x height. */
    static List<Point> find(Bitmap frame, int width, int height) {
        Mat rgba = new Mat();
        Mat small = new Mat();
        Mat gray = new Mat();
        Mat mask = new Mat();
        Mat hierarchy = new Mat();
        List<MatOfPoint> contours = new ArrayList<>();
        List<Point> holes = new ArrayList<>();

        try {
            Utils.bitmapToMat(frame, rgba);
            Imgproc.resize(rgba, small, new Size(width, height), 0, 0, Imgproc.INTER_AREA);
            Imgproc.cvtColor(small, gray, Imgproc.COLOR_RGBA2GRAY);
            Imgproc.GaussianBlur(gray, gray, new Size(3, 3), 0);

            Imgproc.adaptiveThreshold(gray, mask, 255,
                    Imgproc.ADAPTIVE_THRESH_GAUSSIAN_C, Imgproc.THRESH_BINARY_INV, 31, 7);

            // No morphological opening: it erases the holes of a distant board.
            Imgproc.findContours(mask, contours, hierarchy, Imgproc.RETR_LIST,
                    Imgproc.CHAIN_APPROX_SIMPLE);

            double maxHoleArea = width * (double) height * .0012;

            for (MatOfPoint contour : contours) {
                if (isHole(contour, maxHoleArea)) {
                    Rect box = Imgproc.boundingRect(contour);
                    holes.add(new Point(box.x + box.width * .5, box.y + box.height * .5));
                }
            }

            return holes;
        } finally {
            for (MatOfPoint contour : contours) contour.release();

            rgba.release();
            small.release();
            gray.release();
            mask.release();
            hierarchy.release();
        }
    }

    private static boolean isHole(MatOfPoint contour, double maxArea) {
        double area = Imgproc.contourArea(contour);

        if (area < 2.0 || area > maxArea) return false;

        Rect box = Imgproc.boundingRect(contour);

        if (box.width < 2 || box.height < 2) return false;

        double aspect = box.width / (double) box.height;

        if (aspect < .45 || aspect > 2.2) return false;

        MatOfPoint2f curve = new MatOfPoint2f(contour.toArray());
        double perimeter = Imgproc.arcLength(curve, true);

        curve.release();
        return perimeter > 0 && 4.0 * Math.PI * area / (perimeter * perimeter) >= .28;
    }
}
