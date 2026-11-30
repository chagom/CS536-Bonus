package com.goeum.bonusglass.partb.metrics;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class StreamMetricsTest {
    @Test
    public void measuresPayloadRateAndFps() {
        StreamMetrics metrics = new StreamMetrics();

        for (int i = 0; i <= 30; i++) {
            metrics.record(10_000, i * 33_333L, true, true, i * 34_000_000L + 1);
        }

        StreamMetrics.Snapshot s = metrics.snapshot();
        assertEquals(30.4, s.receivedFps, .2);
        assertEquals(2.43, s.payloadMbps, .05);
        assertEquals(0, s.stalls);
        assertEquals(0, s.decoderDrops);
    }

    @Test
    public void countsLongArrivalGapAsStallAndDecoderRejection() {
        StreamMetrics metrics = new StreamMetrics();
        metrics.record(1_000, 1_000, true, true, 1);
        metrics.record(1_000, 34_333, true, false, 33_333_334L);
        metrics.record(1_000, 67_666, true, true, 400_000_001L);

        StreamMetrics.Snapshot s = metrics.snapshot();
        assertEquals(1, s.stalls);
        assertEquals(1, s.decoderDrops);
        assertTrue(s.stallDurationMs >= 330);
        assertTrue(s.arrivalJitterMs > 0);
    }

    @Test
    public void readsSenderDropsFromUpperFlagBits() {
        StreamMetrics metrics = new StreamMetrics();
        metrics.record(1_000, 1_000, true, true, 1, 1 | 3 << 16);
        assertEquals(3, metrics.snapshot().senderDrops);
        metrics.reset();
        assertEquals(0, metrics.snapshot().senderDrops);
    }

    @Test
    public void codecConfigBytesDoNotCountAsFrames() {
        StreamMetrics metrics = new StreamMetrics();
        metrics.record(100, 0, false, true, 1);
        StreamMetrics.Snapshot s = metrics.snapshot();
        assertEquals(100, s.receivedBytes);
        assertEquals(0, s.receivedFrames);
    }
}
