package com.goeum.glass_sender;

import android.os.SystemClock;
import android.util.Log;

import java.util.Locale;

/**
 * Logging only: where along camera → encoder → queue → socket the stream's gaps come from.
 * One "StreamStats" line per second (counts and worst gaps in that second), plus a "StreamGap"
 * line whenever one stage pauses longer than {@link #GAP_MS}. Read with
 * {@code adb logcat -s StreamStats StreamGap}.
 */
final class StreamStats {
    private static final String TAG = "StreamStats";
    private static final long GAP_MS = 150;

    private static long windowStartMs = SystemClock.elapsedRealtime();
    private static int camera, encoded, published, dropped, skipped, sent, stills;
    private static long lastCameraMs, lastEncodedMs, lastSentMs;
    private static long cameraGapMax, encodedGapMax, sentGapMax, writeMax, writeTotal, queueWaitMax;

    static synchronized void cameraFrame() {
        camera++;
        cameraGapMax = Math.max(cameraGapMax, gap("camera", lastCameraMs));
        lastCameraMs = now();
        flushIfDue();
    }

    static synchronized void encoderOutput(long ptsUs) {
        encoded++;
        encodedGapMax = Math.max(encodedGapMax, gap("encoder pts " + ptsUs, lastEncodedMs));
        lastEncodedMs = now();
        flushIfDue();
    }

    /** queued: accepted for the viewer; drops: packets cleared because the viewer was behind. */
    static synchronized void published(boolean queued, int drops) {
        if (queued) published++;
        else skipped++;   // waiting for a key frame after a drop
        if (drops > 0) {
            dropped += drops;
            Log.w("StreamGap", "queue full: dropped " + drops + " packet(s)");
        }
        flushIfDue();
    }

    /** One packet written to the socket: how long it waited in the queue and how long the write took. */
    static synchronized void written(long queueWaitMs, long writeMs) {
        sent++;
        writeTotal += writeMs;
        writeMax = Math.max(writeMax, writeMs);
        queueWaitMax = Math.max(queueWaitMax, queueWaitMs);
        if (writeMs > GAP_MS) Log.w("StreamGap", "socket write took " + writeMs + " ms");
        sentGapMax = Math.max(sentGapMax, gap("socket", lastSentMs));
        lastSentMs = now();
        flushIfDue();
    }

    static synchronized void still(String what) {
        stills++;
        Log.w("StreamGap", "still capture " + what);
    }

    private static long gap(String stage, long lastMs) {
        if (lastMs == 0) return 0;
        long gap = now() - lastMs;
        if (gap > GAP_MS) Log.w("StreamGap", stage + " paused " + gap + " ms");
        return gap;
    }

    private static void flushIfDue() {
        long now = now();
        if (now - windowStartMs < 1000) return;
        Log.i(TAG, String.format(Locale.US,
                "cam=%d enc=%d pub=%d skip=%d drop=%d sent=%d stills=%d | gapMax cam=%d enc=%d sent=%d ms"
                        + " | write avg=%.1f max=%d ms | queueWaitMax=%d ms",
                camera, encoded, published, skipped, dropped, sent, stills,
                cameraGapMax, encodedGapMax, sentGapMax,
                sent == 0 ? 0 : (double) writeTotal / sent, writeMax, queueWaitMax));
        windowStartMs = now;
        camera = encoded = published = dropped = skipped = sent = stills = 0;
        cameraGapMax = encodedGapMax = sentGapMax = writeMax = writeTotal = queueWaitMax = 0;
    }

    private static long now() {
        return SystemClock.elapsedRealtime();
    }
}
