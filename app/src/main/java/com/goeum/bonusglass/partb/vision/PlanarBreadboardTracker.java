package com.goeum.bonusglass.partb.vision;

import android.graphics.Bitmap;
import android.os.SystemClock;

import com.goeum.bonusglass.partb.board.NeighborGrid;
import com.goeum.bonusglass.partb.model.BoardTrackingResult.BoardRegion;
import com.goeum.bonusglass.partb.model.BoardTrackingResult;

import org.opencv.android.Utils;
import org.opencv.core.CvType;
import org.opencv.core.Mat;
import org.opencv.core.MatOfPoint;
import org.opencv.core.MatOfPoint2f;
import org.opencv.core.Point;
import org.opencv.core.Rect;
import org.opencv.core.Size;
import org.opencv.imgproc.Imgproc;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Finds and follows a breadboard from its regular grid of holes; no markers needed.
 */
public final class PlanarBreadboardTracker {
    // Detection
    private static final int ANALYSIS_MAX_WIDTH = 1280;   // full size: distant holes are 2-3 px
    private static final int MIN_HOLE_COUNT = 35;
    private static final float MIN_AREA_RATIO = .005f;   // a board at arm's length is 1-3% of the frame
    private static final float MAX_BOARD_AREA_SPACINGS = 1300f;   // more means holes on hands/desk
    private static final double LINK_SPACINGS = 2.2;   // wider chained the board to a nearby Arduino
    private static final int MIN_MERGE_CLUSTER = 8;   // rails and the center channel split the grid
    private static final double MERGE_DISTANCE_SPACINGS = 7.0;
    private static final double MIN_MERGE_REGULARITY = .6;   // board pieces .7-1, an Arduino about .3
    private static final int MIN_CORNER_NEIGHBORS = 2;   // lone specks must not drag a corner
    private static final int COMPLETE_BOARD_HOLES = 250;
    private static final double COMPLETE_BOARD_MAX_CV = .35;

    // Tracking
    private static final int FAILURES_BEFORE_LOST = 6;
    private static final float RELIABLE_CONFIDENCE = .50f;
    private static final float KEEP_TRACKING_CONFIDENCE = .35f;
    private static final float JITTER_SPACINGS = 3f;   // damp edge-hole flicker, follow head turns
    private static final float JITTER_NEW_WEIGHT = .4f;
    private static final float MOTION_NEW_WEIGHT = .75f;
    private static final int MAX_OUTLINE_MISSES = 6;   // blurred frames lose the row pattern
    private static final int MAX_HELD_SAMPLES = 40;   // about 10 s with the board covered
    private static final float MAX_SIZE_JUMP = .12f;   // a sudden size change means partly covered
    private static final int SIZE_CHANGE_CONFIRMATIONS = 3, SIZE_CHANGE_WINDOW = 6;
    private static final Size MOTION_SIZE = new Size(160, 120);

    // Outline: half and full-size boards are 1.95x the A-J span wide, 1.10x the columns long.
    private static final double OUTLINE_ACROSS_RATIO = 1.95;
    private static final double OUTLINE_ALONG_RATIO = 1.10;
    private static final float TERMINAL_ROW_FILL = .45f;
    private static final int MIN_TERMINAL_ROWS = 6;
    // Rows A-E and F-J in pitches; the center channel spans three.
    private static final double[] TERMINAL_ROW_PATTERN = {0, 1, 2, 3, 4, 7, 8, 9, 10, 11};

    private final BoardRegion region;
    private float[] stableCorners;
    private float[] stableOutline;
    private int outlineMisses;
    private int heldSamples;
    private int consecutiveFailures;
    private final ArrayDeque<Boolean> recentSizeJumps = new ArrayDeque<>();
    private Mat previousMotionFrame;
    private Mat motionWindow;
    private String rejectReason = "";
    private static volatile String outlineReason = "";   // for the log
    private volatile float lastShift;   // head motion since the previous sample, frame fractions

    public PlanarBreadboardTracker(BoardRegion region) {
        this.region = region;
    }

    /** How far the view moved between the last two samples, as a fraction of the frame. */
    public float lastShift() {
        return lastShift;
    }

    public synchronized void reset() {
        stableCorners = null;
        stableOutline = null;
        consecutiveFailures = 0;
        heldSamples = 0;
        recentSizeJumps.clear();
        if (previousMotionFrame != null) previousMotionFrame.release();
        previousMotionFrame = null;
    }

