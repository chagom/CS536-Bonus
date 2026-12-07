package com.goeum.bonusglass;

import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.util.Log;
import android.view.Surface;

import java.io.Closeable;
import java.io.IOException;
import java.nio.ByteBuffer;

import android.os.Build;

public final class H264Decoder implements Closeable {
    /** Glasses time (us) of the frame last sent to the screen. */
    public volatile long renderedPtsUs = -1;

    private static final String TAG = "H264Decoder";

    private final MediaCodec decoder;
    private final MediaCodec.BufferInfo bufferInfo = new MediaCodec.BufferInfo();
    private boolean closed;

    public H264Decoder(int width, int height, int rotation, Surface surface) throws IOException {
        this("avc", width, height, rotation, surface);
    }

    /** codec: the stream's X-Video-Codec, "hevc" for H.265, anything else H.264. */
    public H264Decoder(String codec, int width, int height, int rotation, Surface surface)
            throws IOException {
        String mime = "hevc".equalsIgnoreCase(codec) ? MediaFormat.MIMETYPE_VIDEO_HEVC
                : MediaFormat.MIMETYPE_VIDEO_AVC;
        MediaFormat format = MediaFormat.createVideoFormat(mime, width, height);
        format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, width * height);

        if (rotation != 0) {
            format.setInteger(MediaFormat.KEY_ROTATION, rotation);
        }

        decoder = MediaCodec.createDecoderByType(mime);

        format.setInteger(MediaFormat.KEY_PRIORITY, 0);

        if (Build.VERSION.SDK_INT >= 30) {
            try {
                MediaCodecInfo.CodecCapabilities capabilities =
                        decoder.getCodecInfo().getCapabilitiesForType(mime);

                if (capabilities.isFeatureSupported(
                        MediaCodecInfo.CodecCapabilities.FEATURE_LowLatency)) {
                    format.setInteger(MediaFormat.KEY_LOW_LATENCY, 1);
                    Log.i(TAG, "Low-latency decoder mode enabled");
                }
            } catch (Exception error) {
                Log.w(TAG, "Low-latency decoder mode unavailable", error);
            }
        }

        try {
            decoder.configure(format, surface, null, 0);
            decoder.start();

            Log.i(TAG, "Started " + decoder.getName()
                    + " | " + mime + " " + width + "x" + height
                    + " | rotation=" + rotation);
        } catch (Exception error) {
            try {
                decoder.release();
            } catch (Exception ignored) {
            }

            throw new IOException("Unable to start the " + mime + " decoder", error);
        }
    }

    public synchronized boolean queuePacket(byte[] data, long presentationTimeUs, int flags) {
        if (closed || data == null || data.length == 0) {
            return false;
        }

        try {
            drainOutput();

            int inputIndex = decoder.dequeueInputBuffer(0);

            if (inputIndex < 0) {
                if ((flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                    Log.e(TAG, "No input buffer for codec config");
                }

                return false;
            }

            ByteBuffer inputBuffer = decoder.getInputBuffer(inputIndex);

            if (inputBuffer == null) {
                return false;
            }

            inputBuffer.clear();

            if (inputBuffer.remaining() < data.length) {
                Log.e(TAG, "Input packet too large: " + data.length
                        + ", capacity=" + inputBuffer.remaining());
                return false;
            }

            inputBuffer.put(data);
            decoder.queueInputBuffer(
                    inputIndex,
                    0,
                    data.length,
                    presentationTimeUs,
                    flags
            );

            drainOutput();
            return true;
        } catch (Exception error) {
            Log.e(TAG, "Decode failed", error);
            return false;
        }
    }

    private void drainOutput() {
        while (!closed) {
            int outputIndex = decoder.dequeueOutputBuffer(bufferInfo, 0);

            if (outputIndex == MediaCodec.INFO_TRY_AGAIN_LATER) {
                return;
            }

            if (outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                Log.i(TAG, "Output format: " + decoder.getOutputFormat());
                continue;
            }

            if (outputIndex < 0) {
                continue;
            }

            decoder.releaseOutputBuffer(outputIndex, bufferInfo.size > 0);

            if (bufferInfo.size > 0) renderedPtsUs = bufferInfo.presentationTimeUs;

            if ((bufferInfo.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                return;
            }
        }
    }

    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }

        closed = true;

        try {
            decoder.stop();
        } catch (Exception error) {
            Log.w(TAG, "Decoder stop failed", error);
        }

        try {
            decoder.release();
        } catch (Exception error) {
            Log.w(TAG, "Decoder release failed", error);
        }
    }
}