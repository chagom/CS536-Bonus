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
import org.opencv.core.Range;
import org.opencv.core.RotatedRect;
import org.opencv.core.Scalar;
import org.opencv.core.Size;
import org.opencv.imgproc.Imgproc;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** LED domes and push buttons, whose legs hide under the body. */
public final class PartBodyDetector {
    public static final class Result {
        public final FootprintSelector.Led led;

        /** The first of {@link #buttons}, for circuits with one button. */
        public final FootprintSelector.Button button;

        /** Every confirmed button, ordered by column. */
        public final List<FootprintSelector.Button> buttons;
        public final float[] ledPoint;   // body center, normalized frame coords
        public final List<float[]> buttonPoints;   // one per button body
        public final String detail;

        Result(FootprintSelector.Led led, List<FootprintSelector.Button> buttons, float[] ledPoint,
               List<float[]> buttonPoints, String detail) {
            this.led = led;
            this.buttons = buttons == null ? new ArrayList<>() : buttons;
            this.button = this.buttons.isEmpty() ? null : this.buttons.get(0);
            this.ledPoint = ledPoint;
            this.buttonPoints = buttonPoints;
            this.detail = detail;
        }
    }

    private static final int PITCH = 16;
    private static final double MARGIN = 1.5;
    private static final double ROW_MARGIN = 5.5;   // LEDs often lean past row A or J

    private static final int WIRE_REMOVING_KERNEL = 13;   // pixels, wider than a wire
    private static final int CONFIRM = 3, WINDOW = 6;

    // Heights in pitches (measured): an LED dome (its legs bend) and a 6 mm button top.
    private static final double LED_DOME_HEIGHT = .8, BUTTON_TOP_HEIGHT = .7;
    private static final double BUTTON_BODY_SIDE = 2.5;   // the light body blends into the board

    // The plunger is .4-1 square pitch; roundness tells it from shadows and finger gaps.
    private static final double PLUNGER_MIN_AREA = .4;
    private static final double PLUNGER_MAX_AREA = 2.6;
    private static final double PLUNGER_MAX_ASPECT = 1.9;
    private static final double PLUNGER_MIN_FILL = .6, PLUNGER_MIN_ROUNDNESS = .7;
    // Blur lightens the plunger and its shadow can merge with it: try several darkness levels.
    private static final double[] DARK_OF_BOARD_BRIGHTNESS = {.7, .6, .5};
    private static final double PLUNGER_EDGE_COLUMNS = 1.2;   // the body spans three columns

    // A 12 mm button's square cap, in square pitches.
    private static final double CAP_MIN_AREA = 8;
    private static final double CAP_MAX_AREA = 40;
    private static final double CAP_MAX_ASPECT = 1.5;
    private static final double CAP_MIN_FILL = .6;

    private static final int MAX_BUTTONS = 2;

    private final Voter<FootprintSelector.Led> leds = new Voter<>();
    private final Voter<List<FootprintSelector.Button>> buttons = new Voter<>();
    private boolean findLed = true;
    private float[] ledPoint;
    private List<float[]> buttonPoints = new ArrayList<>();

    /** Off for circuits without an LED, so nothing red is taken for one. */
    public synchronized void setLedExpected(boolean expected) {
        findLed = expected;

        if (!expected) leds.reset();
    }

    public synchronized boolean ledExpected() {
        return findLed;
    }

    public synchronized void reset() {
        leds.reset();
        buttons.reset();
    }

