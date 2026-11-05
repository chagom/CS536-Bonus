package com.goeum.bonusglass.partb.vision;

import android.graphics.Bitmap;

import com.goeum.bonusglass.partb.model.BoardTrackingResult;

import org.opencv.android.Utils;
import org.opencv.core.Core;
import org.opencv.core.Mat;
import org.opencv.core.MatOfPoint2f;
import org.opencv.core.Point;
import org.opencv.core.Size;
import org.opencv.imgproc.Imgproc;

import java.io.ByteArrayOutputStream;

/**
 * Measures how much the board surface changes between samples, in board coordinates so that
 * head motion is cancelled out. Hands working on the board show up as large changes.
 */
public final class BoardActivityMeter {
    private static final int SAMPLE_WIDTH = 160;
    private static final int SAMPLE_HEIGHT = 100;
    // Compare at a coarse scale: the hole grid and corner jitter vanish, hands remain.
    private static final Size COMPARE_SIZE = new Size(40, 25);

    private Mat previous;

    public synchronized void reset() {
        if (previous != null) previous.release();
        previous = null;
    }

    /** Mean absolute gray-level change (0-255) since the last sample, or -1 without a pose. */
    public synchronized float update(Bitmap frame, BoardTrackingResult board) {
        if (board == null || !board.hasReliablePose()) {
            reset();
            return -1f;
        }
        Mat rectified = rectify(frame, board.boardCorners, SAMPLE_WIDTH, SAMPLE_HEIGHT);
        Mat gray = new Mat();
        Imgproc.cvtColor(rectified, gray, Imgproc.COLOR_RGBA2GRAY);
        Imgproc.GaussianBlur(gray, gray, new Size(9, 9), 3);
        Imgproc.resize(gray, gray, COMPARE_SIZE, 0, 0, Imgproc.INTER_AREA);
        rectified.release();
        float activity = -1f;
        if (previous != null) {
            Mat diff = new Mat();
            Core.absdiff(gray, previous, diff);
            activity = (float) Core.mean(diff).val[0];
            diff.release();
            previous.release();
        }
        previous = gray;
        return activity;
    }

    /** Perspective-corrects the board into a width x height RGBA image. */
    public static Mat rectify(Bitmap frame, float[] corners, int width, int height) {
        Mat source = new Mat(), output = new Mat();
        Utils.bitmapToMat(frame, source);
        Point[] points = new Point[4];
        for (int i = 0; i < 4; i++) {
            points[i] = new Point(corners[i * 2] * frame.getWidth(),
                    corners[i * 2 + 1] * frame.getHeight());
        }
        MatOfPoint2f src = new MatOfPoint2f(points);
        MatOfPoint2f dst = new MatOfPoint2f(new Point(0, 0), new Point(width - 1, 0),
                new Point(width - 1, height - 1), new Point(0, height - 1));
        Mat transform = Imgproc.getPerspectiveTransform(src, dst);
        Imgproc.warpPerspective(source, output, transform, new Size(width, height));
        source.release(); src.release(); dst.release(); transform.release();
        return output;
    }

    /** JPEG of the perspective-corrected board, sized for the language model. */
    public static byte[] rectifiedJpeg(Bitmap frame, float[] corners, int width, int height) {
        Mat rectified = rectify(frame, corners, width, height);
        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        Utils.matToBitmap(rectified, bitmap);
        rectified.release();
        byte[] jpeg = toJpeg(bitmap);
        bitmap.recycle();
        return jpeg;
    }

    /** JPEG of the whole frame scaled to at most maxWidth, for when the board is not tracked. */
    public static byte[] frameJpeg(Bitmap frame, int maxWidth) {
        float scale = Math.min(1f, maxWidth / (float) frame.getWidth());
        Bitmap scaled = Bitmap.createScaledBitmap(frame,
                Math.max(1, Math.round(frame.getWidth() * scale)),
                Math.max(1, Math.round(frame.getHeight() * scale)), true);
        byte[] jpeg = toJpeg(scaled);
        if (scaled != frame) scaled.recycle();
        return jpeg;
    }

    private static byte[] toJpeg(Bitmap bitmap) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out);
        return out.toByteArray();
    }
}
