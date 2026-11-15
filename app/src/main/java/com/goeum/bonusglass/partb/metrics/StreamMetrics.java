package com.goeum.bonusglass.partb.metrics;

/**
 * Receiver-side measurements for the custom H.264 stream. The byte rate includes encoded data
 * and the 16-byte application packet header; TCP/IP and HTTP header bytes are not estimated.
 * Sender drops are frames the glasses skipped because this receiver fell behind.
 */
public final class StreamMetrics {
    private static final long MIN_STALL_NS = 200_000_000L;
    private static final long WINDOW_NS = 1_000_000_000L;

    public static final class Snapshot {
        public final double payloadMbps, receivedFps, arrivalJitterMs;
        public final long receivedFrames, receivedBytes, stalls, stallDurationMs, decoderDrops, senderDrops;

        Snapshot(double payloadMbps, double receivedFps, double arrivalJitterMs,
                 long receivedFrames, long receivedBytes, long stalls,
                 long stallDurationMs, long decoderDrops, long senderDrops) {
            this.payloadMbps = payloadMbps;
            this.receivedFps = receivedFps;
            this.arrivalJitterMs = arrivalJitterMs;
            this.receivedFrames = receivedFrames;
            this.receivedBytes = receivedBytes;
            this.stalls = stalls;
            this.stallDurationMs = stallDurationMs;
            this.decoderDrops = decoderDrops;
            this.senderDrops = senderDrops;
        }
    }

    private long startedNs, windowStartedNs, lastArrivalNs, lastPtsUs;
    private long totalFrames, totalBytes, totalStalls, totalStallNs, decoderDrops, senderDrops;
    private long windowFrames, windowBytes;
    private double jitterNs, payloadMbps, receivedFps;

    public synchronized void reset() {
        startedNs = windowStartedNs = lastArrivalNs = lastPtsUs = 0;
        totalFrames = totalBytes = totalStalls = totalStallNs = decoderDrops = senderDrops = 0;
        windowFrames = windowBytes = 0;
        jitterNs = payloadMbps = receivedFps = 0;
    }

    /** Records one complete packet immediately after it arrives from the TCP stream. */
    public synchronized void record(int payloadBytes, long presentationTimeUs, boolean videoFrame,
                                    boolean acceptedByDecoder, long arrivalNs) {
        record(payloadBytes, presentationTimeUs, videoFrame, acceptedByDecoder, arrivalNs, 0);
    }

    /** As above; {@code flags} carries the sender's dropped-frame count in its upper 16 bits. */
    public synchronized void record(int payloadBytes, long presentationTimeUs, boolean videoFrame,
                                    boolean acceptedByDecoder, long arrivalNs, int flags) {
        if (payloadBytes <= 0) return;
        senderDrops = Math.max(senderDrops, flags >>> 16);
        if (startedNs == 0) startedNs = windowStartedNs = arrivalNs;
        totalBytes += payloadBytes;
        windowBytes += payloadBytes;

        if (videoFrame) {
            totalFrames++;
            windowFrames++;
            if (!acceptedByDecoder) decoderDrops++;
            if (lastArrivalNs != 0 && lastPtsUs != 0 && presentationTimeUs > lastPtsUs) {
                long arrivalDelta = arrivalNs - lastArrivalNs;
                long expectedDelta = (presentationTimeUs - lastPtsUs) * 1_000L;
                long variation = Math.abs(arrivalDelta - expectedDelta);
                // RFC 3550's stable first-order estimator, applied to frame arrival/PTS deltas.
                jitterNs += (variation - jitterNs) / 16.0;
                long stallThreshold = Math.max(MIN_STALL_NS, expectedDelta * 3);
                if (arrivalDelta > stallThreshold) {
                    totalStalls++;
                    totalStallNs += Math.max(0, arrivalDelta - expectedDelta);
                }
            }
            lastArrivalNs = arrivalNs;
            lastPtsUs = presentationTimeUs;
        }

        long windowDuration = arrivalNs - windowStartedNs;
        if (windowDuration >= WINDOW_NS) {
            payloadMbps = windowBytes * 8_000.0 / windowDuration;
            receivedFps = windowFrames * 1_000_000_000.0 / windowDuration;
            windowStartedNs = arrivalNs;
            windowBytes = windowFrames = 0;
        }
    }

    public synchronized Snapshot snapshot() {
        return new Snapshot(payloadMbps, receivedFps, jitterNs / 1_000_000.0,
                totalFrames, totalBytes, totalStalls, totalStallNs / 1_000_000L, decoderDrops, senderDrops);
    }
}
