package com.goeum.bonusglass.partb.vision;

import android.graphics.Bitmap;
import android.os.SystemClock;

import com.goeum.bonusglass.partb.model.BoardTrackingResult;
import com.goeum.bonusglass.partb.model.BoardTrackingResult.BoardRegion;
import com.goeum.bonusglass.partb.model.BoardTrackingResult.State;

import org.opencv.core.Point;

import java.util.ArrayDeque;
import java.util.List;
import java.util.Locale;

/** Finds and follows a breadboard from its grid of holes. */
public final class PlanarBreadboardTracker {
    // Detection
    private static final int ANALYSIS_MAX_WIDTH = 1280;   // full size: distant holes are 2-3 px

    // a board at arm's length is 1-3% of the frame
    private static final float MIN_AREA_RATIO = .005f;
    private static final float MAX_BOARD_AREA_SPACINGS = 1300f;   // more means holes on hands/desk
    private static final int COMPLETE_BOARD_HOLES = 250;
    private static final double COMPLETE_BOARD_MAX_CV = .35;

    // Tracking
    private static final int FAILURES_BEFORE_LOST = 6;
    private static final float RELIABLE_CONFIDENCE = .50f;
    private static final float KEEP_TRACKING_CONFIDENCE = .35f;

    private static final float JITTER_SPACINGS = 3f;   // damp edge-hole flicker, follow head turns
    private static final float JITTER_NEW_WEIGHT = .4f;
    private static final float MOTION_NEW_WEIGHT = .75f;

    // Across the board: 1.95 x the 9 pitches of rows A-J, about 1.2x that in hole spacings
    // (measured). Standing, the row fit at times locks onto half of it.
    private static final float OUTLINE_ACROSS_SPACINGS = 1.95f * 9 * 1.2f;
    private static final float OUTLINE_ACROSS_SLACK = .3f;
    private static final int MAX_HELD_SAMPLES = 40;   // about 10 s with the board covered
    private static final float MAX_SIZE_JUMP = .12f;   // a sudden size change means partly covered
    private static final int SIZE_CHANGE_CONFIRMATIONS = 3, SIZE_CHANGE_WINDOW = 6;

    private final BoardRegion region;
    private final HeadMotion headMotion = new HeadMotion();
    private final ArrayDeque<Boolean> recentSizeJumps = new ArrayDeque<>();

    private float[] stableCorners;   // null while not tracking
    private float[] stableOutline;
    private float[] outlineFound;   // the last outline found, and the hole quad's center then
    private float[] holesAtOutline;
    private int heldSamples;

    private int consecutiveFailures;
    private String rejectReason = "";
    private volatile float lastShift;   // head motion since the previous sample, frame fractions

    public PlanarBreadboardTracker(BoardRegion region) {
        this.region = region;
    }

    /** How far the view moved between the last two samples, as a fraction of the frame. */
    public float lastShift() {
        return lastShift;
    }

    public synchronized void reset() {
        forgetPose();
        consecutiveFailures = 0;
        heldSamples = 0;
        recentSizeJumps.clear();
        headMotion.reset();
    }

