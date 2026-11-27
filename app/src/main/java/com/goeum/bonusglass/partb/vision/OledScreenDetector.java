package com.goeum.bonusglass.partb.vision;

import android.graphics.Bitmap;

import com.goeum.bonusglass.partb.board.BreadboardLattice;

import org.opencv.android.Utils;
import org.opencv.core.Core;
import org.opencv.core.Mat;
import org.opencv.core.MatOfPoint;
import org.opencv.core.MatOfPoint2f;
import org.opencv.core.Point;
import org.opencv.core.Rect;
import org.opencv.core.RotatedRect;
import org.opencv.core.Scalar;
import org.opencv.core.Size;
import org.opencv.imgproc.Imgproc;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.opencv.core.CvType;

/** The OLED module (the darkest rectangle) and whether its screen is lit. */
public final class OledScreenDetector {
    public enum State {NOT_SEEN, LIT, DARK}

    public static final class Result {
        public final State state;

        /** Columns and row positions covered by the glass, or null when it was not seen. */
        public final double[] glassBox;
        public final double firstColumn, lastColumn;
        public final String detail;

        Result(State state, double[] glassBox, String detail) {
            this.state = state;
            this.glassBox = glassBox;
            this.firstColumn = glassBox == null ? 0 : glassBox[0];
            this.lastColumn = glassBox == null ? 0 : glassBox[2];
            this.detail = detail;
        }
    }

    private static final int PITCH = 16;
    private static final double MARGIN = 1.5, ROW_MARGIN = 5.5;

    // runner-05: a 0.96" glass is ~7 x 9.5 pitches, half the board's brightness.
    private static final double GLASS_MIN_AREA = 15, GLASS_MAX_AREA = 90, GLASS_MAX_ASPECT = 3.2;
    private static final double GLASS_MIN_FILL = .6;
    private static final double GLASS_OF_BOARD_BRIGHTNESS = .6;

    // Bright pixels inside the glass: lit ~1 square pitch, dark ~.2 (noise).
    private static final double LIT_MIN_SQUARE_PITCHES = .5;

    // Lit screen pixels are brighter and greener than the blue button cap.
    private static final Scalar CYAN_LOW = new Scalar(75, 90, 230);
    private static final Scalar CYAN_HIGH = new Scalar(100, 255, 255);

    // Without a grid: around the board outline, 1.8x wide since the pose can trail.
    private static final double OUTLINE_LONG = 33, OUTLINE_SHORT = 21.5, OUTLINE_SEARCH = 1.8;
    private static final int CONFIRM = 3, WINDOW = 5;

    private final ArrayDeque<State> recent = new ArrayDeque<>();
    private State confirmed = State.NOT_SEEN;

    public synchronized void reset() {
        recent.clear();
        confirmed = State.NOT_SEEN;
    }

