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
    private static final int CONFIRM = 3, WINDOW = 6;
    // Heights (in hole pitches) of what the camera sees, used to undo the viewing-angle shift:
    // the top of a 6 mm push button, and an LED dome. The LED's legs bend, so its dome sits far
    // lower than the leg length; this value was measured on the recorded board (A18-C18).
    private static final double LED_DOME_HEIGHT = .8, BUTTON_TOP_HEIGHT = 2.0;
    // What the camera can recognize on a small button is its round black plunger: the square
    // body is light-colored and blends into the board. The body side is fixed by the part.
    private static final double BUTTON_BODY_SIDE = 2.5;
    private static final double PLUNGER_MIN_AREA = .8, PLUNGER_MAX_AREA = 2.6, PLUNGER_MAX_ASPECT = 1.45;
    private static final double PLUNGER_MIN_FILL = .6, DARK_OF_BOARD_BRIGHTNESS = .6;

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
            Blob dome = bestBlob(red, 1.0, 10, 2.2, 0);
            red.release();
            FootprintSelector.Led led = null;
            if (dome != null) {
                // Leg holes barely change when a leg goes in; the dome is what changes, and it
                // stands above the legs, so locate the legs under the dome's corrected base.
                double[] base = lattice.baseOf(dome.column, dome.row, LED_DOME_HEIGHT);
                led = FootprintSelector.led(base[0], base[1], lattice.columns, blocked);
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
            Core.meanStdDev(channels.get(2), mean, deviation);
            double dark = mean.get(0, 0)[0] * DARK_OF_BOARD_BRIGHTNESS;
            mean.release();
            deviation.release();
            for (Mat channel : channels) channel.release();
            Mat plungerMask = new Mat(), blue = new Mat();
            Core.inRange(hsv, new Scalar(0, 0, 0), new Scalar(180, 255, dark), plungerMask);
            Core.inRange(hsv, new Scalar(95, 120, 60), new Scalar(125, 255, 255), blue);
            Blob plunger = roundestBlob(plungerMask, PLUNGER_MIN_AREA, PLUNGER_MAX_AREA,
                    PLUNGER_MAX_ASPECT, PLUNGER_MIN_FILL);
            Blob cap = bestBlob(blue, 8, 40, 1.5, .6);
            plungerMask.release();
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

    /**
     * Largest blob within the size range (in square pitches) that is compact enough.
     * @param minFill blob area over its bounding box area (squares fill it, rings do not)
     */
    private static Blob bestBlob(Mat mask, double minArea, double maxArea, double maxAspect, double minFill) {
        return pickBlob(mask, minArea, maxArea, maxAspect, minFill, false);
    }

    /** Roundest blob instead of the largest: the button's shadow can be larger than its plunger. */
    private static Blob roundestBlob(Mat mask, double minArea, double maxArea, double maxAspect, double minFill) {
        return pickBlob(mask, minArea, maxArea, maxAspect, minFill, true);
    }

    private static Blob pickBlob(Mat mask, double minArea, double maxArea, double maxAspect,
                                 double minFill, boolean preferRound) {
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
            double score = preferRound ? 4 * Math.PI * area / Math.max(1, perimeter * perimeter) : area;
            if (score > bestScore) {
                bestScore = score;
                best = new Blob(rect.center.x / PITCH - MARGIN, 11 + MARGIN - rect.center.y / PITCH,
                        Math.sqrt(area) / PITCH, area);
            }
        }
        return best;
    }

    private static Mat canonical(Bitmap frame, BreadboardLattice lattice) {
        int columns = lattice.columns;
        double[][] corners = {{-MARGIN, 11 + MARGIN}, {columns + MARGIN, 11 + MARGIN},
                {columns + MARGIN, -MARGIN}, {-MARGIN, -MARGIN}};
        Point[] source = new Point[4], target = new Point[4];
        for (int i = 0; i < 4; i++) {
            float[] f = lattice.framePoint(corners[i][0], corners[i][1]);
            source[i] = new Point(f[0] * frame.getWidth(), f[1] * frame.getHeight());
            target[i] = new Point((corners[i][0] + MARGIN) * PITCH, (11 + MARGIN - corners[i][1]) * PITCH);
        }
        Mat rgba = new Mat(), rgb = new Mat(), output = new Mat();
        Utils.bitmapToMat(frame, rgba);
        Imgproc.cvtColor(rgba, rgb, Imgproc.COLOR_RGBA2RGB);
        MatOfPoint2f src = new MatOfPoint2f(source), dst = new MatOfPoint2f(target);
        Mat transform = Imgproc.getPerspectiveTransform(src, dst);
        Imgproc.warpPerspective(rgb, output, transform,
                new Size((columns + 2 * MARGIN) * PITCH, (11 + 2 * MARGIN) * PITCH),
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