    public synchronized BoardTrackingResult analyze(Bitmap frame) {
        long started = SystemClock.elapsedRealtime();
        float[] motion = headMotion(frame);
        lastShift = (float) Math.hypot(motion[0], motion[1]);
        Candidate candidate = detectHoleGrid(frame);
        float required = stableCorners != null ? KEEP_TRACKING_CONFIDENCE : RELIABLE_CONFIDENCE;
        boolean weak = candidate == null || candidate.confidence < required;
        float confidence = candidate == null ? 0f : candidate.confidence;
        String detail = candidate == null ? "rejected: " + rejectReason : candidate.detail;

        // Board covered: carry the last pose along with the head.
        if (weak && stableCorners != null && heldSamples < MAX_HELD_SAMPLES) {
            consecutiveFailures++;
            double[] homography = holdPose(motion);
            if (homography != null) {
                return held(confidence, homography, started,
                        String.format(Locale.US, "held %d (board covered) | %s", heldSamples, detail));
            }
        }

        // A sudden size change means part of the board is covered, unless the grid is complete
        // (then the held pose was wrong). A change that persists is accepted.
        boolean sizeJump = !weak && stableCorners != null && sizeJumped(candidate);
        boolean heldPoseIsWrong = sizeJump && candidate.complete;
        boolean partlyCovered = sizeJump && !candidate.complete;
        int jumps = noteSizeJump(partlyCovered);
        if (partlyCovered && jumps < SIZE_CHANGE_CONFIRMATIONS && heldSamples < MAX_HELD_SAMPLES) {
            double[] homography = holdPose(motion);
            if (homography != null) {
                return held(confidence, homography, started, "held (board partly covered) | " + detail);
            }
        }
        if (partlyCovered) recentSizeJumps.clear();

        if (weak) {
            heldSamples = 0;
            consecutiveFailures++;
            boolean lost = consecutiveFailures >= FAILURES_BEFORE_LOST;
            if (lost) {
                stableCorners = null;
                stableOutline = null;
            }
            return failure(lost ? BoardTrackingResult.State.LOST : BoardTrackingResult.State.LOW_CONFIDENCE,
                    confidence, started, detail);
        }

        boolean wasTracking = stableCorners != null;
        consecutiveFailures = 0;
        heldSamples = 0;
        if (heldPoseIsWrong) {
            stableCorners = null;
            stableOutline = null;
            recentSizeJumps.clear();
        }
        stableCorners = smooth(stableCorners, candidate.corners, candidate.spacing);
        if (candidate.outline != null) {
            stableOutline = smooth(stableOutline, candidate.outline, candidate.spacing);
            outlineMisses = 0;
        } else if (++outlineMisses > MAX_OUTLINE_MISSES) {
            stableOutline = null;
        }

        double[] homography = solveHomography(stableCorners);
        if (homography == null) {
            stableCorners = null;
            consecutiveFailures = FAILURES_BEFORE_LOST;
            return failure(BoardTrackingResult.State.LOST, 0f, started, "singular homography");
        }
        return result(wasTracking ? BoardTrackingResult.State.TRACKING : BoardTrackingResult.State.DETECTED,
                candidate.confidence, stableCorners, stableOutline, projectRegion(homography),
                candidate.holeCenters, started, candidate.detail, false);
    }

    /**
     * Moves the last pose by the head motion. @return its homography, or null
     */
    private double[] holdPose(float[] motion) {
        heldSamples++;
        translate(stableCorners, motion);
        translate(stableOutline, motion);
        return solveHomography(stableCorners);
    }

    /**
     * @return how many of the recent samples had a partly-covered size jump
     */
    private int noteSizeJump(boolean jump) {
        recentSizeJumps.addLast(jump);
        while (recentSizeJumps.size() > SIZE_CHANGE_WINDOW) recentSizeJumps.removeFirst();
        int jumps = 0;
        for (boolean recent : recentSizeJumps) if (recent) jumps++;
        return jumps;
    }

    private boolean sizeJumped(Candidate candidate) {
        boolean useOutline = stableOutline != null && candidate.outline != null;
        float[] before = sides(useOutline ? stableOutline : stableCorners);
        float[] after = sides(useOutline ? candidate.outline : candidate.corners);
        return Math.abs(after[0] / Math.max(1e-6f, before[0]) - 1f) > MAX_SIZE_JUMP
                || Math.abs(after[1] / Math.max(1e-6f, before[1]) - 1f) > MAX_SIZE_JUMP;
    }

    /**
     * Whole-frame shift since the last sample (fractions of width/height).
     */
    private float[] headMotion(Bitmap frame) {
        Bitmap small = Bitmap.createScaledBitmap(frame, (int) MOTION_SIZE.width,
                (int) MOTION_SIZE.height, true);
        Mat rgba = new Mat(), gray = new Mat(), current = new Mat();
        Utils.bitmapToMat(small, rgba);
        if (small != frame) small.recycle();
        Imgproc.cvtColor(rgba, gray, Imgproc.COLOR_RGBA2GRAY);
        gray.convertTo(current, CvType.CV_32F);
        rgba.release();
        gray.release();
        if (motionWindow == null) {
            motionWindow = new Mat();
            Imgproc.createHanningWindow(motionWindow, MOTION_SIZE, CvType.CV_32F);
        }
        float[] shift = {0f, 0f};
        if (previousMotionFrame != null) {
            Point offset = Imgproc.phaseCorrelate(previousMotionFrame, current, motionWindow);
            shift[0] = (float) (offset.x / MOTION_SIZE.width);
            shift[1] = (float) (offset.y / MOTION_SIZE.height);
            previousMotionFrame.release();
        }
        previousMotionFrame = current;
        return shift;
    }

