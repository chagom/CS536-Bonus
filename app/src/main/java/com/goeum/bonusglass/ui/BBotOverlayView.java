package com.goeum.bonusglass.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.view.View;

/** B·BOT and its speech card on the phone video, kept off the board. */
public final class BBotOverlayView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix videoTransform = new Matrix();
    private final float dp;

    private int level;
    private String message = "";
    private long stateStartedMs;
    private float[] target;            // hint box corners, normalized frame coordinates
    private float[] board;             // board outline corners, same space
    private float x = -1f, y = -1f;    // current robot center in view pixels
    private final Confetti confetti = new Confetti();

    public BBotOverlayView(Context context, AttributeSet attrs) {
        super(context, attrs);
        dp = context.getResources().getDisplayMetrics().density;
        textPaint.setColor(Color.WHITE);
        textPaint.setTextSize(13 * dp);
    }

    /** Same levels as the glasses: 0 idle, 1 thinking, 2 speaking, 3 warning, 4 success. */
    public void say(int level, String message) {
        if (level >= 4 && this.level != 4)
            post(() -> confetti.burst(SystemClock.elapsedRealtime()));

        this.level = Math.max(0, Math.min(4, level));
        String m = message == null ? "" : message.trim();
        this.message = m.startsWith("? ") ? m.substring(2) : m;   // the glasses' question marker
        stateStartedMs = SystemClock.elapsedRealtime();
        postInvalidate();
    }

    /** Follows the hint box; null sends B·BOT back to its corner. */
    public void follow(float[] corners) {
        target = corners == null || corners.length != 8 ? null : corners.clone();
        postInvalidate();
    }

    /** The tracked board outline; null when the board is not tracked. */
    public void setBoard(float[] corners) {
        board = corners == null || corners.length != 8 ? null : corners.clone();
        postInvalidate();
    }

    public void setVideoTransform(Matrix transform) {
        videoTransform.set(transform == null ? new Matrix() : transform);
        postInvalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth(), h = getHeight();

        if (w == 0 || h == 0) return;

        float radius = 18 * dp, margin = 10 * dp;
        float[] goal = goal(w, h, radius, margin);

        if (x < 0) {
            x = goal[0];
            y = goal[1];
        }

        x += (goal[0] - x) * .18f;
        y += (goal[1] - y) * .18f;

        boolean moving = Math.abs(goal[0] - x) > .5f || Math.abs(goal[1] - y) > .5f;

        long elapsed = SystemClock.elapsedRealtime() - stateStartedMs;
        float pulse = level == 1 || level == 2 ? (float) Math.sin(elapsed / 170.0) : 0f;
        int accent = accent();

        boolean party = confetti.draw(canvas, paint, w, h, SystemClock.elapsedRealtime());

        if (!message.isEmpty()) drawCard(canvas, w, h, radius, accent);

        drawRobot(canvas, x, y + pulse * 1.5f * dp, radius, accent, pulse);

        if (moving || pulse != 0f || party) postInvalidateOnAnimation();
    }

    /** Off the board: beside it at the hint box's height, else the corner farthest from it. */
    private float[] goal(float w, float h, float radius, float margin) {
        // The top edge keeps clear of the tracking label drawn there.
        float minX = margin + radius * 1.2f, minY = 24 * dp + radius * 1.5f;
        float maxX = w - minX, maxY = h - margin - radius;
        RectF b = boardBox(w, h), hint = box(target, w, h);

        if (hint != null) {
            if (b == null) {   // no outline: stand beside the box itself
                float gx = hint.left > w - hint.right ? hint.left - radius * 1.6f :
                        hint.right + radius * 1.6f;
                return new float[]{clamp(gx, minX, maxX), clamp(hint.centerY(), minY, maxY)};
            }

            float gap = radius * 1.4f;
            boolean leftSide = hint.centerX() - b.left < b.right - hint.centerX();
            float[][] spots = {
                    {leftSide ? b.left - gap : b.right + gap, hint.centerY()},
                    {leftSide ? b.right + gap : b.left - gap, hint.centerY()},
                    {hint.centerX(), b.top - gap}, {hint.centerX(), b.bottom + gap}};

            for (float[] p : spots) {
                if (p[0] >= minX && p[0] <= maxX && p[1] >= minY && p[1] <= maxY) return p;
            }
        }

        float[][] corners = {{minX, maxY}, {maxX, maxY},
                {minX, minY}};   // top-right holds the parts list

        if (b == null) return corners[0];

        float[] best = corners[0];
        float far = -1f;

        for (float[] c : corners) {
            float d = (float) Math.hypot(c[0] - b.centerX(), c[1] - b.centerY());

            if (d > far) {
                far = d;
                best = c;
            }
        }

        return best;
    }

    /** The outline covers the hole grid; the plastic around it reaches about a tenth further. */
    private RectF boardBox(float w, float h) {
        RectF r = box(board, w, h);

        if (r != null) r.inset(-r.width() * .1f, -r.height() * .1f);

        return r;
    }

    /** Bounding box of four normalized frame corners, in view pixels. */
    private RectF box(float[] corners, float w, float h) {
        if (corners == null) return null;

        float[] p = corners.clone();

        for (int i = 0; i < 8; i += 2) {
            p[i] *= w;
            p[i + 1] *= h;
        }

        videoTransform.mapPoints(p);
        RectF r = new RectF(p[0], p[1], p[0], p[1]);

        for (int i = 2; i < 8; i += 2) r.union(p[i], p[i + 1]);

        return r;
    }

    private void drawCard(Canvas canvas, float w, float h, float radius, int accent) {
        float pad = 8 * dp, gap = radius * 1.4f, edge = 4 * dp;
        int textWidth = (int) (Math.min(w * .5f, 200 * dp) - pad * 2);
        StaticLayout layout = StaticLayout.Builder.obtain(message, 0, message.length(), textPaint,
                        textWidth)
                .setMaxLines(2).setEllipsize(TextUtils.TruncateAt.END).build();
        float used = 0f;

        for (int i = 0; i < layout.getLineCount(); i++)
            used = Math.max(used, layout.getLineWidth(i));

        float nameHeight = 14 * dp;
        float cardW = Math.max(used, 44 * dp) + pad * 2;
        float cardH = nameHeight + layout.getHeight() + pad * 2;
        // Right, left, above, below the robot; the first that covers the least of the board wins.
        float[][] origins = {{x + gap, y - cardH / 2f}, {x - gap - cardW, y - cardH / 2f},
                {x - cardW / 2f, y - gap - cardH}, {x - cardW / 2f, y + gap}};
        RectF b = boardBox(w, h), card = null;
        RectF bot = new RectF(x - radius * 1.2f, y - radius * 1.4f, x + radius * 1.2f, y + radius);
        float least = Float.MAX_VALUE;

        for (float[] o : origins) {
            float left = clamp(o[0], edge, w - cardW - edge);
            float top = clamp(o[1], edge, h - cardH - edge);
            RectF r = new RectF(left, top, left + cardW, top + cardH);
            float cover = overlap(r, b) + 4f * overlap(r, bot);   // keep off the robot too

            if (cover < least) {
                least = cover;
                card = r;
            }
        }

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.argb(225, 15, 23, 42));
        canvas.drawRoundRect(card, 10 * dp, 10 * dp, paint);

        paint.setColor(accent);
        paint.setTextSize(11 * dp);
        paint.setFakeBoldText(true);
        canvas.drawText("B·BOT", card.left + pad, card.top + pad + 10 * dp, paint);
        paint.setFakeBoldText(false);

        canvas.save();
        canvas.translate(card.left + pad, card.top + pad + nameHeight);
        layout.draw(canvas);
        canvas.restore();
    }

    private static float overlap(RectF a, RectF b) {
        if (b == null) return 0f;

        float ow = Math.min(a.right, b.right) - Math.max(a.left, b.left);
        float oh = Math.min(a.bottom, b.bottom) - Math.max(a.top, b.top);

        return ow > 0 && oh > 0 ? ow * oh : 0f;
    }

    private int accent() {
        return level == 3 ? Color.rgb(248, 113, 113)
                : level == 4 ? Color.rgb(52, 211, 153)
                : level == 1 ? Color.rgb(250, 204, 21)
                : level == 2 ? Color.rgb(167, 139, 250)
                : Color.rgb(56, 189, 248);
    }

    /** The glasses robot, drawn around (cx, cy). */
    private void drawRobot(Canvas canvas, float cx, float cy, float r, int accent, float pulse) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(Math.max(2f, r * .08f));
        paint.setColor(Color.rgb(203, 213, 225));
        canvas.drawLine(cx, cy - r * .92f, cx + r * .18f, cy - r * 1.28f, paint);

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(accent);
        canvas.drawCircle(cx + r * .2f, cy - r * 1.34f, r * (.13f + Math.abs(pulse) * .03f), paint);

        paint.setColor(Color.rgb(148, 163, 184));
        canvas.drawRoundRect(new RectF(cx - r * 1.18f, cy - r * .38f, cx - r * .91f, cy + r * .42f),
                3f, 3f, paint);
        canvas.drawRoundRect(new RectF(cx + r * .91f, cy - r * .38f, cx + r * 1.18f, cy + r * .42f),
                3f, 3f, paint);

        paint.setColor(accent);
        canvas.drawRoundRect(new RectF(cx - r, cy - r, cx + r, cy + r), r * .38f, r * .38f, paint);
        paint.setColor(Color.rgb(226, 232, 240));
        canvas.drawRoundRect(new RectF(cx - r * .76f, cy - r * .65f, cx + r * .76f, cy + r * .62f),
                r * .26f, r * .26f, paint);

        paint.setColor(Color.rgb(30, 41, 59));
        paint.setStrokeWidth(Math.max(2f, r * .075f));

        float eyeY = cy - r * .18f;

        if (level == 3) {            // narrow eyes
            paint.setStyle(Paint.Style.STROKE);
            canvas.drawLine(cx - r * .43f, eyeY, cx - r * .19f, eyeY, paint);
            canvas.drawLine(cx + r * .19f, eyeY, cx + r * .43f, eyeY, paint);
        } else if (level == 4) {     // happy arcs
            paint.setStyle(Paint.Style.STROKE);
            canvas.drawArc(
                    new RectF(cx - r * .48f, eyeY - r * .08f, cx - r * .15f, eyeY + r * .18f), 195f,
                    150f, false, paint);
            canvas.drawArc(
                    new RectF(cx + r * .15f, eyeY - r * .08f, cx + r * .48f, eyeY + r * .18f), 195f,
                    150f, false, paint);
        } else {                     // thinking looks aside, speaking blinks
            float look = level == 1 ? r * .07f : 0f;
            float eye = level == 2 && pulse < -.75f ? r * .035f : r * .105f;

            paint.setStyle(Paint.Style.FILL);
            canvas.drawCircle(cx - r * .31f + look, eyeY, eye, paint);
            canvas.drawCircle(cx + r * .31f + look, eyeY, eye, paint);
        }

        if (level == 2 && pulse > 0) {
            paint.setStyle(Paint.Style.FILL);
            canvas.drawOval(new RectF(cx - r * .15f, cy + r * .1f, cx + r * .15f, cy + r * .39f),
                    paint);
        } else {
            paint.setStyle(Paint.Style.STROKE);

            if (level == 3)
                canvas.drawArc(new RectF(cx - r * .28f, cy + r * .18f, cx + r * .28f, cy + r * .5f),
                        190f, 160f, false, paint);
            else
                canvas.drawArc(new RectF(cx - r * .3f, cy + r * .02f, cx + r * .3f, cy + r * .4f),
                        12f, 156f, false, paint);
        }
    }

    private static float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