    public synchronized BoardTrackingResult analyze(Bitmap frame) {
        long started = SystemClock.elapsedRealtime();
        float[] motion = headMotion.since(frame);

        lastShift = (float) Math.hypot(motion[0], motion[1]);
        Candidate candidate = detect(frame);
        boolean tracking = stableCorners != null;

        float required = tracking ? KEEP_TRACKING_CONFIDENCE : RELIABLE_CONFIDENCE;
        boolean weak = candidate == null || candidate.confidence < required;
        float confidence = candidate == null ? 0f : candidate.confidence;
        String detail = candidate == null ? "rejected: " + rejectReason : candidate.detail;

        // Board covered: carry the last pose along with the head.
        if (weak && tracking && heldSamples < MAX_HELD_SAMPLES) {
            consecutiveFailures++;
            double[] homography = holdPose(motion);

            if (homography != null) {
                return held(confidence, homography, started,
                        String.format(Locale.US, "held %d (board covered) | %s", heldSamples,
                                detail));
            }
        }

        // A sudden size change means a cover, unless it persists or the grid is complete.
        boolean sizeJump = !weak && tracking && sizeJumped(candidate);
        boolean heldPoseIsWrong = sizeJump && candidate.complete;
        boolean partlyCovered = sizeJump && !candidate.complete;
        int jumps = noteSizeJump(partlyCovered);

        if (partlyCovered && jumps < SIZE_CHANGE_CONFIRMATIONS && heldSamples < MAX_HELD_SAMPLES) {
            double[] homography = holdPose(motion);

            if (homography != null) {
                return held(confidence, homography, started,
                        "held (board partly covered) | " + detail);
            }
        }

        if (partlyCovered) recentSizeJumps.clear();

        if (weak) {
            heldSamples = 0;
            boolean lost = ++consecutiveFailures >= FAILURES_BEFORE_LOST;

            if (lost) forgetPose();

            return failure(lost ? State.LOST : State.LOW_CONFIDENCE, confidence, started, detail);
        }

        consecutiveFailures = 0;
        heldSamples = 0;

        if (heldPoseIsWrong) {
            forgetPose();
            recentSizeJumps.clear();
        }

        stableCorners = smooth(stableCorners, candidate.corners, candidate.spacing);
        double[] homography = Quad.homography(stableCorners);

        if (homography == null) {
            stableCorners = null;
            consecutiveFailures = FAILURES_BEFORE_LOST;
            return failure(State.LOST, 0f, started, "singular homography");
        }

        // Standing, most frames miss the row pattern: move the last outline with the holes
        // (not their size, which flickers), so it neither freezes nor shrinks to the holes.
        if (candidate.outline != null) {
            stableOutline = smooth(carriedOutline(), candidate.outline, candidate.spacing);
            outlineFound = stableOutline.clone();
            holesAtOutline = Quad.center(stableCorners);
        } else if (outlineFound != null) {
            stableOutline = carriedOutline();
        }

        return result(tracking ? State.TRACKING : State.DETECTED, candidate.confidence,
                stableCorners,
                stableOutline, projectRegion(homography), candidate.holeCenters, started,
                candidate.detail, false);
    }

    /** The board in this frame alone, or null with rejectReason set. */
    private Candidate detect(Bitmap frame) {
        rejectReason = "frame too small";

        if (frame.getWidth() < 80 || frame.getHeight() < 60) return null;

        double scale = Math.min(1.0, ANALYSIS_MAX_WIDTH / (double) frame.getWidth());
        int width = Math.max(1, (int) Math.round(frame.getWidth() * scale));
        int height = Math.max(1, (int) Math.round(frame.getHeight() * scale));

        List<Point> holes = HoleFinder.find(frame, width, height);
        rejectReason = String.format(Locale.US, "no regular cluster (holeBlobs=%d)", holes.size());
        HoleCluster cluster = HoleCluster.largest(holes, width, height);

        if (cluster == null) return null;

        List<Point> cornerPoints = cluster.withoutIsolatedPoints();

        if (cornerPoints.size() < HoleCluster.MIN_HOLES) cornerPoints = cluster.points;

        float[] corners = Quad.around(cornerPoints, width, height);

        if (corners == null) return null;

        BoardOutline outline = BoardOutline.fit(cornerPoints, cluster.spacing, width, height);

        int holeCount = cluster.points.size();
        float areaRatio = Quad.area(corners);
        float[] outlineCorners = outline.corners;
        String outlineReason = outline.reason;

        if (outlineCorners != null) {
            float[] px = outlineCorners.clone();

            for (int i = 0; i < 8; i += 2) {
                px[i] *= width;
                px[i + 1] *= height;
            }

            float across = Quad.sides(px)[1] / (float) cluster.spacing / OUTLINE_ACROSS_SPACINGS;

            if (Math.abs(across - 1) > OUTLINE_ACROSS_SLACK) outlineCorners = null;

            outlineReason = String.format(Locale.US, "%s across=%.2f",
                    outlineCorners == null ? "rejected" : "ok", across);
        }
        float[] side = Quad.sides(corners);
        float aspect = side[0] / Math.max(.001f, side[1]);

        if (areaRatio < MIN_AREA_RATIO || areaRatio > .92f || aspect < 1.08f || aspect > 6.5f) {
            rejectReason = String.format(Locale.US,
                    "shape holes=%d spacing=%.1f area=%.3f aspect=%.2f",
                    holeCount, cluster.spacing, areaRatio, aspect);
            return null;
        }

        float areaSpacings = areaRatio * width * height /
                Math.max(1f, (float) (cluster.spacing * cluster.spacing));

        if (areaSpacings > MAX_BOARD_AREA_SPACINGS) {
            rejectReason = String.format(Locale.US,
                    "scattered holes=%d spacing=%.1f area=%.3f (%.0f spacings)",
                    holeCount, cluster.spacing, areaRatio, areaSpacings);
            return null;
        }

        float countScore = clamp01((holeCount - HoleCluster.MIN_HOLES) / 110f);
        float regularityScore = clamp01(1f - (float) cluster.spacingCv / .65f);
        float areaScore = clamp01((areaRatio - MIN_AREA_RATIO) / .05f);
        float confidence = .45f * countScore + .40f * regularityScore + .15f * areaScore;

        String detail = String.format(Locale.US,
                "holes=%d spacing=%.1f cv=%.2f area=%.3f outline=%s",
                holeCount, cluster.spacing, cluster.spacingCv, areaRatio, outlineReason);

        boolean complete = outlineCorners != null && holeCount >= COMPLETE_BOARD_HOLES
                && cluster.spacingCv <= COMPLETE_BOARD_MAX_CV;

        return new Candidate(corners, outlineCorners, normalized(cluster.points, width, height),
                confidence,
                detail, (float) (cluster.spacing / width), complete);
    }