    /** @param blocked holes taken by other parts */
    public synchronized Result detect(Bitmap frame, BreadboardLattice lattice,
                                      Set<String> blocked) {
        if (lattice == null)
            return new Result(leds.update(null, null), buttons.update(null, null),
                    null, new ArrayList<>(), "hole grid not fitted");

        Mat canonical = canonical(frame, lattice), hsv = new Mat();
        StringBuilder detail = new StringBuilder();

        try {
            Imgproc.cvtColor(canonical, hsv, Imgproc.COLOR_RGB2HSV);
            FootprintSelector.Led led = findLed ? placeLed(hsv, lattice, blocked, detail) : null;

            if (!findLed) detail.append("no red dome");

            List<FootprintSelector.Button> found = placeButtons(hsv, lattice, blocked, detail);
            StringBuilder key = new StringBuilder();

            for (FootprintSelector.Button b : found) {
                if (key.length() > 0) key.append(';');

                key.append(String.join("", b.sideA)).append('|').append(String.join("", b.sideB));
            }

            return new Result(leds.update(led, led == null ? null : led.holeA + "-" + led.holeB),
                    buttons.update(found.isEmpty() ? null : found,
                            found.isEmpty() ? null : key.toString()),
                    ledPoint, buttonPoints, detail.toString());
        } finally {
            canonical.release();
            hsv.release();
        }
    }

    /** The red dome, with its legs placed under the dome's height-corrected base. */
    private FootprintSelector.Led placeLed(Mat hsv, BreadboardLattice lattice, Set<String> blocked,
                                           StringBuilder detail) {
        Mat red = redMask(hsv);
        Imgproc.morphologyEx(red, red, Imgproc.MORPH_OPEN, Imgproc.getStructuringElement(
                Imgproc.MORPH_ELLIPSE, new Size(WIRE_REMOVING_KERNEL, WIRE_REMOVING_KERNEL)));
        Blob dome = bestBlob(red, 1.0, 10, 2.2, 0);
        red.release();

        if (dome == null) {
            detail.append("no red dome");
            return null;
        }

        double[] base = lattice.baseOf(dome.column, dome.row, LED_DOME_HEIGHT);
        double legRow = Math.max(0,
                Math.min(11, base[1]));   // a leaning dome can pass the outer row

        detail.append(String.format(Locale.US, "red dome at %.1f/%.1f (base %.1f/%.1f)",
                dome.column, dome.row, base[0], base[1]));
        ledPoint = lattice.framePoint(dome.column, dome.row);
        return FootprintSelector.led(base[0], legRow, lattice.columns, blocked);
    }

    /** Large buttons by their colored caps (the two largest), else a small one by its plunger. */
    private List<FootprintSelector.Button> placeButtons(Mat hsv, BreadboardLattice lattice,
                                                        Set<String> blocked, StringBuilder detail) {
        List<Blob> bodies = new ArrayList<>();
        List<String> kinds = new ArrayList<>();

        findCaps(hsv, bodies, kinds);

        if (bodies.isEmpty()) {
            Blob plunger = findPlunger(hsv, boardBrightness(hsv), lattice.columns);

            if (plunger != null) {
                bodies.add(plunger);
                kinds.add("plunger");
            }
        }

        List<FootprintSelector.Button> found = new ArrayList<>();
        List<Double> foundColumns = new ArrayList<>();
        List<float[]> points = new ArrayList<>();
        Set<String> taken = new HashSet<>(
                blocked == null ? Collections.<String>emptySet() : blocked);

        for (int i = 0; i < bodies.size(); i++) {
            Blob body = bodies.get(i);
            double[] base = lattice.baseOf(body.column, body.row, BUTTON_TOP_HEIGHT);
            double side = kinds.get(i).equals("plunger") ? BUTTON_BODY_SIDE : body.side;
            FootprintSelector.Button button =
                    FootprintSelector.button(base[0], base[1], side, lattice.columns, taken);

            detail.append(
                    String.format(Locale.US, ", %s %.1f pitches at %.1f/%.1f (base %.1f/%.1f)",
                            kinds.get(i), body.side, body.column, body.row, base[0], base[1]));

            if (button == null) continue;

            Collections.addAll(taken, button.sideA);
            Collections.addAll(taken, button.sideB);

            int at = 0;   // keep ordered by column

            while (at < foundColumns.size() && foundColumns.get(at) < base[0]) at++;

            found.add(at, button);
            foundColumns.add(at, base[0]);
            points.add(lattice.framePoint(body.column, body.row));
        }

        if (!points.isEmpty()) buttonPoints = points;

        if (bodies.isEmpty()) detail.append(", no button body");

        return found;
    }

