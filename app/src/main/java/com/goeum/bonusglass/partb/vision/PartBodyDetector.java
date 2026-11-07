package com.goeum.bonusglass.partb.vision;

import android.graphics.Bitmap;

import com.goeum.bonusglass.partb.board.BreadboardLattice;
import com.goeum.bonusglass.partb.board.FootprintSelector;

import org.opencv.android.Utils;
import org.opencv.core.Core;
import org.opencv.core.Mat;
import org.opencv.core.MatOfDouble;
import org.opencv.core.MatOfPoint;
import org.opencv.core.MatOfPoint2f;
import org.opencv.core.Point;
import org.opencv.core.RotatedRect;
import org.opencv.core.Scalar;
import org.opencv.core.Size;
import org.opencv.imgproc.Imgproc;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Finds parts whose legs are hidden under the body and places them on the hole grid:
 * the red LED (a round red dome) and a four-leg push button (a dark square body, or the
 * large button's blue square cap). Leg holes come from {@link FootprintSelector}.
 */
public final class PartBodyDetector {
    public static final class Result {
        public final FootprintSelector.Led led;
        public final FootprintSelector.Button button;
        public final float[] ledPoint, buttonPoint;   // body centers, normalized frame coords
        public final String detail;
        Result(FootprintSelector.Led led, FootprintSelector.Button button, float[] ledPoint,
               float[] buttonPoint, String detail) {
            this.led = led; this.button = button;
            this.ledPoint = ledPoint; this.buttonPoint = buttonPoint;
            this.detail = detail;
        }
    }

    private static final int PITCH = 16;
    private static final double MARGIN = 1.5;
    // An LED often leans past row A or J, so the view reaches over the rails in that direction.
    private static final double ROW_MARGIN = 5.5;
    // Pixels: wider than a wire, so opening the red mask leaves only the LED's dome.
    private static final int WIRE_REMOVING_KERNEL = 13;
    private static final int CONFIRM = 3, WINDOW = 6;
    // Heights (in hole pitches) of what the camera sees, used to undo the viewing-angle shift:
    // the top of a 6 mm push button, and an LED dome. The LED's legs bend, so its dome sits far
    // lower than the leg length. Both values were measured on the recordings.
    private static final double LED_DOME_HEIGHT = .8, BUTTON_TOP_HEIGHT = .7;
    // What the camera can recognize on a small button is its round black plunger: the square
    // body is light-colored and blends into the board. The body side is fixed by the part.
    private static final double BUTTON_BODY_SIDE = 2.5;
    // Measured on the recordings: the plunger shows as about .4 to 1 square pitch, and it is the
    // roundness that separates it from shadows and the gaps between fingers.
    private static final double PLUNGER_MIN_AREA = .4, PLUNGER_MAX_AREA = 2.6, PLUNGER_MAX_ASPECT = 1.9;
    private static final double PLUNGER_MIN_FILL = .6, PLUNGER_MIN_ROUNDNESS = .7;
    // Video blur lightens the small plunger. Its shadow can also merge with it, which a stricter
    // darkness separates, so several levels are tried in turn.
    private static final double[] DARK_OF_BOARD_BRIGHTNESS = {.7, .6, .5};
    // The body spans three columns, so its center cannot sit over the first or last column.
    private static final double PLUNGER_EDGE_COLUMNS = 1.2;

    private final Voter<FootprintSelector.Led> leds = new Voter<>();
    private final Voter<FootprintSelector.Button> buttons = new Voter<>();
    private float[] ledPoint, buttonPoint;

    public synchronized void reset() {
        leds.reset();
        buttons.reset();
    }

    /** @param blocked holes taken by other parts (resistor leads, wire ends) */
    public synchronized Result detect(Bitmap frame, BreadboardLattice lattice, Set<String> blocked) {
        return detect(frame, lattice, blocked, null);
    }

    /** @param change hole change against the empty board ([row][column], 0..1), or null */
    public synchronized Result detect(Bitmap frame, BreadboardLattice lattice, Set<String> blocked,
                                      double[][] change) {
        if (lattice == null) return new Result(leds.update(null, null), buttons.update(null, null),
                null, null, "hole grid not fitted");
        Mat canonical = canonical(frame, lattice), hsv = new Mat();
        StringBuilder detail = new StringBuilder();
        try {
            Imgproc.cvtColor(canonical, hsv, Imgproc.COLOR_RGB2HSV);

            Mat red = new Mat(), upper = new Mat();
            Core.inRange(hsv, new Scalar(0, 100, 60), new Scalar(9, 255, 255), red);
            Core.inRange(hsv, new Scalar(170, 100, 60), new Scalar(180, 255, 255), upper);
            Core.bitwise_or(red, upper, red);
            upper.release();
            Imgproc.morphologyEx(red, red, Imgproc.MORPH_OPEN, Imgproc.getStructuringElement(
                    Imgproc.MORPH_ELLIPSE, new Size(WIRE_REMOVING_KERNEL, WIRE_REMOVING_KERNEL)));
            Blob dome = bestBlob(red, 1.0, 10, 2.2, 0);
            red.release();
            FootprintSelector.Led led = null;
            if (dome != null) {
                // Leg holes barely change when a leg goes in; the dome is what changes, and it
                // stands above the legs, so locate the legs under the dome's corrected base.
                double[] base = lattice.baseOf(dome.column, dome.row, LED_DOME_HEIGHT);
                // A leaning dome can be past the outermost row, but its legs are in the holes.
                double legRow = Math.max(0, Math.min(11, base[1]));
                led = FootprintSelector.led(base[0], legRow, lattice.columns, blocked);
                detail.append(String.format(Locale.US, "red dome at %.1f/%.1f (base %.1f/%.1f)",
                        dome.column, dome.row, base[0], base[1]));
                ledPoint = lattice.framePoint(dome.column, dome.row);
            } else {
                detail.append("no red dome");
            }

            // Small button's black plunger, judged against this frame's board brightness; or
            // the large button's blue square cap.
            List<Mat> channels = new ArrayList<>();
            Core.split(hsv, channels);
            MatOfDouble mean = new MatOfDouble(), deviation = new MatOfDouble();
            Mat boardValues = channels.get(2).rowRange(boardRows(hsv));
            Core.meanStdDev(boardValues, mean, deviation);
            boardValues.release();
            double boardBrightness = mean.get(0, 0)[0];
            mean.release();
            deviation.release();
            for (Mat channel : channels) channel.release();
            Mat blue = new Mat();
            Core.inRange(hsv, new Scalar(95, 120, 60), new Scalar(125, 255, 255), blue);
            keepBoardRows(blue);
            Blob plunger = findPlunger(hsv, boardBrightness, lattice.columns);
            Blob cap = bestBlob(blue, 8, 40, 1.5, .6);
            blue.release();
            Blob body = cap != null ? cap : plunger;
            FootprintSelector.Button button = null;
            if (body != null) {
                double[] base = lattice.baseOf(body.column, body.row, BUTTON_TOP_HEIGHT);
                double side = cap != null ? cap.side : BUTTON_BODY_SIDE;
                button = FootprintSelector.button(base[0], base[1], side, lattice.columns, blocked);
                detail.append(String.format(Locale.US, ", %s %.1f pitches at %.1f/%.1f (base %.1f/%.1f)",
                        cap != null ? "blue cap" : "plunger", body.side, body.column, body.row,
                        base[0], base[1]));
                buttonPoint = lattice.framePoint(body.column, body.row);
            } else {
                detail.append(", no button body");
            }
            return new Result(leds.update(led, led == null ? null : led.holeA + "-" + led.holeB),
                    buttons.update(button, button == null ? null
                            : String.join("", button.sideA) + "|" + String.join("", button.sideB)),
                    ledPoint, buttonPoint, detail.toString());
        } finally {
            canonical.release();
            hsv.release();
        }
    }

    /** Image rows of the terminal area, without the extra reach used for the LED. */
    private static org.opencv.core.Range boardRows(Mat image) {
        int extra = (int) ((ROW_MARGIN - MARGIN) * PITCH);
        return new org.opencv.core.Range(extra, image.rows() - extra);
    }

    private static void keepBoardRows(Mat mask) {
        org.opencv.core.Range rows = boardRows(mask);
        Imgproc.rectangle(mask, new Point(0, 0), new Point(mask.cols(), rows.start), new Scalar(0), -1);
        Imgproc.rectangle(mask, new Point(0, rows.end), new Point(mask.cols(), mask.rows()), new Scalar(0), -1);
    }

    private static Blob findPlunger(Mat hsv, double boardBrightness, int columns) {
        Mat mask = new Mat();
        try {
            for (double share : DARK_OF_BOARD_BRIGHTNESS) {
                Core.inRange(hsv, new Scalar(0, 0, 0), new Scalar(180, 255, boardBrightness * share), mask);
                int left = (int) ((PLUNGER_EDGE_COLUMNS + MARGIN) * PITCH);
                int right = (int) ((columns - PLUNGER_EDGE_COLUMNS + 1 + MARGIN) * PITCH);
                Imgproc.rectangle(mask, new Point(0, 0), new Point(left, mask.rows()), new Scalar(0), -1);
                Imgproc.rectangle(mask, new Point(right, 0), new Point(mask.cols(), mask.rows()), new Scalar(0), -1);
                keepBoardRows(mask);
                Blob plunger = roundestBlob(mask, PLUNGER_MIN_AREA, PLUNGER_MAX_AREA,
                        PLUNGER_MAX_ASPECT, PLUNGER_MIN_FILL);
                if (plunger != null) return plunger;
            }
            return null;
        } finally {
            mask.release();
        }
    }

    /**
     * Largest blob within the size range (in square pitches) that is compact enough.
     * @param minFill blob area over its bounding box area (squares fill it, rings do not)
     */
    private static Blob bestBlob(Mat mask, double minArea, double maxArea, double maxAspect, double minFill) {
        return pickBlob(mask, minArea, maxArea, maxAspect, minFill, 0);
    }

    /** Roundest blob instead of the largest: the button's shadow can be larger than its plunger. */
    private static Blob roundestBlob(Mat mask, double minArea, double maxArea, double maxAspect, double minFill) {
        return pickBlob(mask, minArea, maxArea, maxAspect, minFill, PLUNGER_MIN_ROUNDNESS);
    }

    private static Blob pickBlob(Mat mask, double minArea, double maxArea, double maxAspect,
                                 double minFill, double minRoundness) {
        Imgproc.morphologyEx(mask, mask, Imgproc.MORPH_OPEN,
                Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, new Size(5, 5)));
        List<MatOfPoint> contours = new ArrayList<>();
        Mat hierarchy = new Mat();
        Imgproc.findContours(mask, contours, hierarchy, Imgproc.RETR_EXTERNAL, Imgproc.CHAIN_APPROX_SIMPLE);
        hierarchy.release();
        Blob best = null;
        double bestScore = -1;
        for (MatOfPoint contour : contours) {
            double area = Imgproc.contourArea(contour);
            double squarePitches = area / (PITCH * PITCH);
            if (squarePitches < minArea || squarePitches > maxArea) { contour.release(); continue; }
            MatOfPoint2f points = new MatOfPoint2f(contour.toArray());
            RotatedRect rect = Imgproc.minAreaRect(points);
            double perimeter = Imgproc.arcLength(points, true);
            points.release();
            contour.release();
            double longSide = Math.max(rect.size.width, rect.size.height);
            double shortSide = Math.max(1, Math.min(rect.size.width, rect.size.height));
            if (longSide / shortSide > maxAspect) continue;
            if (area / (rect.size.width * rect.size.height + 1e-6) < minFill) continue;
            double roundness = 4 * Math.PI * area / Math.max(1, perimeter * perimeter);
            if (roundness < minRoundness) continue;
            // Zero means "any shape", where the largest wins; otherwise the roundest does.
            double score = minRoundness > 0 ? roundness : area;
            if (score > bestScore) {
                bestScore = score;
                best = new Blob(rect.center.x / PITCH - MARGIN, 11 + ROW_MARGIN - rect.center.y / PITCH,
                        Math.sqrt(area) / PITCH, area);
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
            target[i] = new Point((corners[i][0] + MARGIN) * PITCH, (11 + ROW_MARGIN - corners[i][1]) * PITCH);
        }
        Mat rgba = new Mat(), rgb = new Mat(), output = new Mat();
        Utils.bitmapToMat(frame, rgba);
        Imgproc.cvtColor(rgba, rgb, Imgproc.COLOR_RGBA2RGB);
        MatOfPoint2f src = new MatOfPoint2f(source), dst = new MatOfPoint2f(target);
        Mat transform = Imgproc.getPerspectiveTransform(src, dst);
        Imgproc.warpPerspective(rgb, output, transform,
                new Size((columns + 2 * MARGIN) * PITCH, (11 + 2 * ROW_MARGIN) * PITCH),
                Imgproc.INTER_LINEAR, Core.BORDER_CONSTANT, new Scalar(255, 255, 255));
        rgba.release(); rgb.release(); src.release(); dst.release(); transform.release();
        return output;
    }

    private static final class Blob {
        final double column, row, side, area;
        Blob(double column, double row, double side, double area) {
            this.column = column; this.row = row; this.side = side; this.area = area;
        }
    }

    /** Confirms an answer seen in CONFIRM of the last WINDOW frames; keeps it through misses. */
    private static final class Voter<T> {
        private final ArrayDeque<String> recent = new ArrayDeque<>();
        private String confirmedKey;
        private T confirmed;
        private int misses;

        void reset() {
            recent.clear();
            confirmedKey = null;
            confirmed = null;
            misses = 0;
        }

        T update(T value, String key) {
            recent.addLast(key == null ? "" : key);
            while (recent.size() > WINDOW) recent.removeFirst();
            if (key == null) {
                if (confirmed != null && ++misses >= 4) { confirmed = null; confirmedKey = null; misses = 0; }
                return confirmed;
            }
            misses = 0;
            if (key.equals(confirmedKey)) { confirmed = value; return confirmed; }
            int votes = 0;
            for (String k : recent) if (k.equals(key)) votes++;
            if (votes >= CONFIRM) { confirmed = value; confirmedKey = key; }
            return confirmed;
        }
    }
}
