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

public class MainActivity extends AppCompatActivity implements SurfaceHolder.Callback {
    private boolean resumed;
    private TextView status;

    private Camera camera;
    private SurfaceView preview;
    private StreamServer server;
    private long lastFrame, frameCount;


    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        status = findViewById(R.id.status);
        preview = findViewById(R.id.preview);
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
            camera.setPreviewDisplay(preview.getHolder());
            server = new StreamServer();
            server.start();
            frameCount = 0;
            lastFrame = 0;
            camera.setPreviewCallback((data, source) -> {

                long now = SystemClock.elapsedRealtime();
                if (now - lastFrame < 100)
                    return;
                lastFrame = now;

                try {
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    if (!new YuvImage(data, ImageFormat.NV21, 640, 480, null)
                            .compressToJpeg(new Rect(0, 0, 640, 480), 70, out))
                        throw new IOException("JPEG encoding failed");

                    if (server != null) server.publish(out.toByteArray());

                    frameCount++;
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
        status.setText(message);
        Log.i("GlassSender", message);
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