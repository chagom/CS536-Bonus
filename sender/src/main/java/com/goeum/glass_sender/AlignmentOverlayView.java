package com.goeum.glass_sender;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

/**
 * Draws in display coordinates of one eye (0..1 across the eye's half of the screen):
 * a calibration cross and the tracked board outline. Black is transparent on the
 * see-through display, so only the strokes are visible over the real board.
 */
public final class AlignmentOverlayView extends View {
    private final Paint crossPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint boardPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private float[] cross;
    private float[] board;

    public AlignmentOverlayView(Context context) {
        super(context);
        crossPaint.setColor(Color.rgb(255, 214, 10));
        crossPaint.setStyle(Paint.Style.STROKE);
        crossPaint.setStrokeWidth(4f);
        boardPaint.setColor(Color.rgb(48, 230, 140));
        boardPaint.setStyle(Paint.Style.STROKE);
        boardPaint.setStrokeWidth(5f);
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

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth(), h = getHeight();
        if (board != null) {
            path.reset();
            path.moveTo(board[0] * w, board[1] * h);
            for (int i = 1; i < 4; i++) path.lineTo(board[i * 2] * w, board[i * 2 + 1] * h);
            path.close();
            canvas.drawPath(path, boardPaint);
        }
        if (cross != null) {
            float x = cross[0] * w, y = cross[1] * h, arm = Math.min(w, h) * .06f;
            canvas.drawLine(x - arm, y, x + arm, y, crossPaint);
            canvas.drawLine(x, y - arm, x, y + arm, crossPaint);
            canvas.drawCircle(x, y, arm * .45f, crossPaint);
        }
    }
}