    private Candidate detectHoleGrid(Bitmap frame) {
        rejectReason = "frame too small";
        if (frame.getWidth() < 80 || frame.getHeight() < 60) return null;
        double scale = Math.min(1.0, ANALYSIS_MAX_WIDTH / (double) frame.getWidth());
        int width = Math.max(1, (int) Math.round(frame.getWidth() * scale));
        int height = Math.max(1, (int) Math.round(frame.getHeight() * scale));

        List<Point> holes = findHoles(frame, width, height);
        rejectReason = String.format(Locale.US, "no regular cluster (holeBlobs=%d)", holes.size());
        Cluster cluster = largestRegularCluster(holes, width, height);
        if (cluster == null) return null;
        List<Point> cornerPoints = withoutIsolatedPoints(cluster.points, cluster.spacing);
        if (cornerPoints.size() < MIN_HOLE_COUNT) cornerPoints = cluster.points;
        float[] corners = boardQuad(cornerPoints, width, height);
        if (corners == null) return null;
        float[] outline = boardOutline(cornerPoints, cluster.spacing, width, height);

        float areaRatio = polygonArea(corners);
        float[] side = sides(corners);
        float aspect = side[0] / Math.max(.001f, side[1]);
        if (areaRatio < MIN_AREA_RATIO || areaRatio > .92f || aspect < 1.08f || aspect > 6.5f) {
            rejectReason = String.format(Locale.US, "shape holes=%d spacing=%.1f area=%.3f aspect=%.2f",
                    cluster.points.size(), cluster.spacing, areaRatio, aspect);
            return null;
        }
        float areaSpacings = areaRatio * width * height
                / Math.max(1f, (float) (cluster.spacing * cluster.spacing));
        if (areaSpacings > MAX_BOARD_AREA_SPACINGS) {
            rejectReason = String.format(Locale.US,
                    "scattered holes=%d spacing=%.1f area=%.3f (%.0f spacings)",
                    cluster.points.size(), cluster.spacing, areaRatio, areaSpacings);
            return null;
        }

        float countScore = clamp01((cluster.points.size() - MIN_HOLE_COUNT) / 110f);
        float regularityScore = clamp01(1f - (float) cluster.spacingCv / .65f);
        float areaScore = clamp01((areaRatio - MIN_AREA_RATIO) / .05f);
        float confidence = .45f * countScore + .40f * regularityScore + .15f * areaScore;
        String detail = String.format(Locale.US, "holes=%d spacing=%.1f cv=%.2f area=%.3f outline=%s",
                cluster.points.size(), cluster.spacing, cluster.spacingCv, areaRatio,
                outline == null ? outlineReason : "ok");
        boolean complete = outline != null && cluster.points.size() >= COMPLETE_BOARD_HOLES
                && cluster.spacingCv <= COMPLETE_BOARD_MAX_CV;
        return new Candidate(corners, outline, normalized(cluster.points, width, height), confidence,
                detail, (float) (cluster.spacing / width), complete);
    }

