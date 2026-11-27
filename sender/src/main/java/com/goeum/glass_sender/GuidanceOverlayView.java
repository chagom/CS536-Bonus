package com.goeum.glass_sender;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

public class GuidanceOverlayView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path arrow = new Path();
    private int level = 2;
    private String message = "Demo guidance";
    private float[] normalizedTarget = {.34f, .36f, .32f, .25f};

    public GuidanceOverlayView(Context context, AttributeSet attrs) {
        super(context, attrs);
        setLayerType(View.LAYER_TYPE_SOFTWARE, null);
    }

    public void setGuidanceLevel(int level) {
        this.level = Math.max(0, Math.min(4, level));
        invalidate();
    }

    public void showGuidance(int level, String message, float[] normalizedTarget) {
        this.level = Math.max(0, Math.min(4, level));
        this.message = message == null ? "" : message;

        if (normalizedTarget != null && normalizedTarget.length == 4)
            this.normalizedTarget = normalizedTarget.clone();

        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);

        if (level == 0) return;

        float w = getWidth(), h = getHeight();
        RectF target = new RectF(w * normalizedTarget[0], h * normalizedTarget[1],
                w * (normalizedTarget[0] + normalizedTarget[2]),
                h * (normalizedTarget[1] + normalizedTarget[3]));

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.argb(46, 255, 59, 48));
        canvas.drawRoundRect(target, 18f, 18f, paint);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(7f);
        paint.setColor(Color.rgb(255, 82, 72));
        canvas.drawRoundRect(target, 18f, 18f, paint);
        label(canvas, level >= 3 ? "TARGET COMPONENT" : "CHECK THIS BREADBOARD AREA", target.left,
                target.top - 18f,
                Color.rgb(255, 82, 72), 28f);

        if (level >= 3) {
            RectF card = new RectF(w * .06f, h * .22f, w * .30f, h * .38f);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.argb(220, 16, 24, 40));
            canvas.drawRoundRect(card, 16f, 16f, paint);

            resistor(canvas, card.centerX(), card.top + card.height() * .38f, card.width() * .64f);
            label(canvas, "220 OHM RESISTOR", card.left + 12f, card.bottom - 16f, Color.WHITE, 22f);
            drawArrow(canvas, card.right + 8f, card.centerY(), target.left - 10f,
                    target.centerY(), Color.rgb(255, 214, 10));
        }

        if (level >= 4) {
            float startX = target.left + target.width() * .22f;
            float endX = target.right - target.width() * .18f;
            float lineY = target.centerY();

            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(9f);
            paint.setColor(Color.rgb(52, 211, 153));
            canvas.drawLine(startX, lineY, endX, lineY, paint);

            paint.setStyle(Paint.Style.FILL);
            canvas.drawCircle(startX, lineY, 14f, paint);
            canvas.drawCircle(endX, lineY, 14f, paint);

            RectF panel = new RectF(w * .08f, h * .69f, w * .92f, h * .82f);
            paint.setColor(Color.argb(225, 16, 24, 40));
            canvas.drawRoundRect(panel, 18f, 18f, paint);
            label(canvas, message,
                    panel.left + 18f, panel.centerY() + 9f, Color.WHITE, 25f);
        }
    }

    private void label(Canvas canvas, String text, float x, float y, int color, float size) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
        paint.setTextSize(size);
        paint.setFakeBoldText(true);
        canvas.drawText(text, x, y, paint);
        paint.setFakeBoldText(false);
    }

    private void resistor(Canvas canvas, float x, float y, float width) {
        paint.setStrokeWidth(6f);
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(Color.rgb(229, 231, 235));
        canvas.drawLine(x - width / 2f, y, x - width * .28f, y, paint);
        canvas.drawLine(x + width * .28f, y, x + width / 2f, y, paint);

        RectF body = new RectF(x - width * .28f, y - 17f, x + width * .28f, y + 17f);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.rgb(220, 183, 118));
        canvas.drawRoundRect(body, 8f, 8f, paint);

        paint.setColor(Color.rgb(95, 61, 196));
        canvas.drawRect(x - 14f, body.top, x - 6f, body.bottom, paint);
        paint.setColor(Color.rgb(239, 68, 68));
        canvas.drawRect(x + 6f, body.top, x + 14f, body.bottom, paint);
    }

    private void drawArrow(Canvas canvas, float x1, float y1, float x2, float y2, int color) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(7f);
        paint.setColor(color);
        canvas.drawLine(x1, y1, x2, y2, paint);

        float angle = (float) Math.atan2(y2 - y1, x2 - x1), head = 24f;
        arrow.reset();
        arrow.moveTo(x2, y2);
        arrow.lineTo(x2 - head * (float) Math.cos(angle - .55f),
                y2 - head * (float) Math.sin(angle - .55f));
        arrow.moveTo(x2, y2);
        arrow.lineTo(x2 - head * (float) Math.cos(angle + .55f),
                y2 - head * (float) Math.sin(angle + .55f));

        canvas.drawPath(arrow, paint);
    }
}