    /** Adds the largest blue or red square caps, at most MAX_BUTTONS, largest first. */
    private static void findCaps(Mat hsv, List<Blob> bodies, List<String> kinds) {
        List<Blob> caps = new ArrayList<>();
        List<String> colors = new ArrayList<>();
        Mat blue = new Mat();

        Core.inRange(hsv, new Scalar(95, 120, 60), new Scalar(125, 255, 255), blue);
        Mat red = redMask(hsv);

        for (Mat mask : new Mat[]{blue, red}) {
            keepBoardRows(mask);

            for (Blob b : allBlobs(mask, CAP_MIN_AREA, CAP_MAX_AREA, CAP_MAX_ASPECT,
                    CAP_MIN_FILL)) {
                caps.add(b);
                colors.add(mask == blue ? "blue" : "red");
            }

            mask.release();
        }

        List<Integer> order = new ArrayList<>();

        for (int i = 0; i < caps.size(); i++) order.add(i);

        order.sort((x, y) -> Double.compare(caps.get(y).area, caps.get(x).area));

        for (int i = 0; i < Math.min(MAX_BUTTONS, order.size()); i++) {
            bodies.add(caps.get(order.get(i)));
            kinds.add(colors.get(order.get(i)) + " cap");
        }
    }

    private static Mat redMask(Mat hsv) {
        Mat red = new Mat(), upper = new Mat();
        Core.inRange(hsv, new Scalar(0, 100, 60), new Scalar(9, 255, 255), red);
        Core.inRange(hsv, new Scalar(170, 100, 60), new Scalar(180, 255, 255), upper);
        Core.bitwise_or(red, upper, red);
        upper.release();

        return red;
    }

    /** Mean brightness over the terminal rows. */
    private static double boardBrightness(Mat hsv) {
        List<Mat> channels = new ArrayList<>();
        Core.split(hsv, channels);
        MatOfDouble mean = new MatOfDouble(), deviation = new MatOfDouble();
        Mat boardValues = channels.get(2).rowRange(boardRows(hsv));

        Core.meanStdDev(boardValues, mean, deviation);
        double brightness = mean.get(0, 0)[0];
        boardValues.release();
        mean.release();
        deviation.release();

        for (Mat channel : channels) channel.release();

        return brightness;
    }

    /** Image rows of the terminal area, without the extra reach used for the LED. */
    private static Range boardRows(Mat image) {
        int extra = (int) ((ROW_MARGIN - MARGIN) * PITCH);
        return new Range(extra, image.rows() - extra);
    }

    private static void keepBoardRows(Mat mask) {
        Range rows = boardRows(mask);
        Imgproc.rectangle(mask, new Point(0, 0), new Point(mask.cols(), rows.start), new Scalar(0),
                -1);
        Imgproc.rectangle(mask, new Point(0, rows.end),
                new Point(mask.cols(), mask.rows()), new Scalar(0), -1);
    }