    /**
     * Small round dark blobs, in pixels of the scaled frame.
     */
    private static List<Point> findHoles(Bitmap frame, int width, int height) {
        Mat rgba = new Mat(), small = new Mat(), gray = new Mat(), mask = new Mat(), hierarchy = new Mat();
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
            Imgproc.findContours(mask, contours, hierarchy, Imgproc.RETR_LIST, Imgproc.CHAIN_APPROX_SIMPLE);
            double maxHoleArea = width * (double) height * .0012;
            for (MatOfPoint contour : contours) {
                double area = Imgproc.contourArea(contour);
                if (area < 2.0 || area > maxHoleArea) continue;
                Rect box = Imgproc.boundingRect(contour);
                if (box.width < 2 || box.height < 2) continue;
                double aspect = box.width / (double) box.height;
                if (aspect < .45 || aspect > 2.2) continue;
                MatOfPoint2f curve = new MatOfPoint2f(contour.toArray());
                double perimeter = Imgproc.arcLength(curve, true);
                curve.release();
                if (perimeter <= 0 || 4.0 * Math.PI * area / (perimeter * perimeter) < .28)
                    continue;
                holes.add(new Point(box.x + box.width * .5, box.y + box.height * .5));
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

    private static Cluster largestRegularCluster(List<Point> points, int width, int height) {
        if (points.size() < MIN_HOLE_COUNT) return null;
        List<Double> nearest = new ArrayList<>(points.size());
        double searchRadius = Math.min(width, height) * .08;
        NeighborGrid nearGrid = gridOf(points, searchRadius / 4);
        for (int i = 0; i < points.size(); i++) {
            double best = nearGrid.nearestDistance(i, searchRadius);
            if (best < searchRadius) nearest.add(best);
        }
        if (nearest.size() < MIN_HOLE_COUNT) return null;
        Collections.sort(nearest);
        double spacing = nearest.get(nearest.size() / 2);
        if (spacing < 2.0 || spacing > Math.min(width, height) * .06) return null;
        double linkDistance = spacing * LINK_SPACINGS;

        List<List<Point>> components = connectedGroups(points, linkDistance);
        // Only a regular group can be the board: a hand can leave the Arduino's points the largest.
        List<Point> largest = null;
        for (List<Point> component : components) {
            if (component.size() >= MIN_MERGE_CLUSTER
                    && (largest == null || component.size() > largest.size())
                    && regularity(component, spacing) >= MIN_MERGE_REGULARITY) {
                largest = component;
            }
        }
        if (largest == null) return null;
        largest = mergeNearbyComponents(largest, components, spacing * MERGE_DISTANCE_SPACINGS, spacing);
        if (largest.size() < MIN_HOLE_COUNT) return null;

        double sum = 0, sumSquares = 0;
        NeighborGrid clusterGrid = gridOf(largest, spacing);
        for (int i = 0; i < largest.size(); i++) {
            double best = clusterGrid.nearestDistance(i, linkDistance);
            if (best == Double.MAX_VALUE) best = linkDistance;
            sum += best;
            sumSquares += best * best;
        }
        double mean = sum / largest.size();
        double variance = Math.max(0, sumSquares / largest.size() - mean * mean);
        return new Cluster(largest, spacing, Math.sqrt(variance) / Math.max(.001, mean));
    }

    /**
     * Groups of points chained within linkDistance, in discovery order.
     */
    private static List<List<Point>> connectedGroups(List<Point> points, double linkDistance) {
        NeighborGrid grid = gridOf(points, linkDistance);
        boolean[] visited = new boolean[points.size()];
        List<List<Point>> groups = new ArrayList<>();
        ArrayDeque<Integer> queue = new ArrayDeque<>();
        for (int start = 0; start < points.size(); start++) {
            if (visited[start]) continue;
            List<Point> group = new ArrayList<>();
            visited[start] = true;
            queue.add(start);
            while (!queue.isEmpty()) {
                int current = queue.removeFirst();
                group.add(points.get(current));
                for (int next : grid.neighbors(current, linkDistance)) {
                    if (!visited[next]) {
                        visited[next] = true;
                        queue.addLast(next);
                    }
                }
            }
            groups.add(group);
        }
        return groups;
    }

    private static List<Point> mergeNearbyComponents(List<Point> seed, List<List<Point>> components,
                                                     double mergeDistance, double spacing) {
        List<Point> merged = new ArrayList<>(seed);
        List<List<Point>> remaining = new ArrayList<>();
        for (List<Point> component : components) {
            if (component != seed && component.size() >= MIN_MERGE_CLUSTER
                    && regularity(component, spacing) >= MIN_MERGE_REGULARITY)
                remaining.add(component);
        }
        boolean grew = true;
        while (grew) {
            grew = false;
            for (int i = remaining.size() - 1; i >= 0; i--) {
                if (minimumDistance(merged, remaining.get(i)) <= mergeDistance) {
                    merged.addAll(remaining.remove(i));
                    grew = true;
                }
            }
        }
        return merged;
    }

    /**
     * Share of points whose nearest neighbor is .8 to 1.25 spacings away.
     */
    static double regularity(List<Point> points, double spacing) {
        if (points.size() < 2) return 0;
        NeighborGrid grid = gridOf(points, spacing);
        int regular = 0;
        for (int i = 0; i < points.size(); i++) {
            double nearest = grid.nearestDistance(i, spacing * 1.5);
            if (nearest > spacing * .8 && nearest < spacing * 1.25) regular++;
        }
        return regular / (double) points.size();
    }

    private static double minimumDistance(List<Point> first, List<Point> second) {
        double[] a = bounds(first), b = bounds(second);
        double gapX = Math.max(0, Math.max(a[0] - b[2], b[0] - a[2]));
        double gapY = Math.max(0, Math.max(a[1] - b[3], b[1] - a[3]));
        double boxGap = Math.hypot(gapX, gapY);
        double best = Double.MAX_VALUE;
        for (Point p : first) {
            if (p.x < b[0] - best - 1 && boxGap > 0) continue;
            for (Point q : second) best = Math.min(best, distance(p, q));
        }
        return best;
    }

    private static double[] bounds(List<Point> points) {
        double[] box = {Double.MAX_VALUE, Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE};
        for (Point p : points) {
            box[0] = Math.min(box[0], p.x);
            box[1] = Math.min(box[1], p.y);
            box[2] = Math.max(box[2], p.x);
            box[3] = Math.max(box[3], p.y);
        }
        return box;
    }

    private static NeighborGrid gridOf(List<Point> points, double cell) {
        double[] xs = new double[points.size()], ys = new double[points.size()];
        for (int i = 0; i < points.size(); i++) {
            xs[i] = points.get(i).x;
            ys[i] = points.get(i).y;
        }
        return new NeighborGrid(xs, ys, cell);
    }

    private static List<Point> withoutIsolatedPoints(List<Point> points, double spacing) {
        double radius = spacing * 1.6;
        NeighborGrid grid = gridOf(points, radius);
        List<Point> kept = new ArrayList<>(points.size());
        for (int i = 0; i < points.size(); i++) {
            if (grid.neighbors(i, radius).size() >= MIN_CORNER_NEIGHBORS) kept.add(points.get(i));
        }
        return kept;
    }

    /**
     * Rotated rectangle around the holes along their principal axis, ignoring the outer 1% and
     * padded 4% per side. Corners clockwise from top-left, starting on a long side.
     */
    private static float[] boardQuad(List<Point> points, int width, int height) {
        int n = points.size();
        if (n < 4) return extremeCorners(points, width, height);
        double[] mean = mean(points);
        double angle = principalAngle(points, mean);
        double ux = Math.cos(angle), uy = Math.sin(angle);
        if (ux < 0) {
            ux = -ux;
            uy = -uy;
        }
        double vx = -uy, vy = ux;   // u turned a quarter clockwise on screen
        double[] along = new double[n], across = new double[n];
        for (int i = 0; i < n; i++) {
            double dx = points.get(i).x - mean[0], dy = points.get(i).y - mean[1];
            along[i] = dx * ux + dy * uy;
            across[i] = dx * vx + dy * vy;
        }
        Arrays.sort(along);
        Arrays.sort(across);
        int low = (int) Math.floor(n * .01), high = n - 1 - low;
        double u0 = along[low], u1 = along[high], v0 = across[low], v1 = across[high];
        double padU = (u1 - u0) * .04, padV = (v1 - v0) * .04;
        u0 -= padU;
        u1 += padU;
        v0 -= padV;
        v1 += padV;
        double[][] uv = u1 - u0 >= v1 - v0
                ? new double[][]{{u0, v0}, {u1, v0}, {u1, v1}, {u0, v1}}
                : new double[][]{{u0, v1}, {u0, v0}, {u1, v0}, {u1, v1}};
        float[] corners = new float[8];
        for (int i = 0; i < 4; i++) {
            corners[i * 2] = (float) ((mean[0] + uv[i][0] * ux + uv[i][1] * vx) / width);
            corners[i * 2 + 1] = (float) ((mean[1] + uv[i][0] * uy + uv[i][1] * vy) / height);
        }
        return polygonArea(corners) > .001f ? corners : null;
    }

    /**
     * Whole-board outline including the power rails, scaled from the terminal rows A-J (rail holes
     * are hard to see). Grid directions come from neighbor vectors, so slanted boards work.
     */
    private static float[] boardOutline(List<Point> points, double spacing, int width, int height) {
        if (points.size() < MIN_HOLE_COUNT) {
            outlineReason = "few holes";
            return null;
        }
        double[] directions = gridDirections(points, spacing);
        if (directions == null) {
            outlineReason = "no grid directions";
            return null;
        }
        double[] mean = mean(points);
        double[][] axes = {{Math.cos(directions[0]), Math.sin(directions[0])},
                {Math.cos(directions[1]), Math.sin(directions[1])}};
        double[][] coords = toGrid(points, mean, axes);
        if (coords == null) {
            outlineReason = "parallel axes";
            return null;
        }
        if (extent(coords, 0) < extent(coords, 1)) {   // rows along the longer extent
            double[] swap = axes[0];
            axes[0] = axes[1];
            axes[1] = swap;
            coords = toGrid(points, mean, axes);
        }
        // Row axis points right, column axis down.
        if (axes[0][0] < 0) {
            axes[0][0] = -axes[0][0];
            axes[0][1] = -axes[0][1];
            flip(coords, 0);
        }
        if (axes[1][1] < 0) {
            axes[1][0] = -axes[1][0];
            axes[1][1] = -axes[1][1];
            flip(coords, 1);
        }
        double rowPitch = pitchAlong(points, axes[1], spacing);
        List<Double> centers = terminalRowCenters(points, coords, axes[0], spacing, rowPitch);
        double[] fit = fitTerminalRows(centers, rowPitch);
        if (fit == null) {
            StringBuilder rows = new StringBuilder();
            for (double c : centers) rows.append(String.format(Locale.US, "%.1f ", c / rowPitch));
            outlineReason = String.format(Locale.US, "no A-J pattern: pitch=%.1f rows(pitches)=%s",
                    rowPitch, rows.toString().trim());
            return null;
        }
        double first = fit[0], last = fit[1];
        List<Double> along = new ArrayList<>();
        for (double[] c : coords) {
            if (c[1] >= first - rowPitch * .5 && c[1] <= last + rowPitch * .5) along.add(c[0]);
        }
        if (along.size() < MIN_HOLE_COUNT) {
            outlineReason = "few terminal holes";
            return null;
        }
        outlineReason = "ok";
        Collections.sort(along);
        int trim = (int) Math.floor(along.size() * .01);
        double a0 = along.get(trim), a1 = along.get(along.size() - 1 - trim);

        double centerB = (first + last) / 2, halfB = (last - first) * OUTLINE_ACROSS_RATIO / 2;
        double centerA = (a0 + a1) / 2, halfA = (a1 - a0) * OUTLINE_ALONG_RATIO / 2;
        double[][] ab = {{centerA - halfA, centerB - halfB}, {centerA + halfA, centerB - halfB},
                {centerA + halfA, centerB + halfB}, {centerA - halfA, centerB + halfB}};
        float[] corners = new float[8];
        for (int i = 0; i < 4; i++) {
            corners[i * 2] = (float) ((mean[0] + ab[i][0] * axes[0][0] + ab[i][1] * axes[1][0]) / width);
            corners[i * 2 + 1] = (float) ((mean[1] + ab[i][0] * axes[0][1] + ab[i][1] * axes[1][1]) / height);
        }
        return corners;
    }

    /**
     * Across-row positions of well-filled rows. Rows are chains of neighbors along the row
     * direction (robust to perspective); chains at the same height are merged.
     */
    private static List<Double> terminalRowCenters(List<Point> points, double[][] coords, double[] rowAxis,
                                                   double spacing, double rowPitch) {
        int n = points.size();
        double reach = spacing * 1.45, minAlignment = Math.cos(Math.toRadians(18));
        int[] parent = new int[n];
        for (int i = 0; i < n; i++) parent[i] = i;
        gridOf(points, reach).forEachPairWithin(reach, (i, j, dx, dy, length) -> {
            if (length < 1e-6 || Math.abs(dx * rowAxis[0] + dy * rowAxis[1]) / length < minAlignment)
                return;
            parent[find(parent, i)] = find(parent, j);
        });
        Map<Integer, List<Integer>> chains = new HashMap<>();
        for (int i = 0; i < n; i++)
            chains.computeIfAbsent(find(parent, i), k -> new ArrayList<>()).add(i);

        List<double[]> chainRows = new ArrayList<>();   // {center, count}
        for (List<Integer> chain : chains.values()) {
            if (chain.size() < 3) continue;
            double center = 0;
            for (int i : chain) center += coords[i][1] / chain.size();
            chainRows.add(new double[]{center, chain.size()});
        }
        chainRows.sort((x, y) -> Double.compare(x[0], y[0]));
        List<double[]> rows = new ArrayList<>();
        for (double[] row : chainRows) {
            double[] last = rows.isEmpty() ? null : rows.get(rows.size() - 1);
            if (last != null && row[0] - last[0] < rowPitch * .4) {
                last[0] = (last[0] * last[1] + row[0] * row[1]) / (last[1] + row[1]);
                last[1] += row[1];
            } else {
                rows.add(row.clone());
            }
        }
        double fullest = 0;
        for (double[] row : rows) fullest = Math.max(fullest, row[1]);
        List<Double> centers = new ArrayList<>();
        for (double[] row : rows) if (row[1] >= fullest * TERMINAL_ROW_FILL) centers.add(row[0]);
        return centers;
    }

    /**
     * Fits row centers to the A-J pattern, pitch within ±18%. @return {rowA, rowJ}, or null
     */
    private static double[] fitTerminalRows(List<Double> centers, double pitch) {
        if (centers.size() < MIN_TERMINAL_ROWS) return null;
        int bestMatches = 0;
        double bestError = Double.MAX_VALUE, bestOffset = 0, bestScale = pitch;
        for (double factor = .82; factor <= 1.18; factor += .03) {
            double scale = pitch * factor;
            for (double center : centers) {
                for (double slot : TERMINAL_ROW_PATTERN) {
                    double offset = center - slot * scale;
                    int matches = 0;
                    double error = 0;
                    for (double expected : TERMINAL_ROW_PATTERN) {
                        double target = offset + expected * scale, nearest = Double.MAX_VALUE;
                        for (double c : centers) nearest = Math.min(nearest, Math.abs(c - target));
                        if (nearest < scale * .3) {
                            matches++;
                            error += nearest;
                        }
                    }
                    if (matches > bestMatches || (matches == bestMatches && error < bestError)) {
                        bestMatches = matches;
                        bestError = error;
                        bestOffset = offset;
                        bestScale = scale;
                    }
                }
            }
        }
        if (bestMatches < MIN_TERMINAL_ROWS) return null;
        double last = TERMINAL_ROW_PATTERN[TERMINAL_ROW_PATTERN.length - 1];
        return new double[]{bestOffset, bestOffset + last * bestScale};
    }

    /**
     * Row and column directions (radians, 0..pi), or null. Rows: the strongest neighbor direction
     * near the long axis. Columns: at least 60° away (never a diagonal), else perpendicular.
     */
    private static double[] gridDirections(List<Point> points, double spacing) {
        int longAxis = (int) Math.round(Math.toDegrees(principalAngle(points, mean(points))));
        longAxis = ((longAxis % 180) + 180) % 180;

        double reach = spacing * 1.4;   // inside the diagonal distance
        double[] histogram = new double[180];
        gridOf(points, reach).forEachPairWithin(reach, (i, j, dx, dy, length) -> {
            double degrees = Math.toDegrees(Math.atan2(dy, dx));
            if (degrees < 0) degrees += 180;
            histogram[(int) degrees % 180] += 1;
        });
        double[] smoothed = new double[180];
        for (int d = 0; d < 180; d++) {
            for (int k = -2; k <= 2; k++) smoothed[d] += histogram[(d + k + 180) % 180];
        }
        int row = -1;
        for (int d = 0; d < 180; d++) {
            if (angleGap(d, longAxis) > 25) continue;
            if (row < 0 || smoothed[d] > smoothed[row]) row = d;
        }
        if (row < 0 || smoothed[row] <= 0) return null;
        int column = -1;
        for (int d = 0; d < 180; d++) {
            if (angleGap(d, row) < 60) continue;
            if (column < 0 || smoothed[d] > smoothed[column]) column = d;
        }
        double columnDegrees = column >= 0 && smoothed[column] >= smoothed[row] * .15
                ? column + .5 : row + 90.5;
        return new double[]{Math.toRadians(row + .5), Math.toRadians(columnDegrees)};
    }

    private static double[] mean(List<Point> points) {
        int n = points.size();
        double mx = 0, my = 0;
        for (Point p : points) {
            mx += p.x / n;
            my += p.y / n;
        }
        return new double[]{mx, my};
    }

    /**
     * Angle (radians) of the points' long axis.
     */
    private static double principalAngle(List<Point> points, double[] mean) {
        double xx = 0, xy = 0, yy = 0;
        for (Point p : points) {
            double dx = p.x - mean[0], dy = p.y - mean[1];
            xx += dx * dx;
            xy += dx * dy;
            yy += dy * dy;
        }
        return .5 * Math.atan2(2 * xy, xx - yy);
    }

    private static int find(int[] parent, int i) {
        while (parent[i] != i) {
            parent[i] = parent[parent[i]];
            i = parent[i];
        }
        return i;
    }

    private static int angleGap(int a, int b) {
        int gap = Math.abs(a - b) % 180;
        return Math.min(gap, 180 - gap);
    }

    /**
     * (a, b) with p - mean = a*axis0 + b*axis1, or null for nearly parallel axes.
     */
    private static double[][] toGrid(List<Point> points, double[] mean, double[][] axes) {
        double det = axes[0][0] * axes[1][1] - axes[1][0] * axes[0][1];
        if (Math.abs(det) < .2) return null;
        double[][] coords = new double[points.size()][2];
        for (int i = 0; i < points.size(); i++) {
            double dx = points.get(i).x - mean[0], dy = points.get(i).y - mean[1];
            coords[i][0] = (dx * axes[1][1] - dy * axes[1][0]) / det;
            coords[i][1] = (axes[0][0] * dy - axes[0][1] * dx) / det;
        }
        return coords;
    }

    private static double extent(double[][] coords, int column) {
        double[] values = new double[coords.length];
        for (int i = 0; i < coords.length; i++) values[i] = coords[i][column];
        Arrays.sort(values);
        int trim = (int) Math.floor(values.length * .02);
        return values[values.length - 1 - trim] - values[trim];
    }

    private static void flip(double[][] coords, int column) {
        for (double[] c : coords) c[column] = -c[column];
    }

    /**
     * Median distance between neighbors along a direction.
     */
    private static double pitchAlong(List<Point> points, double[] axis, double spacing) {
        List<Double> lengths = new ArrayList<>();
        double reach = spacing * 1.7, minAlignment = Math.cos(Math.toRadians(12));
        gridOf(points, reach).forEachPairWithin(reach, (i, j, dx, dy, length) -> {
            if (length > 1e-6 && Math.abs(dx * axis[0] + dy * axis[1]) / length > minAlignment) {
                lengths.add(length);
            }
        });
        if (lengths.isEmpty()) return spacing;
        Collections.sort(lengths);
        return lengths.get(lengths.size() / 2);
    }

    /**
     * Damps small corner jitter and follows larger motion.
     */
    private static float[] smooth(float[] stable, float[] candidate, float spacing) {
        if (stable == null) return candidate.clone();
        alignCornerOrder(candidate, stable);
        float jitterLimit = JITTER_SPACINGS * spacing;
        for (int corner = 0; corner < 4; corner++) {
            int x = corner * 2, y = x + 1;
            float dx = candidate[x] - stable[x];
            float dy = candidate[y] - stable[y];
            float weight = (float) Math.hypot(dx, dy) < jitterLimit ? JITTER_NEW_WEIGHT : MOTION_NEW_WEIGHT;
            stable[x] += dx * weight;
            stable[y] += dy * weight;
        }
        return stable;
    }

    /**
     * Rotates the candidate's corner order to best match the previous corners.
     */
    private static void alignCornerOrder(float[] candidate, float[] previous) {
        int bestShift = 0;
        double bestCost = Double.MAX_VALUE;
        for (int shift = 0; shift < 4; shift++) {
            double cost = 0;
            for (int i = 0; i < 4; i++) {
                int j = (i + shift) % 4;
                cost += Math.hypot(candidate[j * 2] - previous[i * 2],
                        candidate[j * 2 + 1] - previous[i * 2 + 1]);
            }
            if (cost < bestCost) {
                bestCost = cost;
                bestShift = shift;
            }
        }
        if (bestShift == 0) return;
        float[] copy = candidate.clone();
        for (int i = 0; i < 4; i++) {
            int j = (i + bestShift) % 4;
            candidate[i * 2] = copy[j * 2];
            candidate[i * 2 + 1] = copy[j * 2 + 1];
        }
    }

    /**
     * Fallback quad from the extreme points, expanded 8%.
     */
    private static float[] extremeCorners(List<Point> points, int width, int height) {
        Point topLeft = null, topRight = null, bottomRight = null, bottomLeft = null;
        double minSum = Double.MAX_VALUE, maxSum = -Double.MAX_VALUE;
        double minDiff = Double.MAX_VALUE, maxDiff = -Double.MAX_VALUE;
        for (Point point : points) {
            double sum = point.x + point.y, diff = point.x - point.y;
            if (sum < minSum) {
                minSum = sum;
                topLeft = point;
            }
            if (sum > maxSum) {
                maxSum = sum;
                bottomRight = point;
            }
            if (diff > maxDiff) {
                maxDiff = diff;
                topRight = point;
            }
            if (diff < minDiff) {
                minDiff = diff;
                bottomLeft = point;
            }
        }
        if (topLeft == null || topRight == null || bottomRight == null || bottomLeft == null)
            return null;
        Point[] ordered = {topLeft, topRight, bottomRight, bottomLeft};
        double centerX = 0, centerY = 0;
        for (Point point : ordered) {
            centerX += point.x / 4.0;
            centerY += point.y / 4.0;
        }
        float[] corners = new float[8];
        for (int i = 0; i < 4; i++) {
            corners[i * 2] = (float) ((centerX + (ordered[i].x - centerX) * 1.08) / width);
            corners[i * 2 + 1] = (float) ((centerY + (ordered[i].y - centerY) * 1.08) / height);
        }
        return polygonArea(corners) > .001f ? corners : null;
    }

    private float[] projectRegion(double[] h) {
        float[] source = {region.left, region.top, region.right, region.top,
                region.right, region.bottom, region.left, region.bottom};
        float[] result = new float[8];
        for (int point = 0; point < 4; point++) {
            double x = source[point * 2], y = source[point * 2 + 1];
            double denominator = h[6] * x + h[7] * y + 1.0;
            result[point * 2] = (float) ((h[0] * x + h[1] * y + h[2]) / denominator);
            result[point * 2 + 1] = (float) ((h[3] * x + h[4] * y + h[5]) / denominator);
        }
        return result;
    }

    /**
     * Homography from the unit square to the corners (Gaussian elimination).
     */
    private static double[] solveHomography(float[] corners) {
        double[][] matrix = new double[8][9];
        double[] sx = {0, 1, 1, 0}, sy = {0, 0, 1, 1};
        for (int i = 0; i < 4; i++) {
            double x = sx[i], y = sy[i], u = corners[i * 2], v = corners[i * 2 + 1];
            double[] uRow = matrix[i * 2], vRow = matrix[i * 2 + 1];
            uRow[0] = x;
            uRow[1] = y;
            uRow[2] = 1;
            uRow[6] = -u * x;
            uRow[7] = -u * y;
            uRow[8] = u;
            vRow[3] = x;
            vRow[4] = y;
            vRow[5] = 1;
            vRow[6] = -v * x;
            vRow[7] = -v * y;
            vRow[8] = v;
        }
        for (int column = 0; column < 8; column++) {
            int pivot = column;
            for (int row = column + 1; row < 8; row++) {
                if (Math.abs(matrix[row][column]) > Math.abs(matrix[pivot][column])) pivot = row;
            }
            if (Math.abs(matrix[pivot][column]) < 1e-9) return null;
            double[] swap = matrix[column];
            matrix[column] = matrix[pivot];
            matrix[pivot] = swap;
            double divisor = matrix[column][column];
            for (int item = column; item < 9; item++) matrix[column][item] /= divisor;
            for (int row = 0; row < 8; row++) {
                if (row == column) continue;
                double factor = matrix[row][column];
                for (int item = column; item < 9; item++)
                    matrix[row][item] -= factor * matrix[column][item];
            }
        }
        double[] h = new double[8];
        for (int row = 0; row < 8; row++) h[row] = matrix[row][8];
        return h;
    }

    private BoardTrackingResult held(float confidence, double[] homography, long started, String detail) {
        return result(BoardTrackingResult.State.LOW_CONFIDENCE, confidence, stableCorners, stableOutline,
                projectRegion(homography), null, started, detail, true);
    }

    private static BoardTrackingResult failure(BoardTrackingResult.State state, float confidence,
                                               long started, String detail) {
        return result(state, confidence, null, null, null, null, started, detail, false);
    }

    private static BoardTrackingResult result(BoardTrackingResult.State state, float confidence,
                                              float[] board, float[] outline, float[] projected,
                                              float[] holes, long started, String detail, boolean held) {
        return new BoardTrackingResult(state, confidence, board, outline, projected, holes,
                SystemClock.elapsedRealtime() - started, detail, held);
    }

    private static float[] normalized(List<Point> points, int width, int height) {
        float[] out = new float[points.size() * 2];
        for (int i = 0; i < points.size(); i++) {
            out[i * 2] = (float) (points.get(i).x / width);
            out[i * 2 + 1] = (float) (points.get(i).y / height);
        }
        return out;
    }

    private static void translate(float[] corners, float[] shift) {
        if (corners == null) return;
        for (int i = 0; i < 4; i++) {
            corners[i * 2] += shift[0];
            corners[i * 2 + 1] += shift[1];
        }
    }

    /**
     * {longer, shorter} mean length of the two pairs of opposite sides.
     */
    private static float[] sides(float[] q) {
        float first = (distance(q, 0, 1) + distance(q, 2, 3)) / 2;
        float second = (distance(q, 1, 2) + distance(q, 3, 0)) / 2;
        return new float[]{Math.max(first, second), Math.min(first, second)};
    }

    private static float polygonArea(float[] corners) {
        double area = 0;
        for (int i = 0; i < 4; i++) {
            int next = (i + 1) % 4;
            area += corners[i * 2] * corners[next * 2 + 1] - corners[next * 2] * corners[i * 2 + 1];
        }
        return (float) Math.abs(area * .5);
    }

    private static float distance(float[] corners, int first, int second) {
        float dx = corners[first * 2] - corners[second * 2];
        float dy = corners[first * 2 + 1] - corners[second * 2 + 1];
        return (float) Math.sqrt(dx * dx + dy * dy);
    }

    private static double distance(Point a, Point b) {
        return Math.hypot(a.x - b.x, a.y - b.y);
    }

    private static float clamp01(float value) {
        return Math.max(0f, Math.min(1f, value));
    }

    private static final class Candidate {
        final float[] corners, outline, holeCenters;
        final float confidence;
        final String detail;
        final float spacing;   // hole pitch as a fraction of frame width
        final boolean complete;   // nearly every hole found on a regular grid

        Candidate(float[] corners, float[] outline, float[] holeCenters, float confidence,
                  String detail, float spacing, boolean complete) {
            this.corners = corners;
            this.outline = outline;
            this.holeCenters = holeCenters;
            this.confidence = confidence;
            this.detail = detail;
            this.spacing = spacing;
            this.complete = complete;
        }
    }

    private static final class Cluster {
        final List<Point> points;
        final double spacing, spacingCv;

        Cluster(List<Point> points, double spacing, double spacingCv) {
            this.points = points;
            this.spacing = spacing;
            this.spacingCv = spacingCv;
        }
    }
}