    /** @param outline board corners for when the grid does not fit, or null */
    public synchronized Result detect(Bitmap frame, BreadboardLattice lattice, float[] outline) {
        if (lattice == null)
            return outline == null
                    ? new Result(confirmed, null, "hole grid not fitted") :
                    litByOutline(frame, outline);

        Mat canonical = canonical(frame, lattice), hsv = new Mat(), dark = new Mat();

        try {
            Imgproc.cvtColor(canonical, hsv, Imgproc.COLOR_RGB2HSV);
            double cyan = cyanPitches(hsv);

            if (cyan >= LIT_MIN_SQUARE_PITCHES)
                return new Result(vote(State.LIT), null,
                        String.format(Locale.US, "%.2f sq pitches lit cyan", cyan));

            List<Mat> channels = new ArrayList<>();
            Core.split(hsv, channels);

            int extra = (int) ((ROW_MARGIN - MARGIN) * PITCH);
            Mat boardValues = channels.get(2).rowRange(extra, hsv.rows() - extra);

            // The plastic: the brighter half of the board area, without holes, wires and parts.
            double overall = Core.mean(boardValues).val[0];
            Mat brighter = new Mat();

            Core.compare(boardValues, new Scalar(overall), brighter, Core.CMP_GT);
            double boardBrightness = Core.mean(boardValues, brighter).val[0];
            brighter.release();
            boardValues.release();

            for (Mat channel : channels) channel.release();

            Core.inRange(hsv, new Scalar(0, 0, 0),
                    new Scalar(180, 255, boardBrightness * GLASS_OF_BOARD_BRIGHTNESS), dark);

            // Open to drop holes and wires, then close across the game's thin lit lines.
            Imgproc.morphologyEx(dark, dark, Imgproc.MORPH_OPEN, Imgproc.getStructuringElement(
                    Imgproc.MORPH_RECT, new Size(PITCH * .8, PITCH * .8)));
            Imgproc.morphologyEx(dark, dark, Imgproc.MORPH_CLOSE, Imgproc.getStructuringElement(
                    Imgproc.MORPH_RECT, new Size(PITCH * .6, PITCH * .6)));

            StringBuilder why = new StringBuilder();
            RotatedRect glass = findGlass(dark, why);

            if (glass == null)
                return new Result(vote(State.NOT_SEEN), null, String.format(Locale.US,
                        "no screen glass (plastic %.0f, largest dark %s)", boardBrightness, why));

            // Only inside the shrunk glass: the module's board and pads read as lit.
            Mat inGlass = Mat.zeros(hsv.size(), CvType.CV_8UC1);
            Size innerSize = new Size(Math.max(1, glass.size.width - PITCH),
                    Math.max(1, glass.size.height - PITCH));
            RotatedRect inner = new RotatedRect(glass.center, innerSize, glass.angle);
            Point[] corners = new Point[4];

            inner.points(corners);
            Imgproc.fillConvexPoly(inGlass, new MatOfPoint(corners), new Scalar(255));

            Mat lit = new Mat(), white = new Mat();
            Core.inRange(hsv, new Scalar(0, 90, 170), new Scalar(180, 255, 255), lit);
            Core.inRange(hsv, new Scalar(0, 0, 235), new Scalar(180, 60, 255), white);
            Core.bitwise_or(lit, white, lit);
            Core.bitwise_and(lit, inGlass, lit);

            double litPitches = Core.countNonZero(lit) / (double) (PITCH * PITCH);
            lit.release();
            white.release();
            inGlass.release();

            State seen = litPitches >= LIT_MIN_SQUARE_PITCHES ? State.LIT : State.DARK;
            double[] area = area(glass.boundingRect());

            return new Result(vote(seen), area, String.format(Locale.US,
                    "glass %.0fx%.0f pitches at columns %.1f-%.1f, %.2f sq pitches lit",
                    Math.max(glass.size.width, glass.size.height) / PITCH,
                    Math.min(glass.size.width, glass.size.height) / PITCH, area[0], area[2],
                    litPitches));
        } finally {
            canonical.release();
            hsv.release();
            dark.release();
        }
    }

    /** Without the grid only lit pixels can be told apart, so a dark screen is not voted. */
    private Result litByOutline(Bitmap frame, float[] outline) {
        double cx = 0, cy = 0;

        for (int i = 0; i < 4; i++) {
            cx += outline[i * 2] / 4;
            cy += outline[i * 2 + 1] / 4;
        }

        double width = OUTLINE_LONG * OUTLINE_SEARCH * PITCH;
        double height = OUTLINE_SHORT * OUTLINE_SEARCH * PITCH;
        Point[] source = new Point[4], target = {new Point(0, 0), new Point(width, 0),
                new Point(width, height), new Point(0, height)};

        for (int i = 0; i < 4; i++) {
            source[i] = new Point((cx + (outline[i * 2] - cx) * OUTLINE_SEARCH) * frame.getWidth(),
                    (cy + (outline[i * 2 + 1] - cy) * OUTLINE_SEARCH) * frame.getHeight());
        }

        Mat hsv = warp(frame, source, target, new Size(width, height));

        try {
            Imgproc.cvtColor(hsv, hsv, Imgproc.COLOR_RGB2HSV);
            double cyan = cyanPitches(hsv);

            if (cyan >= LIT_MIN_SQUARE_PITCHES)
                return new Result(vote(State.LIT), null,
                        String.format(Locale.US, "%.2f sq pitches lit cyan (no grid)", cyan));

            return new Result(confirmed, null, "hole grid not fitted");
        } finally {
            hsv.release();
        }
    }

    /** Lit screen pixels, in square pitches. */
    private static double cyanPitches(Mat hsv) {
        Mat cyan = new Mat();
        Core.inRange(hsv, CYAN_LOW, CYAN_HIGH, cyan);
        double pitches = Core.countNonZero(cyan) / (double) (PITCH * PITCH);
        cyan.release();
        return pitches;
    }

