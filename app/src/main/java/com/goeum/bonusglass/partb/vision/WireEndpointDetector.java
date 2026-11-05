package com.goeum.bonusglass.partb.vision;

import android.graphics.Bitmap;

import com.goeum.bonusglass.partb.model.BoardTrackingResult;
import com.goeum.bonusglass.partb.model.WireDetectionResult;

import org.opencv.android.Utils;
import org.opencv.core.Core;
import org.opencv.core.Mat;
import org.opencv.core.MatOfPoint;
import org.opencv.core.MatOfPoint2f;
import org.opencv.core.Point;
import org.opencv.core.Size;
import org.opencv.imgproc.Imgproc;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** Detects one colored low-profile wire against a rectified empty-board baseline. */
public final class WireEndpointDetector {
    private static final int BOARD_WIDTH = 640;
    private static final int BOARD_HEIGHT = 400;
    private static final int CONFIRMATION_FRAMES = 4;
    private static final int CLEAR_AFTER_MISSES = 3;
    private static final double MAX_ENDPOINT_DRIFT_PX = 18.0;
    private Mat baseline;
    private Point pendingA;
    private Point pendingB;
    private int pendingFrames;
    private int missingFrames;
    private Point confirmedA;
    private Point confirmedB;
    private WireDetectionResult confirmedResult;

    public synchronized boolean hasBaseline() { return baseline != null && !baseline.empty(); }

    public synchronized void reset() {
        if (baseline != null) baseline.release();
        baseline = null;
        resetTemporalState();
    }

    public synchronized boolean captureBaseline(Bitmap frame, BoardTrackingResult board) {
        Mat value = warp(frame, board);
        if (value == null) return false;
        reset();
        baseline = value;
        return true;
    }

