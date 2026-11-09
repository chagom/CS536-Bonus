package com.goeum.bonusglass.partb.vision;

import android.graphics.Bitmap;
import android.os.SystemClock;

import com.goeum.bonusglass.partb.board.NeighborGrid;
import com.goeum.bonusglass.partb.model.BoardRegion;
import com.goeum.bonusglass.partb.model.BoardTrackingResult;

import org.opencv.android.Utils;
import org.opencv.core.Mat;
import org.opencv.core.MatOfPoint;
import org.opencv.core.MatOfPoint2f;
import org.opencv.core.Point;
import org.opencv.core.Rect;
import org.opencv.core.Size;
import org.opencv.imgproc.Imgproc;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Markerless breadboard tracker based on the board's repeated hole geometry.
 * It does not require a visible outer border or assume a particular hole layout.
 */
public final class PlanarBreadboardTracker {
    // Analyze X3 Pro frames (1280 wide) at full size: from arm's length a hole is only 2-3 px.
    private static final int ANALYSIS_MAX_WIDTH = 1280;
    private static final int MIN_HOLE_COUNT = 35;
    private static final int FAILURES_BEFORE_LOST = 6;
    private static final float RELIABLE_CONFIDENCE = .50f;
    // Once tracking, accept slightly weaker frames so the pose does not flicker.
    private static final float KEEP_TRACKING_CONFIDENCE = .35f;
    // A full board seen from arm's length covers only ~1-3% of the frame.
    private static final float MIN_AREA_RATIO = .005f;
    // The center channel and power-rail gaps split the hole grid into separate clusters;
    // nearby clusters of at least this size are merged back into one board.
    private static final int MIN_MERGE_CLUSTER = 8;
    private static final double MERGE_DISTANCE_SPACINGS = 7.0;
    // Holes link into one group within this many spacings. Wider links chained the board to an
    // Arduino lying next to it (its LED matrix and parts look like holes) on x3pro-runner-05.
    private static final double LINK_SPACINGS = 2.2;
    // Share of a group's points whose nearest neighbor is about one spacing away. Board pieces
    // measured .7 to 1, the Arduino's points about .3, so only regular groups are merged back.
    private static final double MIN_MERGE_REGULARITY = .6;
    // Corners move by a hole or two between frames as edge holes flicker in and out of
    // detection. Damp that jitter hard, but follow real motion (head turns) quickly.
    private static final float JITTER_SPACINGS = 3f;
    private static final float JITTER_NEW_WEIGHT = .4f;
    private static final float MOTION_NEW_WEIGHT = .75f;
    // A hole needs this many grid neighbors to count when placing corners; lone specks next
    // to the board would otherwise drag a corner outward.
    private static final int MIN_CORNER_NEIGHBORS = 2;

    private final BoardRegion region;
    private float[] stableCorners;
    private float[] stableOutline;
    private int outlineMisses;
    // Blurred frames (head motion) often lose the row pattern; keep the last outline briefly
    // rather than flicking to the hole-grid quad, which leaves out a power rail.
    private static final int MAX_OUTLINE_MISSES = 6;
    // While the board is covered, carry its last pose along with the head motion (estimated
    // from the whole frame) for up to this many samples (~10 s), instead of dropping it.
    private static final int MAX_HELD_SAMPLES = 40;
    // A half-size board covers about 800 squares of its own hole spacing, even with the rails.
    // Far more means holes were "found" across hands and desk, not on a board.
    private static final float MAX_BOARD_AREA_SPACINGS = 1300f;
    // This much of a regular grid with a matching outline is the whole board, in plain view.
    private static final int COMPLETE_BOARD_HOLES = 250;
    private static final double COMPLETE_BOARD_MAX_CV = .35;
    private static final Size MOTION_SIZE = new Size(160, 120);
    private Mat previousMotionFrame;
    private Mat motionWindow;
    private int heldSamples;
    // A board does not change size from one sample to the next. A sudden size change while
    // tracking means part of it is covered (the visible holes no longer span the board), so
    // the pose is held instead; a change that persists (leaning closer) is accepted.
    private static final float MAX_SIZE_JUMP = .12f;
    // A new size is accepted once it shows up in 3 of the last 6 samples (it jitters around the
    // threshold, so consecutive frames are too strict after e.g. a camera zoom change).
    private static final int SIZE_CHANGE_CONFIRMATIONS = 3, SIZE_CHANGE_WINDOW = 6;
    private final java.util.ArrayDeque<Boolean> recentSizeJumps = new java.util.ArrayDeque<>();
    private int consecutiveFailures;
    private String rejectReason = "";
    // Why the last whole-board outline could not be estimated (debugging aid).
    private static volatile String outlineReason = "";

