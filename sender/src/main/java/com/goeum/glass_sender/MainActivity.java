package com.goeum.glass_sender;

import android.Manifest;
import android.content.pm.PackageManager;
import android.graphics.ImageFormat;
import android.graphics.Rect;
import android.graphics.YuvImage;
import android.hardware.Camera;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.WindowManager;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.stream.Stream;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.os.Build;

import android.view.Gravity;
import android.widget.ImageView;
import android.widget.LinearLayout;

import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaCodec;

import android.view.Surface;

public class MainActivity extends AppCompatActivity implements SurfaceHolder.Callback {
    private boolean resumed;
    private TextView status;

    private Camera camera;
    private SurfaceView preview;
    private StreamServer server;
    private long lastFrame, frameCount;
    private H264Encoder h264encoder;
    private H264StreamServer h264server;

    private static final String X3_model = "ARGF20";
    private static final String INMO_model = "INMO_AIR_2";

    private ImageView leftEye;
    private ImageView rightEye;

    private int streamWidth;
    private int streamHeight;
    private int streamFps;
    private int streamBitrate;

    private int previewJpegQuality;
    private int previewFrameInterval;
    private int videoRotation;

    private Camera2H264Pipeline x3Pipeline;

    private enum X3PipelineMode {
        CAMERA1_JPEG,
        CAMERA1_H264,
        CAMERA2_H264
    }

    private static final X3PipelineMode X3_MODE =
            X3PipelineMode.CAMERA2_H264;
//            X3PipelineMode.CAMERA1_H264;
//            X3PipelineMode.CAMERA1_JPEG;
    private void configureDevice() {
        if (isX3Pro()) {
            streamWidth = 640;
            streamHeight = 480;
            streamFps = 30;
            streamBitrate = 3_000_000;

            previewJpegQuality = 85;
            previewFrameInterval = 2;
//            previewFrameInterval = Integer.MAX_VALUE;
            videoRotation = 90;
        } else {
            streamWidth = 640;
            streamHeight = 480;
            streamFps = 15;
            streamBitrate = 2_000_000;

            previewJpegQuality = 70;
            previewFrameInterval = 1;
            videoRotation = 0;
        }
    }

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
//        logAvcEncoders();
        configureDevice();

        status = findViewById(R.id.status);
        preview = findViewById(R.id.preview);

        if (isX3Pro()) { setupX3StereoPreview(); }

        preview.getHolder().addCallback(this);
    }

    @Override protected void onPause() {
        resumed = false;
        stopCamera();
        super.onPause();
    }

    @Override public void onResume() {
        super.onResume();
        resumed = true;
        startCamera();
    }

    private void logAvcEncoders() {
        MediaCodec codec = null;

        try {
            Log.e("CodecProbe", "AVC encoder probe started");

            codec = MediaCodec.createEncoderByType("video/avc");

            MediaCodecInfo info = codec.getCodecInfo();
            MediaCodecInfo.CodecCapabilities capabilities =
                    info.getCapabilitiesForType("video/avc");

            StringBuilder formats = new StringBuilder();

            for (int colorFormat : capabilities.colorFormats) {
                if (formats.length() > 0) {
                    formats.append(", ");
                }

                formats.append("0x")
                        .append(Integer.toHexString(colorFormat));
            }

            Log.e("CodecProbe", "encoder=" + info.getName()
                    + " hardware=" + info.isHardwareAccelerated() + " formats=[" + formats + "]"
            );

        } catch (Throwable error) {
            Log.e("CodecProbe", "AVC encoder probe failed", error);

        } finally {
            if (codec != null) {
                codec.release();
            }
        }
    }

    private void setupX3StereoPreview() {
        LinearLayout root = (LinearLayout) preview.getParent();

        int oneDp = Math.max(
                1,
                Math.round(getResources().getDisplayMetrics().density)
        );

        LinearLayout.LayoutParams cameraSurfaceParams =
                new LinearLayout.LayoutParams(oneDp, oneDp);

        preview.setLayoutParams(cameraSurfaceParams);

        // 화면을 좌우 두 부분으로 나눈다.
        LinearLayout eyeRow = new LinearLayout(this);
        eyeRow.setOrientation(LinearLayout.HORIZONTAL);

        LinearLayout.LayoutParams rowParams =
                new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        0,
                        1f
                );

        root.addView(eyeRow, rowParams);

        leftEye = new ImageView(this);
        rightEye = new ImageView(this);

