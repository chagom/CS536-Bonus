package com.goeum.bonusglass.partb.vision;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapRegionDecoder;
import android.graphics.Rect;
import android.util.Log;

import com.goeum.bonusglass.partb.model.BoardRegion;
import com.goeum.bonusglass.partb.model.BoardTrackingResult;

import org.opencv.android.Utils;
import org.opencv.core.Mat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Fetches a full-resolution still from the glasses and returns a sharp, perspective-corrected
 * image of the breadboard. The board is located again inside the still (the still has a wider
 * field of view than the video, and the head may move while it is taken), then only the board
 * area is decoded at full resolution.
 */
public final class HighResBoardCapture {
    public static final class Result {
        public final byte[] jpeg;
        public final String detail;

        Result(byte[] jpeg, String detail) {
            this.jpeg = jpeg;
            this.detail = detail;
        }
    }

    private static final String TAG = "HighResBoardCapture";
    private static final int CONNECT_TIMEOUT_MS = 2000;
    private static final int READ_TIMEOUT_MS = 8000;
    // Detection runs on a reduced copy; the tracker analyzes at most 1280 px wide anyway.
    private static final int DETECTION_SAMPLE_SIZE = 2;
    private static final float CROP_MARGIN = .08f;
    // The tracker's quad hugs the terminal strips; widen it across the board so the power
    // rails (where the supply connects) are in the picture too.
    private static final double SHORT_AXIS_SCALE = 1.5;
    private static final double LONG_AXIS_SCALE = 1.06;
    // The still and the video differ a little in field of view, so the board's share of the
    // frame should roughly match; a large mismatch means something else (a sleeve, a keyboard)
    // was taken for the hole grid.
    private static final float MIN_AREA_RATIO_TO_VIDEO = .3f;
    private static final float MAX_AREA_RATIO_TO_VIDEO = 3.5f;
    private static final float MIN_CONFIDENCE_WITHOUT_VIDEO = .65f;

    private HighResBoardCapture() {}

    /**
     * Returns null when the still cannot be fetched or the board is not found in it.
     * @param videoCorners the board as currently tracked in the video, or null if not tracked
     */
    public static Result capture(String snapshotUrl, float[] videoCorners, int outWidth, int outHeight) {
        byte[] still;
        try {
            still = fetch(snapshotUrl);
        } catch (IOException error) {
            Log.w(TAG, "Snapshot fetch failed: " + error.getMessage());
            return null;
        }

        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(still, 0, still.length, bounds);
        int fullWidth = bounds.outWidth, fullHeight = bounds.outHeight;
        if (fullWidth <= 0 || fullHeight <= 0) return null;

        BitmapFactory.Options reduced = new BitmapFactory.Options();
        reduced.inSampleSize = DETECTION_SAMPLE_SIZE;
        Bitmap detectionFrame = BitmapFactory.decodeByteArray(still, 0, still.length, reduced);
        if (detectionFrame == null) return null;
        BoardTrackingResult board;
        try {
            board = new PlanarBreadboardTracker(new BoardRegion(0f, 0f, 1f, 1f))
                    .analyze(detectionFrame);
        } finally {
            detectionFrame.recycle();
        }
        if (!board.hasReliablePose()) {
            Log.i(TAG, "Board not found in still: " + board.detail);
            return null;
        }
        if (videoCorners != null) {
            float ratio = quadArea(board.outlineOrBoard()) / Math.max(1e-6f, quadArea(videoCorners));
            if (ratio < MIN_AREA_RATIO_TO_VIDEO || ratio > MAX_AREA_RATIO_TO_VIDEO) {
                Log.i(TAG, String.format(java.util.Locale.US,
                        "Rejected still detection: area %.2fx the video board | %s", ratio, board.detail));
                return null;
            }
        } else if (board.confidence < MIN_CONFIDENCE_WITHOUT_VIDEO) {
            Log.i(TAG, "Rejected weak still detection without a video pose: " + board.detail);
            return null;
        }

        float[] boardCorners = board.outlineCorners != null ? board.outlineCorners
                : widenAcrossBoard(board.boardCorners, fullWidth, fullHeight);
        Rect crop = cropAround(boardCorners, fullWidth, fullHeight);
        Bitmap region;
        try {
            BitmapRegionDecoder decoder = BitmapRegionDecoder.newInstance(still, 0, still.length, false);
            region = decoder.decodeRegion(crop, null);
            decoder.recycle();
        } catch (IOException error) {
            Log.w(TAG, "Region decode failed", error);
            return null;
        }
        if (region == null) return null;

        float[] cornersInCrop = new float[8];
        for (int i = 0; i < 4; i++) {
            cornersInCrop[i * 2] = (boardCorners[i * 2] * fullWidth - crop.left) / crop.width();
            cornersInCrop[i * 2 + 1] =
                    (boardCorners[i * 2 + 1] * fullHeight - crop.top) / crop.height();
        }
        Mat rectified = BoardActivityMeter.rectify(region, cornersInCrop, outWidth, outHeight);
        region.recycle();
        Bitmap output = Bitmap.createBitmap(outWidth, outHeight, Bitmap.Config.ARGB_8888);
        Utils.matToBitmap(rectified, output);
        rectified.release();
        ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
        output.compress(Bitmap.CompressFormat.JPEG, 90, jpeg);
        output.recycle();
        String detail = String.format(java.util.Locale.US,
                "still %dx%d, board crop %dx%d px", fullWidth, fullHeight, crop.width(), crop.height());
        Log.i(TAG, detail + " | " + board.detail);
        return new Result(jpeg.toByteArray(), detail);
    }