    private void forgetPose() {
        stableCorners = null;
        stableOutline = null;
        outlineFound = null;
    }

    private float[] carriedOutline() {
        if (outlineFound == null) return null;

        float[] center = Quad.center(stableCorners), outline = outlineFound.clone();
        Quad.translate(outline, new float[]{center[0] - holesAtOutline[0],
                center[1] - holesAtOutline[1]});
        return outline;
    }

    /** Moves the last pose by the head motion. @return its homography, or null */
    private double[] holdPose(float[] motion) {
        heldSamples++;
        Quad.translate(stableCorners, motion);
        Quad.translate(stableOutline, motion);
        return Quad.homography(stableCorners);
    }

    /** @return how many of the recent samples had a partly-covered size jump */
    private int noteSizeJump(boolean jump) {
        recentSizeJumps.addLast(jump);

        while (recentSizeJumps.size() > SIZE_CHANGE_WINDOW) recentSizeJumps.removeFirst();

        int jumps = 0;

        for (boolean recent : recentSizeJumps) if (recent) jumps++;

        return jumps;
    }

    private boolean sizeJumped(Candidate candidate) {
        boolean useOutline = stableOutline != null && candidate.outline != null;
        float[] before = Quad.sides(useOutline ? stableOutline : stableCorners);
        float[] after = Quad.sides(useOutline ? candidate.outline : candidate.corners);

        return Math.abs(after[0] / Math.max(1e-6f, before[0]) - 1f) > MAX_SIZE_JUMP
                || Math.abs(after[1] / Math.max(1e-6f, before[1]) - 1f) > MAX_SIZE_JUMP;
    }

    /** Damps small corner jitter and follows larger motion. */
    private static float[] smooth(float[] stable, float[] candidate, float spacing) {
        if (stable == null) return candidate.clone();

        Quad.alignOrder(candidate, stable);
        float jitterLimit = JITTER_SPACINGS * spacing;

        for (int x = 0; x < 8; x += 2) {
            float dx = candidate[x] - stable[x], dy = candidate[x + 1] - stable[x + 1];
            float weight = (float) Math.hypot(dx, dy) < jitterLimit ? JITTER_NEW_WEIGHT :
                    MOTION_NEW_WEIGHT;

            stable[x] += dx * weight;
            stable[x + 1] += dy * weight;
        }

        return stable;
    }

    private float[] projectRegion(double[] homography) {
        return Quad.project(homography,
                new float[]{region.left, region.top, region.right, region.top,
                        region.right, region.bottom, region.left, region.bottom});
    }

    private BoardTrackingResult held(float confidence, double[] homography, long started,
                                     String detail) {
        return result(State.LOW_CONFIDENCE, confidence, stableCorners, stableOutline,
                projectRegion(homography), null, started, detail, true);
    }

    private static BoardTrackingResult failure(State state, float confidence, long started,
                                               String detail) {
        return result(state, confidence, null, null, null, null, started, detail, false);
    }

    private static BoardTrackingResult result(State state, float confidence, float[] board,
                                              float[] outline,
                                              float[] projected, float[] holes, long started,
                                              String detail,
                                              boolean held) {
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
}
