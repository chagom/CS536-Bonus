package com.goeum.glass_sender;

import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.util.Log;

import java.io.Closeable;
import java.io.IOException;
import java.nio.ByteBuffer;

public class H264Encoder implements Closeable {
    public interface Listener {
        void onH264Packet(
                byte[] data,
                long presentationTimeUs,
                int flags
        );
    }

    private static final String TAG = "H264Encoder";
    private static final String MIME_TYPE = MediaFormat.MIMETYPE_VIDEO_AVC;

    private final int width;
    private final int height;
    private final MediaCodec encoder;
    private final Listener listener;
    private final MediaCodec.BufferInfo bufferInfo =
            new MediaCodec.BufferInfo();

    private final byte[] nv12Buffer;

    private boolean closed;

    private long outputFrameCount;
    private long outputWindowStarted = System.nanoTime();

    public H264Encoder(
            int width, int height, int frameRate, int bitRate, Listener listener
    ) throws IOException {
        this.width = width;
        this.height = height;
        this.listener = listener;
        this.nv12Buffer = new byte[width * height * 3 / 2];

        MediaFormat format = MediaFormat.createVideoFormat(MIME_TYPE, width, height);

        format.setInteger(
                MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities
                        .COLOR_FormatYUV420SemiPlanar
        );

        format.setInteger(MediaFormat.KEY_BIT_RATE, bitRate);
        format.setInteger(MediaFormat.KEY_FRAME_RATE, frameRate);
        format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 0);

        if (android.os.Build.VERSION.SDK_INT >= 29) {
            format.setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0);
        }

        format.setInteger(
                MediaFormat.KEY_BITRATE_MODE,
                MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR
        );

        MediaCodec createdEncoder;

        try {
            createdEncoder = MediaCodec.createByCodecName("c2.qti.avc.encoder");
        } catch (Exception error) {
            Log.w(TAG, "Qualcomm encoder unavailable; using default AVC encoder", error);

            createdEncoder =
                    MediaCodec.createEncoderByType(MIME_TYPE);
        }

        if (android.os.Build.VERSION.SDK_INT >= 26) {
            format.setInteger(MediaFormat.KEY_LATENCY, 0);
        }

        if (android.os.Build.VERSION.SDK_INT >= 30) {
            try {
                MediaCodecInfo.CodecCapabilities capabilities =
                        createdEncoder.getCodecInfo().getCapabilitiesForType(MIME_TYPE);

                if (capabilities.isFeatureSupported(
                        MediaCodecInfo.CodecCapabilities.FEATURE_LowLatency)) {
                    format.setInteger(MediaFormat.KEY_LOW_LATENCY, 1);
                    Log.i(TAG, "Low-latency encoder mode enabled");
                }
            } catch (Exception error) {
                Log.w(TAG, "Low-latency encoder mode unavailable", error);
            }
        }

        encoder = createdEncoder;

        try {
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);

            encoder.start();

            Log.i(TAG, "Started " + encoder.getName()
                    + " | " + width + "x" + height + " | " + frameRate + "fps" + " | " + bitRate + "bps");

        } catch (Exception error) {
            try {
                encoder.release();
            } catch (Exception ignored) {
            }

            throw new IOException("Unable to start H.264 encoder", error);
        }
    }
    public synchronized void encodeNv21(
            byte[] nv21,
            long presentationTimeUs
    ) {
        if (closed || nv21 == null) { return; }

        int expectedSize = width * height * 3 / 2;

        if (nv21.length < expectedSize) {
            Log.e(TAG, "Invalid NV21 frame: " + nv21.length + ", expected " + expectedSize);
            return;
        }

        try {
            drainOutput();
            int inputIndex = encoder.dequeueInputBuffer(0);
            if (inputIndex < 0) { return; }

            ByteBuffer inputBuffer = encoder.getInputBuffer(inputIndex);
            if (inputBuffer == null) { return; }

            nv21ToNv12(nv21, nv12Buffer, width, height);
            inputBuffer.clear();

            if (inputBuffer.remaining() < expectedSize) {
                Log.e(TAG, "Encoder input buffer is too small: " + inputBuffer.remaining());
                return;
            }

            inputBuffer.put(nv12Buffer, 0, expectedSize);

            encoder.queueInputBuffer(
                    inputIndex,
                    0,
                    expectedSize,
                    presentationTimeUs,
                    0
            );

            drainOutput();

        } catch (Exception error) {
            Log.e(TAG, "Encoding failed", error);
        }
    }

    private void drainOutput() {
        while (!closed) {
            int outputIndex = encoder.dequeueOutputBuffer(bufferInfo, 0);

            if (outputIndex == MediaCodec.INFO_TRY_AGAIN_LATER) { return; }

            if (outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                Log.i(TAG, "Output format: " + encoder.getOutputFormat());
                continue;
            }

            if (outputIndex < 0) { continue; }

            ByteBuffer outputBuffer =
                    encoder.getOutputBuffer(outputIndex);

            if (outputBuffer != null && bufferInfo.size > 0) {
                outputBuffer.position(bufferInfo.offset);
                outputBuffer.limit(
                        bufferInfo.offset + bufferInfo.size
                );

                byte[] packet = new byte[bufferInfo.size];
                outputBuffer.get(packet);

                if (listener != null) {
                    listener.onH264Packet(packet, bufferInfo.presentationTimeUs, bufferInfo.flags);
                    if ((bufferInfo.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        outputFrameCount++;

                        if (outputFrameCount % 30 == 0) {
                            long now = System.nanoTime();
                            double fps = 30 * 1_000_000_000.0 / (now - outputWindowStarted);
                            outputWindowStarted = now;

                            Log.i(TAG, String.format(
                                    java.util.Locale.US,
                                    "Encoded output FPS: %.1f",
                                    fps
                            ));
                        }
                    }
                }
            }

            encoder.releaseOutputBuffer(outputIndex, false);
        }
    }

    /**
     * Camera1 NV21:
     * Y + VU VU VU
     *
     * NV12 for MediaCodec COLOR_FormatYUV420SemiPlanar:
     * Y + UV UV UV
     */
    private static void nv21ToNv12(byte[] nv21, byte[] nv12, int width, int height) {
        int frameSize = width * height;
        int totalSize = frameSize * 3 / 2;

        System.arraycopy(
                nv21,
                0,
                nv12,
                0,
                frameSize
        );

        for (int index = frameSize;
             index < totalSize;
             index += 2) {

            nv12[index] = nv21[index + 1];
            nv12[index + 1] = nv21[index];
        }
    }

    @Override
    public synchronized void close() {
        if (closed) { return; }

        closed = true;

        try {
            encoder.stop();
        } catch (Exception error) {
            Log.w(TAG, "Encoder stop failed", error);
        }

        try {
            encoder.release();
        } catch (Exception error) {
            Log.w(TAG, "Encoder release failed", error);
        }
    }

}
