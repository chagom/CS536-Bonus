package com.goeum.glass_sender;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;
import android.os.SystemClock;

/** Lightweight binocular-safe 2D agent; no animation loop or 3D rendering. */
public final class AgentAvatarView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int level;
    private String message = "Ready";
    private long stateStartedMs;
    private String micNote;   // shown under the message
    private final Confetti confetti = new Confetti();

    public void setMicNote(String note) {
        micNote = note;
        invalidate();
    }

    public AgentAvatarView(Context context) {super(context);}

    public AgentAvatarView(Context context, AttributeSet attrs) {super(context, attrs);}

    public void showAgent(int level, String message) {
        if (level >= 4 && this.level != 4) confetti.burst(SystemClock.elapsedRealtime());

        this.level = Math.max(0, Math.min(4, level));
        this.message = message == null || message.trim().isEmpty() ? "Ready" : message.trim();
        stateStartedMs = SystemClock.elapsedRealtime();
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);

        float w = getWidth(), h = getHeight();

        // Behind B·BOT and its card, so the message stays readable.
        if (confetti.draw(canvas, paint, w, h, SystemClock.elapsedRealtime()))
            postInvalidateOnAnimation();

        long elapsed = SystemClock.elapsedRealtime() - stateStartedMs;
        float pulse = level == 1 || level == 2
                ? (float) Math.sin(elapsed / 170.0) : 0f;
        float radius = Math.max(27f, Math.min(w, h) * (.078f + pulse * .003f));
        float cx = w * .15f, cy = h * .22f + pulse * 2.5f;

        int accent = level == 3 ? Color.rgb(248, 113, 113)
                : level == 4 ? Color.rgb(52, 211, 153)
                : level == 1 ? Color.rgb(250, 204, 21)
                : level == 2 ? Color.rgb(167, 139, 250)
                : Color.rgb(56, 189, 248);

        // Dark glass-safe message card.
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.argb(225, 15, 23, 42));

        RectF bubble = new RectF(cx + radius * .78f, cy - radius * .92f,
                Math.min(w * .95f, cx + radius * 5.8f), cy + radius * 1.02f);
        canvas.drawRoundRect(bubble, 18f, 18f, paint);

        // Antenna with an LED tip.
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(3f, radius * .08f));
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setColor(Color.rgb(203, 213, 225));
        canvas.drawLine(cx, cy - radius * .92f, cx + radius * .18f,
                cy - radius * 1.28f, paint);

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(accent);
        canvas.drawCircle(cx + radius * .20f, cy - radius * 1.34f,
                radius * (.13f + Math.abs(pulse) * .03f), paint);

        // Breadboard-pin ears.
        paint.setColor(Color.rgb(148, 163, 184));
        RectF leftPin = new RectF(cx - radius * 1.18f, cy - radius * .38f,
                cx - radius * .91f, cy + radius * .42f);
        RectF rightPin = new RectF(cx + radius * .91f, cy - radius * .38f,
                cx + radius * 1.18f, cy + radius * .42f);

        canvas.drawRoundRect(leftPin, 5f, 5f, paint);
        canvas.drawRoundRect(rightPin, 5f, 5f, paint);

        // Rounded robot shell with a contrasting inner face.
        paint.setColor(accent);
        RectF shell = new RectF(cx - radius, cy - radius, cx + radius, cy + radius);
        canvas.drawRoundRect(shell, radius * .38f, radius * .38f, paint);
        paint.setColor(Color.rgb(226, 232, 240));

        RectF face = new RectF(cx - radius * .76f, cy - radius * .65f,
                cx + radius * .76f, cy + radius * .62f);
        canvas.drawRoundRect(face, radius * .26f, radius * .26f, paint);

        // Tiny circuit traces make the mascot specific to the project.
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(2f, radius * .045f));
        paint.setColor(Color.argb(160, Color.red(accent), Color.green(accent), Color.blue(accent)));
        canvas.drawLine(cx - radius * .72f, cy + radius * .39f,
                cx - radius * .46f, cy + radius * .39f, paint);
        canvas.drawLine(cx - radius * .46f, cy + radius * .39f,
                cx - radius * .46f, cy + radius * .55f, paint);
        canvas.drawCircle(cx - radius * .42f, cy + radius * .55f, radius * .035f, paint);

        canvas.drawLine(cx + radius * .72f, cy + radius * .39f,
                cx + radius * .46f, cy + radius * .39f, paint);
        canvas.drawLine(cx + radius * .46f, cy + radius * .39f,
                cx + radius * .46f, cy + radius * .55f, paint);

        drawExpression(canvas, cx, cy, radius, accent, pulse);

        // Agent name and compact message.
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(accent);
        paint.setTextSize(Math.max(11f, Math.min(15f, h * .026f)));
        paint.setFakeBoldText(true);
        canvas.drawText("B·BOT", bubble.left + 14f, bubble.top + 20f, paint);

        paint.setColor(Color.WHITE);
        paint.setTextSize(Math.max(15f, Math.min(22f, h * .039f)));
        drawFittedText(canvas, message, bubble.left + 14f, bubble.centerY() + 17f,
                bubble.width() - 28f);

        String note = micNote;

        if (note != null) {
            float y = bubble.bottom + Math.max(20f, h * .045f);
            boolean open = note.startsWith("Listening");

            paint.setColor(open ? Color.rgb(248, 113, 113) : Color.rgb(148, 163, 184));
            float dot = Math.max(5f, h * .011f);

            if (open)
                canvas.drawCircle(bubble.left + 14f + dot, y - dot,
                        dot * (1f + Math.abs(pulse) * .3f), paint);

            paint.setTextSize(Math.max(13f, Math.min(19f, h * .033f)));
            canvas.drawText(note, bubble.left + 14f + (open ? dot * 3f : 0f), y, paint);

            if (open) postInvalidateDelayed(90L);
        }

        paint.setFakeBoldText(false);

        if (level == 1 || level == 2) postInvalidateDelayed(90L);
    }

    private void drawExpression(Canvas canvas, float cx, float cy, float radius,
                                int accent, float pulse) {
        paint.setColor(Color.rgb(30, 41, 59));
        paint.setStrokeWidth(Math.max(3f, radius * .075f));
        paint.setStrokeCap(Paint.Cap.ROUND);

        float eyeY = cy - radius * .18f;

        if (level == 3) {
            // Warning eyebrows and narrow eyes.
            paint.setStyle(Paint.Style.STROKE);
            canvas.drawLine(cx - radius * .48f, eyeY - radius * .20f,
                    cx - radius * .17f, eyeY - radius * .08f, paint);
            canvas.drawLine(cx + radius * .17f, eyeY - radius * .08f,
                    cx + radius * .48f, eyeY - radius * .20f, paint);
            canvas.drawLine(cx - radius * .43f, eyeY, cx - radius * .19f, eyeY, paint);
            canvas.drawLine(cx + radius * .19f, eyeY, cx + radius * .43f, eyeY, paint);
        } else if (level == 4) {
            // Happy arc eyes.
            paint.setStyle(Paint.Style.STROKE);
            canvas.drawArc(new RectF(cx - radius * .48f, eyeY - radius * .08f,
                    cx - radius * .15f, eyeY + radius * .18f), 195f, 150f, false, paint);
            canvas.drawArc(new RectF(cx + radius * .15f, eyeY - radius * .08f,
                    cx + radius * .48f, eyeY + radius * .18f), 195f, 150f, false, paint);
        } else {
            // Thinking looks sideways; speaking blinks subtly.
            float look = level == 1 ? radius * .07f : 0f;
            float eyeRadius = level == 2 && pulse < -.75f ? radius * .035f : radius * .105f;

            paint.setStyle(Paint.Style.FILL);
            canvas.drawCircle(cx - radius * .31f + look, eyeY, eyeRadius, paint);
            canvas.drawCircle(cx + radius * .31f + look, eyeY, eyeRadius, paint);
        }

        paint.setStyle(Paint.Style.STROKE);

        if (level == 2 && pulse > 0) {
            paint.setStyle(Paint.Style.FILL);
            canvas.drawOval(new RectF(cx - radius * .15f, cy + radius * .10f,
                    cx + radius * .15f, cy + radius * .39f), paint);
        } else if (level == 3) {
            canvas.drawArc(new RectF(cx - radius * .28f, cy + radius * .18f,
                    cx + radius * .28f, cy + radius * .50f), 190f, 160f, false, paint);
        } else {
            canvas.drawArc(new RectF(cx - radius * .30f, cy + radius * .02f,
                    cx + radius * .30f, cy + radius * .40f), 12f, 156f, false, paint);
        }
    }

    private void drawFittedText(Canvas canvas, String text, float x, float y, float maxWidth) {
        String value = text;

        while (value.length() > 8 && paint.measureText(value) > maxWidth) {
            value = value.substring(0, value.length() - 2);
        }

        if (!value.equals(text)) value += "…";

        canvas.drawText(value, x, y, paint);
    }
}