    public PlanarBreadboardTracker(BoardRegion region) {
        this.region = region;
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

    /** Whole-frame shift since the last sample (fractions of width/height), via phase correlation. */
    private float[] headMotion(Bitmap frame) {
        Bitmap small = Bitmap.createScaledBitmap(frame, (int) MOTION_SIZE.width,
                (int) MOTION_SIZE.height, true);
        Mat rgba = new Mat(), gray = new Mat(), current = new Mat();
        Utils.bitmapToMat(small, rgba);
        if (small != frame) small.recycle();
        Imgproc.cvtColor(rgba, gray, Imgproc.COLOR_RGBA2GRAY);
        gray.convertTo(current, org.opencv.core.CvType.CV_32F);
        rgba.release();
        gray.release();
        if (motionWindow == null) {
            motionWindow = new Mat();
            Imgproc.createHanningWindow(motionWindow, MOTION_SIZE, org.opencv.core.CvType.CV_32F);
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

    private static void translate(float[] corners, float[] shift) {
        if (corners == null) return;
        for (int i = 0; i < 4; i++) {
            corners[i * 2] += shift[0];
            corners[i * 2 + 1] += shift[1];
        }
    }

    public synchronized BoardTrackingResult analyze(Bitmap frame) {
        long started = SystemClock.elapsedRealtime();
        float[] motion = headMotion(frame);
        Candidate candidate = detectHoleGrid(frame);
        float required = stableCorners != null ? KEEP_TRACKING_CONFIDENCE : RELIABLE_CONFIDENCE;
        if ((candidate == null || candidate.confidence < required)
                && stableCorners != null && heldSamples < MAX_HELD_SAMPLES) {
            heldSamples++;
            consecutiveFailures++;
            translate(stableCorners, motion);
            translate(stableOutline, motion);
            double[] homography = solveHomography(stableCorners);
            if (homography != null) {
                return result(BoardTrackingResult.State.LOW_CONFIDENCE,
                        candidate == null ? 0f : candidate.confidence, stableCorners,
                        stableOutline, projectRegion(homography), null, started,
                        String.format(Locale.US, "held %d (board covered) | %s", heldSamples,
                                candidate == null ? "rejected: " + rejectReason : candidate.detail),
                        true);
            }
        }
        boolean sizeJump = candidate != null && candidate.confidence >= required
                && stableCorners != null && sizeJumped(candidate);
        // A complete grid cannot be a covered board, so the held pose was the wrong one: it can
        // drift while hands move, and voting would keep rejecting the board in plain view.
        boolean heldPoseIsWrong = sizeJump && candidate.complete;
        boolean partlyCovered = sizeJump && !candidate.complete;
        recentSizeJumps.addLast(partlyCovered);
        while (recentSizeJumps.size() > SIZE_CHANGE_WINDOW) recentSizeJumps.removeFirst();
        int jumps = 0;
        for (boolean jump : recentSizeJumps) if (jump) jumps++;
        if (partlyCovered && jumps < SIZE_CHANGE_CONFIRMATIONS && heldSamples < MAX_HELD_SAMPLES) {
            heldSamples++;
            translate(stableCorners, motion);
            translate(stableOutline, motion);
            double[] homography = solveHomography(stableCorners);
            if (homography != null) {
                return result(BoardTrackingResult.State.LOW_CONFIDENCE, candidate.confidence,
                        stableCorners, stableOutline, projectRegion(homography), null, started,
                        "held (board partly covered) | " + candidate.detail, true);
            }
        }
        if (partlyCovered) recentSizeJumps.clear();   // the new size is accepted from here on
        if (candidate == null || candidate.confidence < required) {
            heldSamples = 0;
            consecutiveFailures++;
            BoardTrackingResult.State state = consecutiveFailures >= FAILURES_BEFORE_LOST
                    ? BoardTrackingResult.State.LOST
                    : BoardTrackingResult.State.LOW_CONFIDENCE;
            if (state == BoardTrackingResult.State.LOST) {
                stableCorners = null;
                stableOutline = null;
            }
            return result(state, candidate == null ? 0f : candidate.confidence,
                    null, null, null, started,
                    candidate == null ? "rejected: " + rejectReason : candidate.detail);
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
            return result(BoardTrackingResult.State.LOST, 0f, null, null, null, null, started,
                    "singular homography");
        }

        return result(wasTracking ? BoardTrackingResult.State.TRACKING
                        : BoardTrackingResult.State.DETECTED,
                candidate.confidence, stableCorners, stableOutline, projectRegion(homography),
                candidate.holeCenters, started, candidate.detail);
    }

    /** Whether the candidate's board size differs suddenly from the tracked one. */
    private boolean sizeJumped(Candidate candidate) {
        float[] previous = stableOutline != null && candidate.outline != null ? stableOutline : stableCorners;
        float[] current = stableOutline != null && candidate.outline != null ? candidate.outline : candidate.corners;
        float[] before = sides(previous), after = sides(current);
        return Math.abs(after[0] / Math.max(1e-6f, before[0]) - 1f) > MAX_SIZE_JUMP
                || Math.abs(after[1] / Math.max(1e-6f, before[1]) - 1f) > MAX_SIZE_JUMP;
    }

    /** Mean lengths of the two pairs of opposite sides. */
    private static float[] sides(float[] q) {
        float first = (distance(q, 0, 1) + distance(q, 2, 3)) / 2;
        float second = (distance(q, 1, 2) + distance(q, 3, 0)) / 2;
        return new float[]{Math.max(first, second), Math.min(first, second)};
    }

    /** Damps small corner jitter and follows larger motion; returns the updated corners. */
    private static float[] smooth(float[] stable, float[] candidate, float spacing) {
        if (stable == null) return candidate.clone();
        alignCornerOrder(candidate, stable);
        float jitterLimit = JITTER_SPACINGS * spacing;
        for (int corner = 0; corner < 4; corner++) {
            int x = corner * 2, y = x + 1;
            float dx = candidate[x] - stable[x];
            float dy = candidate[y] - stable[y];
            float weight = (float) Math.hypot(dx, dy) < jitterLimit
                    ? JITTER_NEW_WEIGHT : MOTION_NEW_WEIGHT;
            stable[x] += dx * weight;
            stable[y] += dy * weight;
        }
        return stable;
    }

    private Candidate detectHoleGrid(Bitmap frame) {
        rejectReason = "frame too small";
        if (frame.getWidth() < 80 || frame.getHeight() < 60) return null;
        double scale = Math.min(1.0, ANALYSIS_MAX_WIDTH / (double) frame.getWidth());
        int width = Math.max(1, (int) Math.round(frame.getWidth() * scale));
        int height = Math.max(1, (int) Math.round(frame.getHeight() * scale));

        Mat rgba = new Mat();
        Mat small = new Mat();
        Mat gray = new Mat();
        Mat mask = new Mat();
        Mat hierarchy = new Mat();
        List<MatOfPoint> contours = new ArrayList<>();
        try {
            Utils.bitmapToMat(frame, rgba);
            Imgproc.resize(rgba, small, new Size(width, height), 0, 0, Imgproc.INTER_AREA);
            Imgproc.cvtColor(small, gray, Imgproc.COLOR_RGBA2GRAY);
            Imgproc.GaussianBlur(gray, gray, new Size(3, 3), 0);
            Imgproc.adaptiveThreshold(gray, mask, 255,
                    Imgproc.ADAPTIVE_THRESH_GAUSSIAN_C, Imgproc.THRESH_BINARY_INV, 31, 7);
            // No morphological opening here: it erases the 2-3 px holes of a distant board.
            Imgproc.findContours(mask, contours, hierarchy,
                    Imgproc.RETR_LIST, Imgproc.CHAIN_APPROX_SIMPLE);

            List<Point> holeCenters = new ArrayList<>();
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
                if (perimeter <= 0) continue;
                double circularity = 4.0 * Math.PI * area / (perimeter * perimeter);
                if (circularity < .28) continue;
                holeCenters.add(new Point(box.x + box.width * .5, box.y + box.height * .5));
            }

            rejectReason = String.format(Locale.US, "no regular cluster (holeBlobs=%d)",
                    holeCenters.size());
            Cluster cluster = largestRegularCluster(holeCenters, width, height);
            if (cluster == null) return null;
            List<Point> cornerPoints = withoutIsolatedPoints(cluster.points, cluster.spacing);
            if (cornerPoints.size() < MIN_HOLE_COUNT) cornerPoints = cluster.points;
            float[] corners = boardQuad(cornerPoints, width, height);
            if (corners == null) return null;
            float[] outline = boardOutline(cornerPoints, cluster.spacing, width, height);

            float areaRatio = polygonArea(corners);
            float top = distance(corners, 0, 1);
            float right = distance(corners, 1, 2);
            float bottom = distance(corners, 2, 3);
            float left = distance(corners, 3, 0);
            float longSide = Math.max((top + bottom) * .5f, (left + right) * .5f);
            float shortSide = Math.min((top + bottom) * .5f, (left + right) * .5f);
            float aspect = longSide / Math.max(.001f, shortSide);
            if (areaRatio < MIN_AREA_RATIO || areaRatio > .92f || aspect < 1.08f || aspect > 6.5f) {
                rejectReason = String.format(Locale.US,
                        "shape holes=%d spacing=%.1f area=%.3f aspect=%.2f",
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
            String detail = String.format(Locale.US,
                    "holes=%d spacing=%.1f cv=%.2f area=%.3f outline=%s",
                    cluster.points.size(), cluster.spacing, cluster.spacingCv, areaRatio,
                    outline == null ? outlineReason : "ok");
            float[] normalizedHoles = new float[cluster.points.size() * 2];
            for (int i = 0; i < cluster.points.size(); i++) {
                normalizedHoles[i * 2] = (float) (cluster.points.get(i).x / width);
                normalizedHoles[i * 2 + 1] = (float) (cluster.points.get(i).y / height);
            }
            boolean complete = outline != null && cluster.points.size() >= COMPLETE_BOARD_HOLES
                    && cluster.spacingCv <= COMPLETE_BOARD_MAX_CV;
            return new Candidate(corners, outline, normalizedHoles, confidence, detail,
                    (float) (cluster.spacing / width), complete);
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

        NeighborGrid linkGrid = gridOf(points, linkDistance);
        boolean[] visited = new boolean[points.size()];
        List<List<Point>> components = new ArrayList<>();
        List<Point> largest = null;
        ArrayDeque<Integer> queue = new ArrayDeque<>();
        for (int start = 0; start < points.size(); start++) {
            if (visited[start]) continue;
            List<Point> component = new ArrayList<>();
            visited[start] = true;
            queue.add(start);
            while (!queue.isEmpty()) {
                int current = queue.removeFirst();
                Point point = points.get(current);
                component.add(point);
                for (int next : linkGrid.neighbors(current, linkDistance)) {
                    if (!visited[next]) {
                        visited[next] = true;
                        queue.addLast(next);
                    }
                }
            }
            components.add(component);
            // Only a regular group can be the board: with a hand over part of the board, the
            // Arduino's scattered points can outnumber the holes still in view.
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

    private static List<Point> mergeNearbyComponents(List<Point> seed, List<List<Point>> components,
                                                     double mergeDistance, double spacing) {
        List<Point> merged = new ArrayList<>(seed);
        List<List<Point>> remaining = new ArrayList<>();
        for (List<Point> component : components) {
            if (component != seed && component.size() >= MIN_MERGE_CLUSTER
                    && regularity(component, spacing) >= MIN_MERGE_REGULARITY) remaining.add(component);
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

    /** Share of points whose nearest neighbor in the group is .8 to 1.25 spacings away. */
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
        // Bounding boxes first: most components are nowhere near each other.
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
            box[0] = Math.min(box[0], p.x); box[1] = Math.min(box[1], p.y);
            box[2] = Math.max(box[2], p.x); box[3] = Math.max(box[3], p.y);
        }
        return box;
    }

    private static NeighborGrid gridOf(List<Point> points, double cell) {
        double[] xs = new double[points.size()], ys = new double[points.size()];
        for (int i = 0; i < points.size(); i++) { xs[i] = points.get(i).x; ys[i] = points.get(i).y; }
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
     * Fits a rotated rectangle to the hole cluster: the principal axis gives the board's
     * direction, and the extent along each axis ignores the outermost 1% of holes, so a few
     * stray or missing edge holes cannot drag a corner. Seated viewing distances leave little
     * perspective, so a rectangle follows the board better than a free quadrilateral.
     * Corners are ordered clockwise from the top-left, starting on a long side.
     */
    private static float[] boardQuad(List<Point> points, int width, int height) {
        int n = points.size();
        if (n < 4) return extremeCorners(points, width, height);
        double mx = 0, my = 0;
        for (Point p : points) { mx += p.x / n; my += p.y / n; }
        double xx = 0, xy = 0, yy = 0;
        for (Point p : points) {
            double dx = p.x - mx, dy = p.y - my;
            xx += dx * dx; xy += dx * dy; yy += dy * dy;
        }
        double angle = .5 * Math.atan2(2 * xy, xx - yy);
        double ux = Math.cos(angle), uy = Math.sin(angle);
        if (ux < 0) { ux = -ux; uy = -uy; }
        // v is u turned a quarter clockwise on screen (y grows downward).
        double vx = -uy, vy = ux;
        double[] along = new double[n], across = new double[n];
        for (int i = 0; i < n; i++) {
            double dx = points.get(i).x - mx, dy = points.get(i).y - my;
            along[i] = dx * ux + dy * uy;
            across[i] = dx * vx + dy * vy;
        }
        java.util.Arrays.sort(along);
        java.util.Arrays.sort(across);
        int low = (int) Math.floor(n * .01), high = n - 1 - low;
        double u0 = along[low], u1 = along[high], v0 = across[low], v1 = across[high];
        // Holes sit inside the board edge; pad by the same 8% the tracker always used.
        double padU = (u1 - u0) * .04, padV = (v1 - v0) * .04;
        u0 -= padU; u1 += padU; v0 -= padV; v1 += padV;
        double[][] uv = {{u0, v0}, {u1, v0}, {u1, v1}, {u0, v1}};
        if (u1 - u0 < v1 - v0) {
            // The board's long side runs across the principal axis; start on a long side.
            uv = new double[][]{{u0, v1}, {u0, v0}, {u1, v0}, {u1, v1}};
        }
        float[] corners = new float[8];
        for (int i = 0; i < 4; i++) {
            corners[i * 2] = (float) ((mx + uv[i][0] * ux + uv[i][1] * vx) / width);
            corners[i * 2 + 1] = (float) ((my + uv[i][0] * uy + uv[i][1] * vy) / height);
        }
        return polygonArea(corners) > .001f ? corners : null;
    }

    // Breadboard proportions (half and full size): the board's width is about 1.95 times the
    // distance between terminal rows A and J, and its length about 1.10 times the span of the
    // terminal columns. Rails are hard to see (printed lines, glare, slant), so the outline is
    // derived from the terminal rows instead of from rail holes.
    private static final double OUTLINE_ACROSS_RATIO = 1.95;
    private static final double OUTLINE_ALONG_RATIO = 1.10;
    private static final float TERMINAL_ROW_FILL = .45f;
    private static final int MIN_TERMINAL_ROWS = 6;

    /**
     * Whole-board outline including the power rails. The row and column directions come from
     * the vectors between neighboring holes, so a board seen at a slant (where columns lean
     * and the grid looks like a parallelogram) is followed instead of a tilted best-fit axis.
     * Holes are grouped into rows, the well-filled terminal rows are kept, and their extent is
     * scaled by breadboard proportions. Returns null when the grid cannot be read.
     */
    private static float[] boardOutline(List<Point> points, double spacing, int width, int height) {
        int n = points.size();
        if (n < MIN_HOLE_COUNT) { outlineReason = "few holes"; return null; }
        double[] directions = gridDirections(points, spacing);
        if (directions == null) { outlineReason = "no grid directions"; return null; }
        double mx = 0, my = 0;
        for (Point p : points) { mx += p.x / n; my += p.y / n; }

        // Express every hole as a*first + b*second, then make the longer extent the rows.
        double[][] axes = {{Math.cos(directions[0]), Math.sin(directions[0])},
                {Math.cos(directions[1]), Math.sin(directions[1])}};
        double[][] coords = toGrid(points, mx, my, axes);
        if (coords == null) { outlineReason = "parallel axes"; return null; }
        if (extent(coords, 0) < extent(coords, 1)) {
            double[] swap = axes[0]; axes[0] = axes[1]; axes[1] = swap;
            coords = toGrid(points, mx, my, axes);
        }
        // Keep the row axis pointing right and the column axis pointing down on screen.
        if (axes[0][0] < 0) { axes[0][0] = -axes[0][0]; axes[0][1] = -axes[0][1]; flip(coords, 0); }
        if (axes[1][1] < 0) { axes[1][0] = -axes[1][0]; axes[1][1] = -axes[1][1]; flip(coords, 1); }
        double rowPitch = pitchAlong(points, axes[1], spacing);

        // Rows: chains of holes linked to their neighbor along the row direction. Following
        // neighbors copes with a slightly wrong direction and with perspective, which would
        // smear rows together if they were separated by one global coordinate.
        double[] rowAxis = axes[0];
        double reach = spacing * 1.45, minAlignment = Math.cos(Math.toRadians(18));
        int[] parent = new int[n];
        for (int i = 0; i < n; i++) parent[i] = i;
        gridOf(points, reach).forEachPairWithin(reach, (i, j, dx, dy, length) -> {
            if (length < 1e-6 || Math.abs(dx * rowAxis[0] + dy * rowAxis[1]) / length < minAlignment) return;
            parent[find(parent, i)] = find(parent, j);
        });
        java.util.Map<Integer, List<Integer>> chains = new java.util.HashMap<>();
        for (int i = 0; i < n; i++) {
            chains.computeIfAbsent(find(parent, i), k -> new ArrayList<>()).add(i);
        }
        // A row broken by a missed hole forms several chains at the same height; merge them.
        List<double[]> chainRows = new ArrayList<>();   // {center b, count}
        for (List<Integer> chain : chains.values()) {
            if (chain.size() < 3) continue;
            double center = 0;
            for (int i : chain) center += coords[i][1] / chain.size();
            chainRows.add(new double[]{center, chain.size()});
        }
        java.util.Collections.sort(chainRows, (x, y) -> Double.compare(x[0], y[0]));
        List<double[]> mergedRows = new ArrayList<>();
        for (double[] row : chainRows) {
            double[] last = mergedRows.isEmpty() ? null : mergedRows.get(mergedRows.size() - 1);
            if (last != null && row[0] - last[0] < rowPitch * .4) {
                last[0] = (last[0] * last[1] + row[0] * row[1]) / (last[1] + row[1]);
                last[1] += row[1];
            } else {
                mergedRows.add(row.clone());
            }
        }
        double fullest = 0;
        for (double[] row : mergedRows) fullest = Math.max(fullest, row[1]);
        List<Double> centers = new ArrayList<>();
        for (double[] row : mergedRows) {
            if (row[1] >= fullest * TERMINAL_ROW_FILL) centers.add(row[0]);
        }
        // Find rows A..J by their pattern (five rows, the center channel, five rows) so that
        // rail rows, when some of their holes are found, do not shift the board.
        double[] fit = fitTerminalRows(centers, rowPitch);
        if (fit == null) {
            StringBuilder rowText = new StringBuilder();
            for (double c : centers) rowText.append(String.format(Locale.US, "%.1f ", c / rowPitch));
            outlineReason = String.format(Locale.US, "no A-J pattern: pitch=%.1f rows(pitches)=%s",
                    rowPitch, rowText.toString().trim());
            return null;
        }
        double first = fit[0], last = fit[1];
        List<Double> along = new ArrayList<>();
        for (double[] c : coords) {
            if (c[1] >= first - rowPitch * .5 && c[1] <= last + rowPitch * .5) along.add(c[0]);
        }
        if (along.size() < MIN_HOLE_COUNT) { outlineReason = "few terminal holes"; return null; }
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
            corners[i * 2] = (float) ((mx + ab[i][0] * axes[0][0] + ab[i][1] * axes[1][0]) / width);
            corners[i * 2 + 1] = (float) ((my + ab[i][0] * axes[0][1] + ab[i][1] * axes[1][1]) / height);
        }
        return corners;
    }

    // Row positions of A..E and F..J in pitches: the center channel spans three pitches.
    private static final double[] TERMINAL_ROW_PATTERN = {0, 1, 2, 3, 4, 7, 8, 9, 10, 11};

    /**
     * Matches row centers against the terminal-row pattern, allowing the pitch to differ a
     * little from the measured one (perspective). Returns {rowA, rowJ} centers, or null.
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
     * Row and column directions (radians, 0..pi) of the hole grid, or null. The row direction
     * is the strongest neighbor direction near the cluster's long axis; the column direction
     * must be at least 60 degrees away so diagonal neighbors are never mistaken for columns.
     * Without a clear column peak the columns are taken as perpendicular.
     */
    private static double[] gridDirections(List<Point> points, double spacing) {
        int n = points.size();
        double mx = 0, my = 0;
        for (Point p : points) { mx += p.x / n; my += p.y / n; }
        double xx = 0, xy = 0, yy = 0;
        for (Point p : points) {
            double dx = p.x - mx, dy = p.y - my;
            xx += dx * dx; xy += dx * dy; yy += dy * dy;
        }
        int longAxis = (int) Math.round(Math.toDegrees(.5 * Math.atan2(2 * xy, xx - yy)));
        longAxis = ((longAxis % 180) + 180) % 180;

        // Diagonal neighbors are at least sqrt(2) pitches away; stay inside that.
        double reach = spacing * 1.4;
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

    /** Coordinates (a, b) with p - m = a*axis0 + b*axis1, or null for parallel axes. */
    private static double[][] toGrid(List<Point> points, double mx, double my, double[][] axes) {
        double det = axes[0][0] * axes[1][1] - axes[1][0] * axes[0][1];
        if (Math.abs(det) < .2) return null;
        double[][] coords = new double[points.size()][2];
        for (int i = 0; i < points.size(); i++) {
            double dx = points.get(i).x - mx, dy = points.get(i).y - my;
            coords[i][0] = (dx * axes[1][1] - dy * axes[1][0]) / det;
            coords[i][1] = (axes[0][0] * dy - axes[0][1] * dx) / det;
        }
        return coords;
    }

    private static double extent(double[][] coords, int column) {
        double[] values = new double[coords.length];
        for (int i = 0; i < coords.length; i++) values[i] = coords[i][column];
        java.util.Arrays.sort(values);
        int trim = (int) Math.floor(values.length * .02);
        return values[values.length - 1 - trim] - values[trim];
    }

    private static void flip(double[][] coords, int column) {
        for (double[] c : coords) c[column] = -c[column];
    }

    /** Median distance between neighboring holes along a direction. */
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

    /** Rotates the candidate's corner order to best match the previous frame's corners. */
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
            if (cost < bestCost) { bestCost = cost; bestShift = shift; }
        }
        if (bestShift == 0) return;
        float[] copy = candidate.clone();
        for (int i = 0; i < 4; i++) {
            int j = (i + bestShift) % 4;
            candidate[i * 2] = copy[j * 2];
            candidate[i * 2 + 1] = copy[j * 2 + 1];
        }
    }

    private static float[] extremeCorners(List<Point> points, int width, int height) {
        Point topLeft = null, topRight = null, bottomRight = null, bottomLeft = null;
        double minSum = Double.MAX_VALUE, maxSum = -Double.MAX_VALUE;
        double minDiff = Double.MAX_VALUE, maxDiff = -Double.MAX_VALUE;
        for (Point point : points) {
            double sum = point.x + point.y;
            double diff = point.x - point.y;
            if (sum < minSum) { minSum = sum; topLeft = point; }
            if (sum > maxSum) { maxSum = sum; bottomRight = point; }
            if (diff > maxDiff) { maxDiff = diff; topRight = point; }
            if (diff < minDiff) { minDiff = diff; bottomLeft = point; }
        }
        if (topLeft == null || topRight == null || bottomRight == null || bottomLeft == null) {
            return null;
        }
        Point[] ordered = {topLeft, topRight, bottomRight, bottomLeft};
        double centerX = 0, centerY = 0;
        for (Point point : ordered) { centerX += point.x; centerY += point.y; }
        centerX /= 4.0;
        centerY /= 4.0;
        float[] corners = new float[8];
        for (int i = 0; i < ordered.length; i++) {
            double expandedX = centerX + (ordered[i].x - centerX) * 1.08;
            double expandedY = centerY + (ordered[i].y - centerY) * 1.08;
            corners[i * 2] = (float) (expandedX / width);
            corners[i * 2 + 1] = (float) (expandedY / height);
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

    private static double[] solveHomography(float[] corners) {
        double[][] matrix = new double[8][9];
        double[] sx = {0, 1, 1, 0}, sy = {0, 0, 1, 1};
        for (int i = 0; i < 4; i++) {
            double x = sx[i], y = sy[i];
            double u = corners[i * 2], v = corners[i * 2 + 1];
            int row = i * 2;
            matrix[row][0] = x; matrix[row][1] = y; matrix[row][2] = 1;
            matrix[row][6] = -u * x; matrix[row][7] = -u * y; matrix[row][8] = u;
            matrix[row + 1][3] = x; matrix[row + 1][4] = y; matrix[row + 1][5] = 1;
            matrix[row + 1][6] = -v * x; matrix[row + 1][7] = -v * y; matrix[row + 1][8] = v;
        }
        for (int column = 0; column < 8; column++) {
            int pivot = column;
            for (int row = column + 1; row < 8; row++) {
                if (Math.abs(matrix[row][column]) > Math.abs(matrix[pivot][column])) pivot = row;
            }
            if (Math.abs(matrix[pivot][column]) < 1e-9) return null;
            double[] swap = matrix[column]; matrix[column] = matrix[pivot]; matrix[pivot] = swap;
            double divisor = matrix[column][column];
            for (int item = column; item < 9; item++) matrix[column][item] /= divisor;
            for (int row = 0; row < 8; row++) {
                if (row == column) continue;
                double factor = matrix[row][column];
                for (int item = column; item < 9; item++) matrix[row][item] -= factor * matrix[column][item];
            }
        }
        double[] h = new double[8];
        for (int row = 0; row < 8; row++) h[row] = matrix[row][8];
        return h;
    }

    private static BoardTrackingResult result(BoardTrackingResult.State state, float confidence,
                                              float[] board, float[] projected, float[] holes,
                                              long started,
                                              String detail) {
        return result(state, confidence, board, null, projected, holes, started, detail, false);
    }

    private static BoardTrackingResult result(BoardTrackingResult.State state, float confidence,
                                              float[] board, float[] outline, float[] projected,
                                              float[] holes, long started, String detail) {
        return result(state, confidence, board, outline, projected, holes, started, detail, false);
    }

    private static BoardTrackingResult result(BoardTrackingResult.State state, float confidence,
                                              float[] board, float[] outline, float[] projected,
                                              float[] holes, long started, String detail,
                                              boolean held) {
        return new BoardTrackingResult(state, confidence, board, outline, projected, holes,
                SystemClock.elapsedRealtime() - started, detail, held);
    }

    private static float polygonArea(float[] corners) {
        double area = 0;
        for (int i = 0; i < 4; i++) {
            int next = (i + 1) % 4;
            area += corners[i * 2] * corners[next * 2 + 1]
                    - corners[next * 2] * corners[i * 2 + 1];
        }
        return (float) Math.abs(area * .5);
    }

    private static float distance(float[] corners, int first, int second) {
        float dx = corners[first * 2] - corners[second * 2];
        float dy = corners[first * 2 + 1] - corners[second * 2 + 1];
        return (float) Math.sqrt(dx * dx + dy * dy);
    }

    private static double distance(Point a, Point b) {
        double dx = a.x - b.x, dy = a.y - b.y;
        return Math.sqrt(dx * dx + dy * dy);
    }

    private static float clamp01(float value) {
        return Math.max(0f, Math.min(1f, value));
    }

    private static final class Candidate {
        final float[] corners;
        final float[] holeCenters;
        final float confidence;
        final String detail;
        /** Hole pitch as a fraction of the frame width. */
        final float spacing;

        final float[] outline;
        /** Nearly every hole of the board was found on a regular grid. */
        final boolean complete;

        Candidate(float[] corners, float[] outline, float[] holeCenters, float confidence,
                  String detail, float spacing, boolean complete) {
            this.complete = complete;
            this.corners = corners;
            this.outline = outline;
            this.holeCenters = holeCenters;
            this.confidence = confidence;
            this.detail = detail;
            this.spacing = spacing;
        }
    }

    private static final class Cluster {
        final List<Point> points;
        final double spacing;
        final double spacingCv;

        Cluster(List<Point> points, double spacing, double spacingCv) {
            this.points = points;
            this.spacing = spacing;
            this.spacingCv = spacingCv;
        }
    }
}
