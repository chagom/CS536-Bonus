package com.goeum.bonusglass.partb.vision;

import android.graphics.Bitmap;
import android.graphics.Color;
import com.goeum.bonusglass.partb.model.BoardObservation;

/** Markerless MVP for a white half-size breadboard on a dark matte surface. */
public final class HeuristicBoardDetector implements BoardDetector {
    private static final int STEP = 4;

    @Override public BoardObservation detect(Bitmap frame) {
        int width = frame.getWidth(), height = frame.getHeight();
        int minX = width, minY = height, maxX = -1, maxY = -1, brightCount = 0;
        for (int y = 0; y < height; y += STEP) for (int x = 0; x < width; x += STEP) {
            int color = frame.getPixel(x, y);
            int r = Color.red(color), g = Color.green(color), b = Color.blue(color);
            int max = Math.max(r, Math.max(g, b)), min = Math.min(r, Math.min(g, b));
            if (max > 150 && max - min < 62) {
                minX = Math.min(minX, x); minY = Math.min(minY, y);
                maxX = Math.max(maxX, x); maxY = Math.max(maxY, y); brightCount++;
            }
        }
        if (maxX <= minX || maxY <= minY)
            return new BoardObservation(BoardObservation.Status.NOT_FOUND, 0f, null);

        float boxWidth = maxX - minX, boxHeight = maxY - minY;
        float areaRatio = boxWidth * boxHeight / (width * (float) height);
        float aspect = boxWidth / boxHeight;
        float expected = (boxWidth / STEP) * (boxHeight / STEP);
        float fill = expected <= 0 ? 0 : brightCount / expected;
        if (areaRatio < .10f || aspect < 1.15f || aspect > 2.8f || fill < .32f)
            return new BoardObservation(BoardObservation.Status.NOT_FOUND, Math.min(1f, fill), null);

        int skin = 0, sampled = 0;
        for (int y = minY; y <= maxY; y += STEP) for (int x = minX; x <= maxX; x += STEP) {
            int color = frame.getPixel(x, y);
            int r = Color.red(color), g = Color.green(color), b = Color.blue(color);
            if (r > 95 && g > 40 && b > 20 && r > g && r > b
                    && Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b)) > 18) skin++;
            sampled++;
        }
        float[] corners = { minX/(float)width, minY/(float)height, maxX/(float)width,
                minY/(float)height, maxX/(float)width, maxY/(float)height,
                minX/(float)width, maxY/(float)height };
        float confidence = Math.min(1f, .45f + fill * .55f);
        if (sampled > 0 && skin/(float)sampled > .16f)
            return new BoardObservation(BoardObservation.Status.OCCLUDED, confidence, corners);
        return new BoardObservation(BoardObservation.Status.VISIBLE, confidence, corners);
    }
}
