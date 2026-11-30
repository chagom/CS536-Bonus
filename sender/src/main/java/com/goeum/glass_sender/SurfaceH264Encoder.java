package com.goeum.glass_sender;

import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.util.Log;
import android.view.Surface;

import java.io.Closeable;
import java.io.IOException;
import java.nio.ByteBuffer;

import android.os.Build;

import java.util.Locale;

public final class SurfaceH264Encoder implements Closeable {
    public interface Listener {
        void onH264Packet(byte[] data, long presentationTimeUs, int flags);
    }

    private static final String TAG = "SurfaceH264Encoder";
    private final String mime;   // video/avc or video/hevc
    private final MediaCodec encoder;
    private final Surface inputSurface;
    private final Listener listener;
    private final MediaCodec.BufferInfo bufferInfo = new MediaCodec.BufferInfo();

    private volatile boolean running;
    private Thread outputThread;
    private long outputFrameCount;
    private long outputWindowStarted;

    public SurfaceH264Encoder(String mime, int width, int height, int frameRate, int bitRate,
                              Listener listener) throws IOException {
        this.mime = mime;
        this.listener = listener;

        MediaFormat format = MediaFormat.createVideoFormat(mime, width, height);
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        format.setInteger(MediaFormat.KEY_BIT_RATE, bitRate);
        format.setInteger(MediaFormat.KEY_FRAME_RATE, frameRate);
        format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 0);
        format.setInteger(MediaFormat.KEY_BITRATE_MODE,
                MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR);
        format.setInteger(MediaFormat.KEY_PRIORITY, 0);

        if (Build.VERSION.SDK_INT >= 26) {
            format.setInteger(MediaFormat.KEY_LATENCY, 0);
        }

        if (Build.VERSION.SDK_INT >= 29) {
            format.setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0);
        }

        MediaCodec createdEncoder;

        try {
            boolean hevc = MediaFormat.MIMETYPE_VIDEO_HEVC.equals(mime);
            createdEncoder = MediaCodec.createByCodecName(hevc ? "c2.qti.hevc.encoder"
                    : "c2.qti.avc.encoder");
        } catch (Exception error) {
            Log.w(TAG, "Qualcomm encoder unavailable; using the default " + mime, error);
            createdEncoder = MediaCodec.createEncoderByType(mime);
        }

        if (Build.VERSION.SDK_INT >= 30) {
            try {
                MediaCodecInfo.CodecCapabilities capabilities =
                        createdEncoder.getCodecInfo().getCapabilitiesForType(mime);

                if (capabilities.isFeatureSupported(
                        MediaCodecInfo.CodecCapabilities.FEATURE_LowLatency)) {
                    format.setInteger(MediaFormat.KEY_LOW_LATENCY, 1);
                }
            } catch (Exception error) {
                Log.w(TAG, "Low-latency mode unavailable", error);
            }
        }

        encoder = createdEncoder;

        try {
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            inputSurface = encoder.createInputSurface();
            encoder.start();

            running = true;
            outputWindowStarted = System.nanoTime();
            outputThread = new Thread(this::drainLoop, "surface-h264-output");
            outputThread.start();

            Log.i(TAG, "Started " + encoder.getName() + " | " + width + "x" + height
                    + " | " + frameRate + "fps | " + bitRate + "bps");
        } catch (Exception error) {
            try {
                encoder.release();
            } catch (Exception ignored) {
            }

            throw new IOException("Unable to start Surface H.264 encoder", error);
        }
    }

    public Surface getInputSurface() {
        return inputSurface;
    }

    private void drainLoop() {
        while (running) {
            try {
                int outputIndex = encoder.dequeueOutputBuffer(bufferInfo, 10_000);

                if (outputIndex == MediaCodec.INFO_TRY_AGAIN_LATER) {
                    continue;
                }

                if (outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    Log.i(TAG, "Output format: " + encoder.getOutputFormat());
                    continue;
                }

                if (outputIndex < 0) {
                    continue;
                }

                ByteBuffer outputBuffer = encoder.getOutputBuffer(outputIndex);

                if (outputBuffer != null && bufferInfo.size > 0) {
                    outputBuffer.position(bufferInfo.offset);
                    outputBuffer.limit(bufferInfo.offset + bufferInfo.size);

                    byte[] packet = new byte[bufferInfo.size];
                    outputBuffer.get(packet);

                    if (listener != null) {
                        listener.onH264Packet(packet, bufferInfo.presentationTimeUs,
                                bufferInfo.flags);
                    }

                    if ((bufferInfo.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        StreamStats.encoderOutput(bufferInfo.presentationTimeUs);
                        outputFrameCount++;

                        if (outputFrameCount % 30 == 0) {
                            long now = System.nanoTime();
                            double fps = 30 * 1_000_000_000.0 / (now - outputWindowStarted);

                            outputWindowStarted = now;

                            Log.i(TAG, String.format(
                                    Locale.US,
                                    "Encoded output FPS: %.1f",
                                    fps
                            ));
                        }
                    }
                }

                encoder.releaseOutputBuffer(outputIndex, false);
            } catch (Exception error) {
                if (running) {
                    Log.e(TAG, "Output drain failed", error);
                }

                break;
            }
        }
    }

    @Override
    public void close() {
        if (!running) {
            return;
        }

        running = false;

        try {
            encoder.signalEndOfInputStream();
        } catch (Exception ignored) {
        }

        if (outputThread != null) {
            try {
                outputThread.join(500);
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
            }

            outputThread = null;
        }

        try {
            encoder.stop();
        } catch (Exception error) {
            Log.w(TAG, "Encoder stop failed", error);
        }

        try {
            inputSurface.release();
        } catch (Exception ignored) {
        }

        try {
            encoder.release();
        } catch (Exception error) {
            Log.w(TAG, "Encoder release failed", error);
        }

        Log.i(TAG, "Stopped");
    }
}