    /**
     * Scales the quad about its center, more across the board than along it. Corners are
     * ordered so that edge 0-1 is a long side (see PlanarBreadboardTracker).
     */
    private static float[] widenAcrossBoard(float[] corners, int width, int height) {
        double[] x = new double[4], y = new double[4];
        double cx = 0, cy = 0;
        for (int i = 0; i < 4; i++) {
            x[i] = corners[i * 2] * width;
            y[i] = corners[i * 2 + 1] * height;
            cx += x[i] / 4;
            cy += y[i] / 4;
        }
        double[] across = unit((x[3] + x[2] - x[0] - x[1]) / 2, (y[3] + y[2] - y[0] - y[1]) / 2);
        double[] along = unit((x[1] + x[2] - x[0] - x[3]) / 2, (y[1] + y[2] - y[0] - y[3]) / 2);
        float[] widened = new float[8];
        for (int i = 0; i < 4; i++) {
            double dx = x[i] - cx, dy = y[i] - cy;
            double a = dx * across[0] + dy * across[1];
            double b = dx * along[0] + dy * along[1];
            double px = cx + across[0] * a * SHORT_AXIS_SCALE + along[0] * b * LONG_AXIS_SCALE;
            double py = cy + across[1] * a * SHORT_AXIS_SCALE + along[1] * b * LONG_AXIS_SCALE;
            widened[i * 2] = (float) Math.max(0, Math.min(1, px / width));
            widened[i * 2 + 1] = (float) Math.max(0, Math.min(1, py / height));
        }
        return widened;
    }

    private static float quadArea(float[] corners) {
        double area = 0;
        for (int i = 0; i < 4; i++) {
            int next = (i + 1) % 4;
            area += corners[i * 2] * corners[next * 2 + 1] - corners[next * 2] * corners[i * 2 + 1];
        }
        return (float) Math.abs(area / 2);
    }

    private static double[] unit(double x, double y) {
        double length = Math.max(1e-6, Math.hypot(x, y));
        return new double[]{x / length, y / length};
    }

    private static Rect cropAround(float[] corners, int width, int height) {
        float minX = 1, minY = 1, maxX = 0, maxY = 0;
        for (int i = 0; i < 4; i++) {
            minX = Math.min(minX, corners[i * 2]);
            maxX = Math.max(maxX, corners[i * 2]);
            minY = Math.min(minY, corners[i * 2 + 1]);
            maxY = Math.max(maxY, corners[i * 2 + 1]);
        }
        float marginX = (maxX - minX) * CROP_MARGIN, marginY = (maxY - minY) * CROP_MARGIN;
        int left = Math.max(0, (int) Math.floor((minX - marginX) * width));
        int top = Math.max(0, (int) Math.floor((minY - marginY) * height));
        int right = Math.min(width, (int) Math.ceil((maxX + marginX) * width));
        int bottom = Math.min(height, (int) Math.ceil((maxY + marginY) * height));
        return new Rect(left, top, Math.max(left + 1, right), Math.max(top + 1, bottom));
    }

    private static byte[] fetch(String url) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        try {
            connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(READ_TIMEOUT_MS);
            int status = connection.getResponseCode();
            if (status != 200) throw new IOException("HTTP " + status);
            try (InputStream in = connection.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream(
                        Math.max(1 << 20, connection.getContentLength()));
                byte[] buffer = new byte[64 * 1024];
                int read;
                while ((read = in.read(buffer)) > 0) out.write(buffer, 0, read);
                return out.toByteArray();
            }
        } finally {
            connection.disconnect();
        }
    }
}
