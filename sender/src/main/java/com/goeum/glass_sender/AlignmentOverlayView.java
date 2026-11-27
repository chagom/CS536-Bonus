package com.goeum.glass_sender;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

/** Calibration cross and board outline in one eye's display coordinates (0..1). */
public final class AlignmentOverlayView extends View {
    private final Paint crossPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint boardPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hintFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint partsPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();

    private float[] cross;
    private float[] board;
    private float[] hint;
    private String[] parts;

    public AlignmentOverlayView(Context context) {
        super(context);

        crossPaint.setColor(Color.rgb(255, 214, 10));
        crossPaint.setStyle(Paint.Style.STROKE);
        crossPaint.setStrokeWidth(4f);

        boardPaint.setColor(Color.rgb(48, 230, 140));
        boardPaint.setStyle(Paint.Style.STROKE);
        boardPaint.setStrokeWidth(5f);

        hintPaint.setColor(Color.rgb(255, 214, 10));
        hintPaint.setStyle(Paint.Style.STROKE);
        hintPaint.setStrokeWidth(12f);

        // A see-through display shows dark as clear, so the fill only tints the spot.
        hintFill.setColor(Color.argb(70, 255, 214, 10));
        hintFill.setStyle(Paint.Style.FILL);

        partsPaint.setColor(Color.WHITE);
        partsPaint.setTextAlign(Paint.Align.RIGHT);
    }

    /** Detected parts for the top right corner, one per line, or null to hide. */
    public void setParts(String[] lines) {
        parts = lines;
        invalidate();
    }

    /** The assistant's "look around here" box, four corners like the board, or null to hide. */
    public void setHint(float[] corners) {
        hint = corners == null || corners.length != 8 ? null : corners.clone();
        invalidate();
    }

    /** Shows a cross at (x, y), or hides it when null. */
    public void setCross(float[] point) {
        cross = point == null ? null : point.clone();
        invalidate();
    }

    /** Four corners as x0,y0..x3,y3, or null to hide. */
    public void setBoard(float[] corners) {
        board = corners == null || corners.length != 8 ? null : corners.clone();
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth(), h = getHeight();

        if (board != null) {
            path.reset();
            path.moveTo(board[0] * w, board[1] * h);

            for (int i = 1; i < 4; i++) path.lineTo(board[i * 2] * w, board[i * 2 + 1] * h);

            path.close();
            canvas.drawPath(path, boardPaint);
        }

        if (hint != null) {
            path.reset();
            path.moveTo(hint[0] * w, hint[1] * h);

            for (int i = 1; i < 4; i++) path.lineTo(hint[i * 2] * w, hint[i * 2 + 1] * h);

            path.close();
            canvas.drawPath(path, hintFill);
            canvas.drawPath(path, hintPaint);
        }

        if (parts != null) {
            float size = h * .05f;
            partsPaint.setTextSize(size);

            for (int i = 0; i < parts.length; i++) {
                canvas.drawText(parts[i], w * .97f, h * .06f + size * 1.2f * (i + 0.8f),
                        partsPaint);
            }
        }

        if (cross != null) {
            float x = cross[0] * w, y = cross[1] * h, arm = Math.min(w, h) * .06f;
            canvas.drawLine(x - arm, y, x + arm, y, crossPaint);
            canvas.drawLine(x, y - arm, x, y + arm, crossPaint);
            canvas.drawCircle(x, y, arm * .45f, crossPaint);
        }
    }
}