    /** A canonical box as {first column, low row, last column, high row}. */
    private static double[] area(Rect box) {
        double first = box.x / (double) PITCH - MARGIN;
        double last = (box.x + box.width) / (double) PITCH - MARGIN;
        double top = 11 + ROW_MARGIN - box.y / (double) PITCH;
        double bottom = 11 + ROW_MARGIN - (box.y + box.height) / (double) PITCH;
        return new double[]{first, Math.min(top, bottom), last, Math.max(top, bottom)};
    }

    private State vote(State seen) {
        recent.addLast(seen);

        while (recent.size() > WINDOW) recent.removeFirst();

        int votes = 0;

        for (State s : recent) if (s == seen) votes++;

        if (votes >= CONFIRM) confirmed = seen;

        return confirmed;
    }

    private static RotatedRect findGlass(Mat mask, StringBuilder why) {
        List<MatOfPoint> contours = new ArrayList<>();
        Mat hierarchy = new Mat();

        Imgproc.findContours(mask, contours, hierarchy, Imgproc.RETR_EXTERNAL,
                Imgproc.CHAIN_APPROX_SIMPLE);
        hierarchy.release();

        RotatedRect best = null;
        double bestArea = 0, largest = 0;

        for (MatOfPoint contour : contours) {
            double area = Imgproc.contourArea(contour) / (PITCH * PITCH);
            MatOfPoint2f points = new MatOfPoint2f(contour.toArray());

            contour.release();

            if (area > largest) {
                largest = area;
                RotatedRect r = Imgproc.minAreaRect(points);
                why.setLength(0);
                why.append(String.format(Locale.US, "%.0f sq pitches, %.1fx%.1f",
                        area, r.size.width / PITCH, r.size.height / PITCH));
            }

            if (area < GLASS_MIN_AREA || area > GLASS_MAX_AREA) {
                points.release();
                continue;
            }

            RotatedRect rect = Imgproc.minAreaRect(points);
            points.release();
            double longSide = Math.max(rect.size.width, rect.size.height);
            double shortSide = Math.max(1, Math.min(rect.size.width, rect.size.height));
            double fill = area * PITCH * PITCH / (rect.size.width * rect.size.height + 1e-6);

            if (longSide / shortSide > GLASS_MAX_ASPECT || fill < GLASS_MIN_FILL) continue;

            if (area > bestArea) {
                bestArea = area;
                best = rect;
            }
        }

        return best;
    }

    private static Mat canonical(Bitmap frame, BreadboardLattice lattice) {
        int columns = lattice.columns;
        double[][] corners = {{-MARGIN, 11 + ROW_MARGIN}, {columns + MARGIN, 11 + ROW_MARGIN},
                {columns + MARGIN, -ROW_MARGIN}, {-MARGIN, -ROW_MARGIN}};
        Point[] source = new Point[4], target = new Point[4];

        for (int i = 0; i < 4; i++) {
            float[] f = lattice.framePoint(corners[i][0], corners[i][1]);
            source[i] = new Point(f[0] * frame.getWidth(), f[1] * frame.getHeight());
            target[i] = new Point((corners[i][0] + MARGIN) * PITCH,
                    (11 + ROW_MARGIN - corners[i][1]) * PITCH);
        }

        return warp(frame, source, target,
                new Size((columns + 2 * MARGIN) * PITCH, (11 + 2 * ROW_MARGIN) * PITCH));
    }

    private static Mat warp(Bitmap frame, Point[] source, Point[] target, Size size) {
        Mat rgba = new Mat(), rgb = new Mat(), output = new Mat();
        Utils.bitmapToMat(frame, rgba);
        Imgproc.cvtColor(rgba, rgb, Imgproc.COLOR_RGBA2RGB);

        MatOfPoint2f src = new MatOfPoint2f(source), dst = new MatOfPoint2f(target);
        Mat transform = Imgproc.getPerspectiveTransform(src, dst);

        Imgproc.warpPerspective(rgb, output, transform, size,
                Imgproc.INTER_LINEAR, Core.BORDER_CONSTANT, new Scalar(255, 255, 255));

        rgba.release();
        rgb.release();
        src.release();
        dst.release();
        transform.release();

        return output;
    }
}
