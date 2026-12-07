package com.goeum.glass_sender;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;

import java.util.Random;

/** A short confetti burst; a fixed seed draws the same burst in both eyes. */
final class Confetti {
    private static final int COUNT = 70;
    private static final long LIFE_MS = 2600, FADE_MS = 700;
    // Air drag lets the pieces pop out fast, then drift down slowly, staying in view.
    private static final float GRAVITY = .6f, DRAG = 2.5f;   // view heights, seconds
    private static final int[] COLORS = {Color.rgb(250, 204, 21), Color.rgb(52, 211, 153),
            Color.rgb(244, 114, 182), Color.rgb(56, 189, 248), Color.rgb(251, 146, 60),
            Color.rgb(167, 139, 250)};

    private final float[] vx = new float[COUNT], vy = new float[COUNT];
    private final float[] spin = new float[COUNT], size = new float[COUNT];
    private long startMs = -1;

    void burst(long nowMs) {
        Random random = new Random(7);

        for (int i = 0; i < COUNT; i++) {
            double angle = -Math.PI / 2 + (random.nextFloat() - .5f) * Math.PI * 1.1;
            float speed = .5f + random.nextFloat() * .8f;   // view heights per second
            vx[i] = (float) Math.cos(angle) * speed;
            vy[i] = (float) Math.sin(angle) * speed;
            spin[i] = (random.nextFloat() - .5f) * 720f;
            size[i] = .6f + random.nextFloat() * .8f;
        }

        startMs = nowMs;
    }

    /** Draws the burst; true while it still needs frames. */
    boolean draw(Canvas canvas, Paint paint, float w, float h, long nowMs) {
        if (startMs < 0) return false;

        long age = nowMs - startMs;

        if (age > LIFE_MS) {
            startMs = -1;
            return false;
        }

        float t = age / 1000f, piece = h * .018f;
        float slow = (1 - (float) Math.exp(-DRAG * t)) / DRAG, fall = GRAVITY / DRAG;
        int alpha = (int) (255 * Math.min(1f, (LIFE_MS - age) / (float) FADE_MS));
        paint.setStyle(Paint.Style.FILL);

        for (int i = 0; i < COUNT; i++) {
            float x = w * .5f + h * (vx[i] * slow + .01f * (float) Math.sin(t * 6 + i));
            float y = h * .45f + h * (fall * t + (vy[i] - fall) * slow);
            float s = piece * size[i];

            paint.setColor(COLORS[i % COLORS.length]);
            paint.setAlpha(alpha);
            canvas.save();
            canvas.rotate(spin[i] * t, x, y);
            canvas.drawRect(x - s, y - s * .5f, x + s, y + s * .5f, paint);
            canvas.restore();
        }

        return true;
    }
}