    private static Blob findPlunger(Mat hsv, double boardBrightness, int columns) {
        Mat mask = new Mat();

        try {
            for (double share : DARK_OF_BOARD_BRIGHTNESS) {
                Core.inRange(hsv, new Scalar(0, 0, 0),
                        new Scalar(180, 255, boardBrightness * share), mask);
                int left = (int) ((PLUNGER_EDGE_COLUMNS + MARGIN) * PITCH);
                int right = (int) ((columns - PLUNGER_EDGE_COLUMNS + 1 + MARGIN) * PITCH);

                Imgproc.rectangle(mask, new Point(0, 0), new Point(left, mask.rows()),
                        new Scalar(0), -1);
                Imgproc.rectangle(mask, new Point(right, 0),
                        new Point(mask.cols(), mask.rows()), new Scalar(0), -1);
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
     * Largest compact blob in the size range.
     * @param minFill area over bounding box
     */
    private static Blob bestBlob(Mat mask, double minArea, double maxArea, double maxAspect,
                                 double minFill) {
        return collectBlobs(mask, minArea, maxArea, maxAspect, minFill, 0, new ArrayList<>());
    }

    /** Roundest instead of largest: a button's shadow can outgrow its plunger. */
    private static Blob roundestBlob(Mat mask, double minArea, double maxArea, double maxAspect,
                                     double minFill) {
        return collectBlobs(mask, minArea, maxArea, maxAspect, minFill,
                PLUNGER_MIN_ROUNDNESS, new ArrayList<>());
    }

    /** Every compact blob within the size range. */
    private static List<Blob> allBlobs(Mat mask, double minArea, double maxArea, double maxAspect,
                                       double minFill) {
        List<Blob> all = new ArrayList<>();
        collectBlobs(mask, minArea, maxArea, maxAspect, minFill, 0, all);
        return all;
    }

    private static Blob collectBlobs(Mat mask, double minArea, double maxArea, double maxAspect,
                                     double minFill, double minRoundness, List<Blob> all) {
        Imgproc.morphologyEx(mask, mask, Imgproc.MORPH_OPEN,
                Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, new Size(5, 5)));
        List<MatOfPoint> contours = new ArrayList<>();
        Mat hierarchy = new Mat();

        Imgproc.findContours(mask, contours, hierarchy, Imgproc.RETR_EXTERNAL,
                Imgproc.CHAIN_APPROX_SIMPLE);
        hierarchy.release();

        Blob best = null;
        double bestScore = -1;

        for (MatOfPoint contour : contours) {
            double area = Imgproc.contourArea(contour);
            double squarePitches = area / (PITCH * PITCH);

            if (squarePitches < minArea || squarePitches > maxArea) {
                contour.release();
                continue;
            }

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

            double score = minRoundness > 0 ? roundness : area;
            Blob blob = new Blob(rect.center.x / PITCH - MARGIN,
                    11 + ROW_MARGIN - rect.center.y / PITCH,
                    Math.sqrt(area) / PITCH, area);

            all.add(blob);

            if (score > bestScore) {
                bestScore = score;
                best = blob;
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

        Mat rgba = new Mat(), rgb = new Mat(), output = new Mat();
        Utils.bitmapToMat(frame, rgba);
        Imgproc.cvtColor(rgba, rgb, Imgproc.COLOR_RGBA2RGB);

        MatOfPoint2f src = new MatOfPoint2f(source), dst = new MatOfPoint2f(target);
        Mat transform = Imgproc.getPerspectiveTransform(src, dst);

        Imgproc.warpPerspective(rgb, output, transform,
                new Size((columns + 2 * MARGIN) * PITCH, (11 + 2 * ROW_MARGIN) * PITCH),
                Imgproc.INTER_LINEAR, Core.BORDER_CONSTANT, new Scalar(255, 255, 255));

        rgba.release();
        rgb.release();
        src.release();
        dst.release();
        transform.release();

        return output;
    }

    private static final class Blob {
        final double column, row, side, area;

        Blob(double column, double row, double side, double area) {
            this.column = column;
            this.row = row;
            this.side = side;
            this.area = area;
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
                if (confirmed != null && ++misses >= 4) {
                    confirmed = null;
                    confirmedKey = null;
                    misses = 0;
                }

                return confirmed;
            }

            misses = 0;

            if (key.equals(confirmedKey)) {
                confirmed = value;
                return confirmed;
            }

            int votes = 0;

            for (String k : recent) if (k.equals(key)) votes++;

            if (votes >= CONFIRM) {
                confirmed = value;
                confirmedKey = key;
            }

            return confirmed;
        }
    }
}
