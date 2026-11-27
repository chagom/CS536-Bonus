package com.goeum.bonusglass.partb;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.AttributeSet;
import android.view.View;

import com.goeum.bonusglass.partb.model.BoardTrackingResult;
import com.goeum.bonusglass.partb.model.ResistorDetectionResult;

import java.util.Locale;

import com.goeum.bonusglass.partb.vision.JumperWireDetector;
import com.goeum.bonusglass.partb.vision.PartBodyDetector;
import com.goeum.bonusglass.partb.vision.PowerLeadDetector;

import java.util.List;

/** Debug overlay for the markerless board outline and projected board-local region. */
public final class BoardTrackingOverlayView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final Matrix videoTransform = new Matrix();
    private BoardTrackingResult result;
    private ResistorDetectionResult resistor;

    public BoardTrackingOverlayView(Context context, AttributeSet attributes) {
        super(context, attributes);
        setWillNotDraw(false);
    }

    public void setVideoTransform(Matrix transform) {
        videoTransform.set(transform == null ? new Matrix() : transform);
        invalidate();
    }

    private boolean moving;
    private RailGuides railGuides;

    /** The printed red line and the two rail rows per side, labeled + or -. */
    public static final class RailGuides {
        final float[] lines;   // x0,y0,x1,y1 per line, normalized frame points
        final String[] labels;
        final int[] colors;

        public RailGuides(float[] lines, String[] labels, int[] colors) {
            this.lines = lines;
            this.labels = labels;
            this.colors = colors;
        }
    }

    private String notice;   // a short warning under the status line, or null

    public void setNotice(String text) {
        notice = text;
        invalidate();
    }

    public void setRailGuides(RailGuides guides) {
        railGuides = guides;
        invalidate();
    }

    /** While the head moves, drawn positions lag the video, so they are hidden. */
    public void setMoving(boolean moving) {
        this.moving = moving;
        invalidate();
    }

    public void setTrackingResult(BoardTrackingResult result) {
        this.result = result;
        invalidate();
    }

    public void clearTracking() {
        result = null;
        resistor = null;
        invalidate();
    }

    private PowerLeadDetector.Result power;

    private List<JumperWireDetector.Jumper> jumpers;

    public void setJumpers(
            List<JumperWireDetector.Jumper> jumpers) {
        this.jumpers = jumpers;
        invalidate();
    }

    private PartBodyDetector.Result parts;

    private float[] hint;

    /** The assistant's "look around here" box: four corners in normalized frame coordinates. */
    public void setHint(float[] corners) {
        hint = corners == null || corners.length != 8 ? null : corners.clone();
        postInvalidate();
    }

    public void setParts(PartBodyDetector.Result parts) {
        this.parts = parts;
        invalidate();
    }

    public void setPowerLeads(PowerLeadDetector.Result power) {
        this.power = power;
        invalidate();
    }

    private float[] landmarkPoints;
    private String[] landmarkNames;

    /** Corner holes of the fitted grid (A1, A30, J1, J30), to check the naming. */
    public void setLandmarks(float[] points, String[] names) {
        landmarkPoints = points == null ? null : points.clone();
        landmarkNames = names;
        invalidate();
    }

    public void setResistorDetection(ResistorDetectionResult resistor) {
        this.resistor = resistor;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);

        if (result == null) return;

        int stateColor = result.state == BoardTrackingResult.State.TRACKING
                || result.state == BoardTrackingResult.State.DETECTED
                ? Color.rgb(52, 211, 153)
                : result.state == BoardTrackingResult.State.LOW_CONFIDENCE
                ? Color.rgb(250, 204, 21) : Color.rgb(248, 113, 113);

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.argb(205, 15, 23, 42));
        canvas.drawRoundRect(10f, 10f, Math.min(getWidth() - 10f, 440f), 68f, 10f, 10f, paint);

        paint.setColor(stateColor);
        paint.setTextSize(25f);
        paint.setFakeBoldText(true);
        canvas.drawText(String.format(Locale.US, "%s  %.2f  %d ms",
                result.state, result.confidence, result.processingTimeMs), 24f, 47f, paint);
        paint.setFakeBoldText(false);

        if (notice != null) label(canvas, notice, getWidth() / 2f, 100f, Color.rgb(250, 204, 21));

        if (!result.hasDisplayPose() || moving) return;

        // Amber while the board is covered and its pose is only being carried along.
        drawPolygon(canvas, mapToView(result.outlineOrBoard()),
                result.poseHeld ? Color.rgb(250, 204, 21) : Color.rgb(52, 211, 153), false);

        if (!result.hasReliablePose()) return;

        // Yellow is kept for the assistant's hint box; the fixed search region is not drawn.
        if (hint != null) drawPolygon(canvas, mapToView(hint), Color.rgb(255, 214, 10), true);

        drawRailGuides(canvas);

        if (landmarkPoints != null && landmarkNames != null && result.hasReliablePose()) {
            float[] points = mapToView(landmarkPoints);
            paint.setTextSize(22f);
            paint.setFakeBoldText(true);

            for (int i = 0; i < landmarkNames.length; i++) {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(Color.rgb(96, 165, 250));
                canvas.drawCircle(points[i * 2], points[i * 2 + 1], 5f, paint);
                paint.setColor(Color.WHITE);
                canvas.drawText(landmarkNames[i], points[i * 2] + 7f, points[i * 2 + 1] - 7f,
                        paint);
            }

            paint.setFakeBoldText(false);
        }

        if (jumpers != null && result.hasReliablePose()) {
            for (JumperWireDetector.Jumper j : jumpers) {
                float[] p = mapToView(j.framePoints);
                int color = wireColor(j.color);

                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(5f);
                paint.setColor(Color.WHITE);
                canvas.drawLine(p[0], p[1], p[2], p[3], paint);

                paint.setStrokeWidth(3f);
                paint.setColor(color);
                canvas.drawLine(p[0], p[1], p[2], p[3], paint);

                paint.setStyle(Paint.Style.FILL);
                canvas.drawCircle(p[0], p[1], 7f, paint);
                canvas.drawCircle(p[2], p[3], 7f, paint);
            }
        }

        if (parts != null && result.hasReliablePose()) {
            if (parts.led != null && parts.ledPoint != null) {
                float[] p = mapToView(parts.ledPoint);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(4f);
                paint.setColor(Color.rgb(239, 68, 68));
                canvas.drawCircle(p[0], p[1], 16f, paint);
                label(canvas, "LED", p[0], p[1] - 24f, Color.rgb(239, 68, 68));
            }

            if (parts.button != null) {
                for (float[] point : parts.buttonPoints) {
                    float[] p = mapToView(point);
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setStrokeWidth(4f);
                    paint.setColor(Color.rgb(148, 163, 184));
                    canvas.drawRect(p[0] - 16f, p[1] - 16f, p[0] + 16f, p[1] + 16f, paint);
                    label(canvas, "Button", p[0], p[1] + 40f, Color.rgb(148, 163, 184));
                }
            }
        }

        if (power != null && result.hasReliablePose()) {
            drawLead(canvas, power.positive, Color.rgb(239, 68, 68), "+5V");
            drawLead(canvas, power.ground, Color.rgb(30, 41, 59), "GND");
        }

        if (resistor != null && resistor.detected && resistor.imageEndpoints != null) {
            // A component, not a wire: a wide translucent band with hollow end rings.
            float[] endpoints = mapToView(resistor.imageEndpoints);
            int component = Color.rgb(34, 211, 238);

            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeWidth(20f);
            paint.setColor(Color.argb(110, 34, 211, 238));
            canvas.drawLine(endpoints[0], endpoints[1], endpoints[2], endpoints[3], paint);

            paint.setStrokeCap(Paint.Cap.BUTT);
            paint.setStrokeWidth(4f);
            paint.setColor(component);
            canvas.drawCircle(endpoints[0], endpoints[1], 10f, paint);
            canvas.drawCircle(endpoints[2], endpoints[3], 10f, paint);

            label(canvas, "Resistor",
                    (endpoints[0] + endpoints[2]) / 2, (endpoints[1] + endpoints[3]) / 2 + 34f,
                    component);
        }
    }

    private void drawRailGuides(Canvas canvas) {
        RailGuides guides = railGuides;

        if (guides == null) return;

        float[] lines = guides.lines;
        String[] labels = guides.labels;
        int[] colors = guides.colors;

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(3f);

        for (int i = 0; i < labels.length; i++) {
            float[] p = mapToView(new float[]{lines[i * 4], lines[i * 4 + 1], lines[i * 4 + 2],
                    lines[i * 4 + 3]});
            paint.setColor(colors[i]);
            canvas.drawLine(p[0], p[1], p[2], p[3], paint);

            // + at the right end, - at the left, so the two labels of a side do not overlap.
            if (labels[i].equals("+"))
                label(canvas, labels[i], p[2] + 22f, p[3] + 8f, colors[i], false);
            else if (!labels[i].isEmpty())
                label(canvas, labels[i], p[0] - 22f, p[1] + 8f, colors[i], true);
        }
    }

    private void label(Canvas canvas, String text, float x, float y, int accent) {
        label(canvas, text, x, y, accent, false);
    }

    /** @param accentRight the colored edge on the right, facing what the label sits left of */
    private void label(Canvas canvas, String text, float x, float y, int accent,
                       boolean accentRight) {
        paint.setTextSize(22f);
        paint.setFakeBoldText(true);

        float width = paint.measureText(text);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.argb(210, 15, 23, 42));
        canvas.drawRoundRect(x - width / 2 - 8f, y - 22f, x + width / 2 + 8f, y + 7f, 8f, 8f,
                paint);
        paint.setColor(accent);

        float edge = accentRight ? x + width / 2 + 4f : x - width / 2 - 8f;
        canvas.drawRect(edge, y - 22f, edge + 4f, y + 7f, paint);
        paint.setColor(Color.WHITE);
        canvas.drawText(text, x - width / 2, y, paint);
        paint.setFakeBoldText(false);
    }

    private static int wireColor(String name) {
        switch (name) {
            case "red":
                return Color.rgb(239, 68, 68);
            case "orange":
                return Color.rgb(249, 115, 22);
            case "yellow":
                return Color.rgb(250, 204, 21);
            case "green":
                return Color.rgb(34, 197, 94);
            case "blue":
                return Color.rgb(59, 130, 246);
            case "purple":
                return Color.rgb(168, 85, 247);
            default:
                return Color.WHITE;
        }
    }

    private void drawLead(Canvas canvas,
                          PowerLeadDetector.Lead lead,
                          int color, String label) {
        if (lead == null) return;

        float[] p = mapToView(lead.framePoint);

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.WHITE);
        canvas.drawCircle(p[0], p[1], 13f, paint);
        paint.setColor(color);
        canvas.drawCircle(p[0], p[1], 10f, paint);

        paint.setTextSize(24f);
        paint.setFakeBoldText(true);
        paint.setColor(Color.WHITE);
        canvas.drawText(label + " " + lead.railHole.split(":")[0], p[0] + 15f, p[1] + 8f, paint);
        paint.setFakeBoldText(false);
    }

    private float[] mapToView(float[] normalized) {
        float[] points = normalized.clone();

        for (int i = 0; i < points.length; i += 2) {
            points[i] *= getWidth();
            points[i + 1] *= getHeight();
        }

        videoTransform.mapPoints(points);
        return points;
    }

    private void drawPolygon(Canvas canvas, float[] points, int color, boolean fill) {
        path.reset();
        path.moveTo(points[0], points[1]);

        for (int i = 1; i < 4; i++) path.lineTo(points[i * 2], points[i * 2 + 1]);

        path.close();

        if (fill) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.argb(55, Color.red(color), Color.green(color), Color.blue(color)));
            canvas.drawPath(path, paint);
        }

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(fill ? 7f : 4f);
        paint.setColor(color);
        canvas.drawPath(path, paint);
    }
}