//        leftEye.setBackgroundColor(android.graphics.Color.RED);
//        rightEye.setBackgroundColor(android.graphics.Color.BLUE);

        leftEye.setScaleType(ImageView.ScaleType.CENTER_CROP);
        rightEye.setScaleType(ImageView.ScaleType.CENTER_CROP);

        LinearLayout.LayoutParams eyeParams =
                new LinearLayout.LayoutParams(
                        0,
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        1f
                );

        eyeRow.addView(leftEye, eyeParams);
        eyeRow.addView(rightEye,
                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f));
    }

    private boolean isX3Pro() {
        return "ARGF20".equalsIgnoreCase(Build.MODEL);
    }

    private boolean isInmoAir2() {
        return INMO_model.equalsIgnoreCase(Build.MODEL);
    }

    private String getGlassName() {
        if (X3_model.equalsIgnoreCase(Build.MODEL)) {
            return "RayNeo X3 Pro";
        }

        if (INMO_model.equalsIgnoreCase(Build.MODEL)) {
            return "INMO Air 2";
        }

        return "Unknown glasses: " + Build.MODEL;
    }

    private byte[] rotateJpeg90(byte[] jpeg) throws IOException {
        Bitmap source = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length);
        if (source == null) { throw new IOException("JPEG decode failed"); }

        Matrix matrix = new Matrix();
        matrix.postRotate(90);

        Bitmap rotated = Bitmap.createBitmap(source, 0, 0, source.getWidth(), source.getHeight(), matrix, true);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        boolean success = rotated.compress(Bitmap.CompressFormat.JPEG, 70, output);

        if (rotated != source) { rotated.recycle(); }
        source.recycle();
        if (!success) { throw new IOException("JPEG rotation failed"); }

        return output.toByteArray();
    }

    private void startX3Camera2() {
        if (x3Pipeline != null) {
            return;
        }

        try {
            h264server = new H264StreamServer(
                    getGlassName(),
                    streamWidth,
                    streamHeight,
                    videoRotation
            );
            h264server.start();

            frameCount = 0;

//            preview.getHolder().setFixedSize(streamWidth, streamHeight);
//            Surface cameraPreviewSurface = preview.getHolder().getSurface();

            x3Pipeline = new Camera2H264Pipeline(
                    this,
                    streamWidth,
                    streamHeight,
                    streamFps,
                    streamBitrate,
                    previewFrameInterval,
                    previewJpegQuality,
                    (packet, presentationTimeUs, flags) -> {
                        H264StreamServer activeServer = h264server;

                        if (activeServer != null) {
                            activeServer.publish(packet, presentationTimeUs, flags);
                        }

                        if ((flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                            frameCount++;

                            if (frameCount == 1 || frameCount % 30 == 0) {
                                runOnUiThread(() -> report(
                                        "CAMERA2 H.264 LIVE | " + streamWidth + "x" + streamHeight
                                                + " | frame " + frameCount
                                                + "\nH.264 port " + H264StreamServer.PORT + " | /h264"
                                ));
                            }
                        }
                    },
                    jpeg -> {
                        Bitmap source = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length);

                        if (source == null) {
                            return;
                        }

                        Matrix matrix = new Matrix();
                        matrix.postRotate(videoRotation);

                        Bitmap display = Bitmap.createBitmap(
                                source, 0, 0, source.getWidth(), source.getHeight(), matrix, true
                        );

                        if (display != source) {
                            source.recycle();
                        }

                        runOnUiThread(() -> {
                            if (leftEye != null && rightEye != null) {
                                leftEye.setImageBitmap(display);
                                rightEye.setImageBitmap(display);
                            } else {
                                display.recycle();
                            }
                        });
                    }
            );

            x3Pipeline.start();
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            report("Opening Camera2 direct encoder");
        } catch (Exception error) {
            stopCamera();
            report("Camera2 start failed: " + error);
        }
    }

    private void startCamera() {
        if (!resumed || !preview.getHolder().getSurface().isValid()) {
            return;
        }

        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, 1);
            return;
        }

        if (isX3Pro() && X3_MODE == X3PipelineMode.CAMERA2_H264) {
            startX3Camera2();
            return;
        }

        if (camera != null) {
            return;
        }

        try {
            camera = Camera.open(0);
            Camera.Parameters p = camera.getParameters();
            for (int[] range : p.getSupportedPreviewFpsRange()) {
                Log.i("GlassSender", "Camera FPS range: " + range[0] + "-" + range[1]);
            }

            boolean supported = false;

            for (Camera.Size size : p.getSupportedPreviewSizes()) {
                if (size.width == streamWidth && size.height == streamHeight) {
                    supported = true;
                    break;
                }
            }

            if (!supported) {
                throw new IOException(
                        "Camera 0 does not expose "
                                + streamWidth + "x" + streamHeight
                                + " preview"
                );
            }

            p.setPreviewSize(streamWidth, streamHeight);
            p.setPreviewFormat(ImageFormat.NV21);

            java.util.List<String> antibandingModes = p.getSupportedAntibanding();

            if (antibandingModes != null
                    && antibandingModes.contains(Camera.Parameters.ANTIBANDING_60HZ)) {
                p.setAntibanding(Camera.Parameters.ANTIBANDING_60HZ);
            } else if (antibandingModes != null
                    && antibandingModes.contains(Camera.Parameters.ANTIBANDING_AUTO)) {
                p.setAntibanding(Camera.Parameters.ANTIBANDING_AUTO);
            }

            camera.setParameters(p);
            if (videoRotation != 0) {
                try {
                    camera.setDisplayOrientation(videoRotation);
                } catch (RuntimeException error) {
                    Log.w("GlassSender", "Display orientation unsupported", error);
                }
            }
            camera.setPreviewDisplay(preview.getHolder());

            final boolean useCamera1H264 =
                    isX3Pro() && X3_MODE == X3PipelineMode.CAMERA1_H264;

            if (useCamera1H264) {
                h264server = new H264StreamServer(
                        getGlassName(),
                        streamWidth,
                        streamHeight,
                        videoRotation
                );
                h264server.start();

                h264encoder = new H264Encoder(
                        streamWidth,
                        streamHeight,
                        streamFps,
                        streamBitrate,
                        (packet, presentationTimeUs, flags) -> {
                            H264StreamServer activeServer = h264server;
                            if (activeServer != null) {
                                activeServer.publish(packet, presentationTimeUs, flags);
                            }
                        }
                );
            } else {
                server = new StreamServer();
                server.start();
            }

            frameCount = 0;
            lastFrame = 0;

            camera.setPreviewCallback((data, source) -> {
                long now = SystemClock.elapsedRealtime();

                if (!isX3Pro()) {
                    long minimumFrameIntervalMs = Math.max(1L, 1000L / streamFps);

                    if (now - lastFrame < minimumFrameIntervalMs) {
                        return;
                    }
                }

                lastFrame = now;

                try {
                    long processingStarted =
                            SystemClock.elapsedRealtime();

                    if (useCamera1H264) {
                        H264Encoder activeEncoder = h264encoder;

                        if (activeEncoder != null) {
                            activeEncoder.encodeNv21(data, System.nanoTime() / 1000L);
                        }

                        if (frameCount % previewFrameInterval == 0) {
                            ByteArrayOutputStream previewOutput =
                                    new ByteArrayOutputStream();

                            boolean compressed = new YuvImage(data, ImageFormat.NV21, streamWidth, streamHeight, null)
                                    .compressToJpeg(new Rect(0, 0, streamWidth, streamHeight), previewJpegQuality, previewOutput);

                            if (!compressed) {
                                throw new IOException(
                                        "Preview JPEG encoding failed"
                                );
                            }

                            byte[] previewJpeg = previewOutput.toByteArray();
                            Bitmap sourceBitmap = BitmapFactory.decodeByteArray(
                                            previewJpeg, 0, previewJpeg.length);

                            if (sourceBitmap == null) {
                                throw new IOException(
                                        "Preview JPEG decode failed"
                                );
                            }

                            Matrix matrix = new Matrix();
                            matrix.postRotate(videoRotation);

                            Bitmap displayFrame = Bitmap.createBitmap(sourceBitmap, 0, 0,
                                    sourceBitmap.getWidth(), sourceBitmap.getHeight(), matrix, true);

                            if (displayFrame != sourceBitmap) {
                                sourceBitmap.recycle();
                            }

                            if (leftEye != null && rightEye != null) {
                                leftEye.setImageBitmap(displayFrame);
                                rightEye.setImageBitmap(displayFrame);
                            }
                        }

                    } else {
                        ByteArrayOutputStream output =
                                new ByteArrayOutputStream();

                        boolean compressed = new YuvImage(data, ImageFormat.NV21,
                                streamWidth, streamHeight, null
                        ).compressToJpeg(new Rect(0, 0, streamWidth, streamHeight),
                                previewJpegQuality, output);

                        if (!compressed) {
                            throw new IOException("JPEG encoding failed");
                        }

                        byte[] jpeg = output.toByteArray();

                        StreamServer activeServer = server;
                        if (activeServer != null) {
                            activeServer.publish(jpeg);
                        }

                        if (isX3Pro() && frameCount % previewFrameInterval == 0) {
                            Bitmap sourceBitmap =
                                    BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length);

                            if (sourceBitmap == null) {
                                throw new IOException("Preview JPEG decode failed");
                            }

                            Matrix matrix = new Matrix();
                            matrix.postRotate(videoRotation);

                            Bitmap displayFrame = Bitmap.createBitmap(sourceBitmap, 0, 0,
                                    sourceBitmap.getWidth(), sourceBitmap.getHeight(), matrix, true);

                            if (displayFrame != sourceBitmap) {
                                sourceBitmap.recycle();
                            }

                            if (leftEye != null && rightEye != null) {
                                leftEye.setImageBitmap(displayFrame);
                                rightEye.setImageBitmap(displayFrame);
                            }
                        }
                    }

                    frameCount++;

                    if (frameCount % 30 == 0) {
                        Log.i("GlassSender", "Frame processing: "
                                + (SystemClock.elapsedRealtime() - processingStarted) + " ms");
                    }

                    if (frameCount == 1 || frameCount % 30 == 0) {
                        if (useCamera1H264) {
                            report("H.264 CAMERA LIVE | " + streamWidth + "x" + streamHeight + " | frame " + frameCount
                                    + "\nH.264 port " + H264StreamServer.PORT + " | /h264");
                        } else {
                            report("JPEG CAMERA LIVE | " + streamWidth + "x" + streamHeight + " | frame " + frameCount
                                    + "\nHTTP port " + StreamServer.STREAM_PORT + " | /frames");
                        }
                    }

                } catch (Exception error) {
                    Log.e("GlassSender", "Frame processing failed", error);
                }
            });

            camera.setErrorCallback((error, source) -> {
                stopCamera();
                report("Camera error " + error);
            });
            camera.startPreview();
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            report("Camera 0 opened | waiting for frames");
        } catch (Exception e) {
            stopCamera();
            report("Start failed: " + e);
        }
    }

    private void stopCamera() {
        if (x3Pipeline != null) {
            x3Pipeline.close();
            x3Pipeline = null;
        }

        if (camera != null) {
            try {
                camera.setPreviewCallback(null);
                camera.stopPreview();
            } catch (Exception ignored) {
            }
            camera.release();
            camera = null;
        }

        if (h264encoder != null) {
            h264encoder.close();
            h264encoder = null;
        }

        if (h264server != null) {
            h264server.close();
            h264server = null;
        }

        if (server != null) {
            server.close();
            server = null;
        }
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    @Override
    public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
            startCamera();
        } else {
            report("Camera permission required...");
        }
    }

    private void report(String message) {
        status.setText(getGlassName() + "\n" + message);
        Log.i("GlassSender", getGlassName() + "|" + message);
    }

    @Override
    public void surfaceCreated(SurfaceHolder h) {
        startCamera();
    }

    @Override
    public void surfaceChanged(SurfaceHolder h, int format, int width, int height) {}

    @Override
    public void surfaceDestroyed(SurfaceHolder h) {
        stopCamera();
    }
}