    public synchronized WireDetectionResult detect(Bitmap frame, BoardTrackingResult board) {
        if (!hasBaseline() || board == null || !board.hasReliablePose()
                || board.holeCenters == null) {
            return WireDetectionResult.none("baseline or hole grid unavailable");
        }
        Mat current = warp(frame, board);
        if (current == null) return WireDetectionResult.none("board rectification failed");
        Mat difference = new Mat(), grayDifference = new Mat(), rgb = new Mat(), hsv = new Mat();
        Mat baselineRgb = new Mat(), baselineHsv = new Mat(), baselineSaturation = new Mat();
        Mat saturation = new Mat(), saturationDifference = new Mat(), saturationChanged = new Mat();
        Mat changed = new Mat(), colorful = new Mat(), mask = new Mat();
        Mat hierarchy = new Mat();
        Mat closeKernel = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, new Size(7, 7));
        Mat openKernel = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, new Size(3, 3));
        List<MatOfPoint> contours = new ArrayList<>();
        try {
            Core.absdiff(current, baseline, difference);
            Imgproc.cvtColor(difference, grayDifference, Imgproc.COLOR_RGBA2GRAY);
            Imgproc.threshold(grayDifference, changed, 24, 255, Imgproc.THRESH_BINARY);
            Imgproc.cvtColor(current, rgb, Imgproc.COLOR_RGBA2RGB);
            Imgproc.cvtColor(rgb, hsv, Imgproc.COLOR_RGB2HSV);
            Core.extractChannel(hsv, saturation, 1);
            Imgproc.cvtColor(baseline, baselineRgb, Imgproc.COLOR_RGBA2RGB);
            Imgproc.cvtColor(baselineRgb, baselineHsv, Imgproc.COLOR_RGB2HSV);
            Core.extractChannel(baselineHsv, baselineSaturation, 1);
            Core.absdiff(saturation, baselineSaturation, saturationDifference);
            Imgproc.threshold(saturationDifference, saturationChanged, 32, 255,
                    Imgproc.THRESH_BINARY);
            Imgproc.threshold(saturation, colorful, 52, 255, Imgproc.THRESH_BINARY);
            Core.bitwise_and(changed, colorful, mask);
            Core.bitwise_and(mask, saturationChanged, mask);
            Imgproc.morphologyEx(mask, mask, Imgproc.MORPH_CLOSE, closeKernel);
            Imgproc.morphologyEx(mask, mask, Imgproc.MORPH_OPEN, openKernel);
            Imgproc.findContours(mask, contours, hierarchy,
                    Imgproc.RETR_EXTERNAL, Imgproc.CHAIN_APPROX_SIMPLE);

            MatOfPoint best = null;
            double bestScore = 0;
            for (MatOfPoint contour : contours) {
                double area = Imgproc.contourArea(contour);
                if (area < 45 || area > BOARD_WIDTH * BOARD_HEIGHT * .18) continue;
                org.opencv.core.Rect box = Imgproc.boundingRect(contour);
                double elongation = Math.max(box.width, box.height)
                        / (double) Math.max(1, Math.min(box.width, box.height));
                double diagonal = Math.hypot(box.width, box.height);
                double apparentThickness = area / Math.max(1.0, diagonal);
                if (elongation < 1.8 || diagonal < 26
                        || apparentThickness < 1.5 || apparentThickness > 16.0) continue;
                double score = area * Math.min(5.0, elongation);
                if (score > bestScore) { bestScore = score; best = contour; }
            }
            if (best == null) return temporalMiss("no wire-shaped chromatic change");

            Point[] points = best.toArray();
            Point first = null, second = null;
            double longest = 0;
            for (int i = 0; i < points.length; i++) {
                for (int j = i + 1; j < points.length; j++) {
                    double distance = squaredDistance(points[i], points[j]);
                    if (distance > longest) {
                        longest = distance; first = points[i]; second = points[j];
                    }
                }
            }
            if (first == null || Math.sqrt(longest) < 20) {
                return temporalMiss("colored change is too short");
            }

            Point imageA = boardPointToImage(first, board.boardCorners);
            Point imageB = boardPointToImage(second, board.boardCorners);
            HoleMatch holeA = nearestHole(imageA, board.holeCenters);
            HoleMatch holeB = nearestHole(imageB, board.holeCenters);
            if (holeA == null || holeB == null || holeA.label.equals(holeB.label)) {
                return temporalMiss("endpoints did not snap to distinct holes");
            }
            if (holeA.distance > .025 || holeB.distance > .025) {
                return temporalMiss("wire endpoints are too far from holes");
            }
            float snapScore = (float) Math.max(0, 1.0 - (holeA.distance + holeB.distance) / .08);
            float confidence = Math.min(.95f, .45f + .5f * snapScore);
            if (confidence < .75f) return temporalMiss("wire confidence below confirmation threshold");
            WireDetectionResult candidate = new WireDetectionResult(true, holeA.label, holeB.label,
                    new float[]{(float) holeA.point.x, (float) holeA.point.y,
                            (float) holeB.point.x, (float) holeB.point.y},
                    confidence, String.format(Locale.US, "snap %.3f / %.3f",
                    holeA.distance, holeB.distance));
            return confirmCandidate(first, second, candidate);
        } finally {
            for (MatOfPoint contour : contours) contour.release();
            current.release(); difference.release(); grayDifference.release(); rgb.release(); hsv.release();
            baselineRgb.release(); baselineHsv.release(); baselineSaturation.release();
            saturation.release(); saturationDifference.release(); saturationChanged.release();
            changed.release(); colorful.release(); mask.release();
            hierarchy.release(); closeKernel.release(); openKernel.release();
        }
    }

    private WireDetectionResult confirmCandidate(Point first, Point second,
                                                  WireDetectionResult candidate) {
        missingFrames = 0;
        if (confirmedResult != null) {
            if (sameEndpoints(first, second, confirmedA, confirmedB)) return confirmedResult;
            missingFrames = 1;
            confirmedResult = null;
            confirmedA = null;
            confirmedB = null;
        }
        if (pendingA == null || !sameEndpoints(first, second, pendingA, pendingB)) {
            pendingA = first;
            pendingB = second;
            pendingFrames = 1;
            return WireDetectionResult.none("wire candidate 1/" + CONFIRMATION_FRAMES);
        }
        pendingFrames++;
        pendingA = first;
        pendingB = second;
        if (pendingFrames < CONFIRMATION_FRAMES) {
            return WireDetectionResult.none("wire candidate " + pendingFrames + "/"
                    + CONFIRMATION_FRAMES);
        }
        confirmedA = first;
        confirmedB = second;
        confirmedResult = candidate;
        pendingA = null;
        pendingB = null;
        pendingFrames = 0;
        return confirmedResult;
    }

    private WireDetectionResult temporalMiss(String detail) {
        pendingA = null;
        pendingB = null;
        pendingFrames = 0;
        if (confirmedResult != null && ++missingFrames < CLEAR_AFTER_MISSES) {
            return confirmedResult;
        }
        confirmedResult = null;
        confirmedA = null;
        confirmedB = null;
        missingFrames = 0;
        return WireDetectionResult.none(detail);
    }

    private void resetTemporalState() {
        pendingA = null;
        pendingB = null;
        pendingFrames = 0;
        missingFrames = 0;
        confirmedA = null;
        confirmedB = null;
        confirmedResult = null;
    }

    private static boolean sameEndpoints(Point a, Point b, Point expectedA, Point expectedB) {
        if (a == null || b == null || expectedA == null || expectedB == null) return false;
        boolean direct = Math.sqrt(squaredDistance(a, expectedA)) <= MAX_ENDPOINT_DRIFT_PX
                && Math.sqrt(squaredDistance(b, expectedB)) <= MAX_ENDPOINT_DRIFT_PX;
        boolean swapped = Math.sqrt(squaredDistance(a, expectedB)) <= MAX_ENDPOINT_DRIFT_PX
                && Math.sqrt(squaredDistance(b, expectedA)) <= MAX_ENDPOINT_DRIFT_PX;
        return direct || swapped;
    }

    private static Mat warp(Bitmap frame, BoardTrackingResult board) {
        if (board == null || board.boardCorners == null) return null;
        Mat source = new Mat(), output = new Mat();
        Utils.bitmapToMat(frame, source);
        Point[] corners = new Point[4];
        for (int i = 0; i < 4; i++) {
            corners[i] = new Point(board.boardCorners[i * 2] * frame.getWidth(),
                    board.boardCorners[i * 2 + 1] * frame.getHeight());
        }
        MatOfPoint2f src = new MatOfPoint2f(corners);
        MatOfPoint2f dst = new MatOfPoint2f(new Point(0, 0), new Point(BOARD_WIDTH - 1, 0),
                new Point(BOARD_WIDTH - 1, BOARD_HEIGHT - 1), new Point(0, BOARD_HEIGHT - 1));
        Mat transform = Imgproc.getPerspectiveTransform(src, dst);
        Imgproc.warpPerspective(source, output, transform, new Size(BOARD_WIDTH, BOARD_HEIGHT));
        source.release(); src.release(); dst.release(); transform.release();
        return output;
    }

    private static Point boardPointToImage(Point board, float[] corners) {
        double u = board.x / (BOARD_WIDTH - 1.0), v = board.y / (BOARD_HEIGHT - 1.0);
        double leftX = corners[0] * (1 - v) + corners[6] * v;
        double leftY = corners[1] * (1 - v) + corners[7] * v;
        double rightX = corners[2] * (1 - v) + corners[4] * v;
        double rightY = corners[3] * (1 - v) + corners[5] * v;
        return new Point(leftX * (1 - u) + rightX * u, leftY * (1 - u) + rightY * u);
    }

    private static HoleMatch nearestHole(Point endpoint, float[] holes) {
        List<Point> ordered = new ArrayList<>();
        for (int i = 0; i < holes.length; i += 2) ordered.add(new Point(holes[i], holes[i + 1]));
        ordered.sort(Comparator.comparingDouble((Point point) -> point.y)
                .thenComparingDouble(point -> point.x));
        HoleMatch best = null;
        for (int i = 0; i < ordered.size(); i++) {
            Point hole = ordered.get(i);
            double distance = Math.hypot(endpoint.x - hole.x, endpoint.y - hole.y);
            if (best == null || distance < best.distance) {
                best = new HoleMatch(String.format(Locale.US, "H%03d", i + 1), hole, distance);
            }
        }
        return best;
    }

    private static double squaredDistance(Point a, Point b) {
        double dx = a.x - b.x, dy = a.y - b.y;
        return dx * dx + dy * dy;
    }

    private static final class HoleMatch {
        final String label;
        final Point point;
        final double distance;
        HoleMatch(String label, Point point, double distance) {
            this.label = label; this.point = point; this.distance = distance;
        }
    }
}
