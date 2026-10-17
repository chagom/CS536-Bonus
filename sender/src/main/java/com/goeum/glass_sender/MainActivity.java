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

public class MainActivity extends AppCompatActivity implements SurfaceHolder.Callback {
    private boolean resumed;
    private TextView status;

    private Camera camera;
    private SurfaceView preview;
    private StreamServer server;
    private long lastFrame, frameCount;

    private static final String X3_model = "ARGF20";
    private static final String INMO_model = "INMO_AIR_2";

    private ImageView leftEye;
    private ImageView rightEye;


    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        logAvcEncoders();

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

            Log.e(
                    "CodecProbe",
                    "encoder=" + info.getName()
                            + " hardware=" + info.isHardwareAccelerated()
                            + " formats=[" + formats + "]"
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
    private void startCamera() {
        if (!resumed || camera != null || !preview.getHolder().getSurface().isValid()) return;

        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] {Manifest.permission.CAMERA}, 1);
            return;
        }

        try {
            camera = Camera.open(0);
            Camera.Parameters p = camera.getParameters();
            boolean supported = false;
            for (Camera.Size size : p.getSupportedPreviewSizes())
                if (size.width == 640 && size.height == 480)
                    supported = true;

            if (!supported) throw new IOException("Camera 0 does not expose 640x480 preview");

            p.setPreviewSize(640, 480);
            p.setPreviewFormat(ImageFormat.NV21);

            camera.setParameters(p);
            if (isX3Pro()) {
                camera.setDisplayOrientation(90);
            }
            camera.setPreviewDisplay(preview.getHolder());

            server = new StreamServer();
            server.start();
            frameCount = 0;
            lastFrame = 0;
            camera.setPreviewCallback((data, source) -> {

                long now = SystemClock.elapsedRealtime();
                if (now - lastFrame < 66)
                    return;
                lastFrame = now;

                try {
                    long processingStarted = SystemClock.elapsedRealtime();
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    if (!new YuvImage(data, ImageFormat.NV21, 640, 480, null)
                            .compressToJpeg(new Rect(0, 0, 640, 480), 70, out))
                        throw new IOException("JPEG encoding failed");

                    byte[] jpeg = out.toByteArray();

                    if (isX3Pro() && frameCount % 3 == 0) {
                        Bitmap sourceBitmap =
                                BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length);

                        if (sourceBitmap == null) {
                            throw new IOException("JPEG decode failed");
                        }

                        Matrix matrix = new Matrix();
                        matrix.postRotate(90);

                        Bitmap frame = Bitmap.createBitmap(
                                sourceBitmap,
                                0,
                                0,
                                sourceBitmap.getWidth(),
                                sourceBitmap.getHeight(),
                                matrix,
                                true
                        );

                        if (frame != sourceBitmap) {
                            sourceBitmap.recycle();
                        }

                        if (leftEye != null && rightEye != null) {
                            leftEye.setImageBitmap(frame);
                            rightEye.setImageBitmap(frame);
                        }
                    }

                    if (server != null) { server.publish(jpeg); }

                    frameCount++;

                    if (frameCount % 30 == 0) {
                        Log.i("GlassSender", "Frame processing: "
                                + (SystemClock.elapsedRealtime() - processingStarted) + " ms");
                    }

                    if (frameCount == 1 || frameCount % 30 == 0)
                        report("CAMERA LIVE | 640x480 | frame " + frameCount
                                + "\nHTTP port " + StreamServer.STREAM_PORT + " | /frames or /stream.mjpg");

                } catch (Exception e) {
                    stopCamera();
                    report("Frame error: " + e);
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
        if (camera != null) {
            try {
                camera.setPreviewCallback(null);
                camera.stopPreview();
            } catch (Exception ignored) {
            }
            camera.release();
            camera = null;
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