package com.goeum.glass_sender;

import android.Manifest;
import android.content.Intent;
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
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.FrameLayout;

import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaFormat;
import android.media.MediaCodec;

import android.view.Surface;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.MotionEvent;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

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

    private AgentAvatarView leftAgent;
    private AgentAvatarView rightAgent;

    private AlignmentOverlayView leftAlignment;
    private AlignmentOverlayView rightAlignment;

    private static final String DISPLAY_PREFS = "display_mode";

    private AgentGuidanceServer agentGuidanceServer;

    private final GlassesMic glassesMic = new GlassesMic();
    private final BlockingQueue<byte[]> tapAnswers =
            new ArrayBlockingQueue<>(1);
    private final AtomicBoolean micBusy =
            new AtomicBoolean();

    private long touchDownMs;
    private float touchDownX, touchDownY;

    private int streamWidth;
    private int streamHeight;
    private int streamFps;
    private int streamBitrate;
    private boolean streamHevc;

    private int previewJpegQuality;
    private int previewFrameInterval;
    private int videoRotation;

    private volatile Camera2H264Pipeline x3Pipeline;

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
            int[] size = streamSize();
            streamWidth = size[0];
            streamHeight = size[1];
            streamFps = 30;

            streamHevc = "hevc".equals(kept("stream_codec", "avc"));

            // 8 Mbps at 1280x960, scaled by pixels, 60% of that for H.265, unless
            // stream_bitrate is set.
            streamBitrate = (int) Math.min(20_000_000L,
                    8_000_000L * streamWidth * streamHeight / (1280 * 960));

            if (streamHevc) streamBitrate = streamBitrate * 3 / 5;

            try {
                streamBitrate = Integer.parseInt(kept("stream_bitrate",
                        String.valueOf(streamBitrate)));
            } catch (NumberFormatException ignored) {
            }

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

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

//        logAvcEncoders();
        configureDevice();

        if (keepsX3StreamAlive()) {
            startStreamingKeepAlive();
        }

        status = findViewById(R.id.status);
        preview = findViewById(R.id.preview);

        if (isX3Pro()) {setupX3StereoPreview();}

        if (isX3Pro()) {
            try {
                agentGuidanceServer = new AgentGuidanceServer(command -> runOnUiThread(() -> {
                    if (leftAgent != null) leftAgent.showAgent(command.level, command.message);

                    if (rightAgent != null) rightAgent.showAgent(command.level, command.message);
                }));
                agentGuidanceServer.setSnapshotProvider(this::takeX3Snapshot);
                agentGuidanceServer.setCameraControl(this::configureX3Camera);
                agentGuidanceServer.setDisplayControl(this::handleDisplayCommand);
                agentGuidanceServer.setAudioControl(new AgentGuidanceServer.AudioControl() {
                    @Override
                    public byte[] listenNow() {
                        return recordWithNote(3000, 800, 8000);
                    }

                    @Override
                    public byte[] awaitTapAnswer(long timeoutMs) {
                        try {
                            return tapAnswers.poll(timeoutMs,
                                    TimeUnit.MILLISECONDS);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            return null;
                        }
                    }
                });
                agentGuidanceServer.start();
            } catch (Exception error) {
                Log.e("AgentGuidanceServer", "Unable to start", error);
            }
        }

        preview.getHolder().addCallback(this);
        applyWifiDirect(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        applyWifiDirect(intent);
    }

    /** A launch extra kept for later starts; "default" clears it. */
    private String kept(String key, String fallback) {
        SharedPreferences prefs = getSharedPreferences(CAMERA_PREFS, MODE_PRIVATE);
        String extra = getIntent().getStringExtra(key);

        if ("default".equals(extra)) prefs.edit().remove(key).apply();
        else if (extra != null && extra.matches("[0-9a-z]+"))
            prefs.edit().putString(key, extra).apply();

        return prefs.getString(key, fallback);
    }

    /** Launch extra stream_size=WxH, 4:3 like 1920x1440. */
    private int[] streamSize() {
        String[] parts = kept("stream_size", "1280x960").split("x");

        try {
            return new int[]{Integer.parseInt(parts[0]), Integer.parseInt(parts[1])};
        } catch (RuntimeException error) {
            return new int[]{1280, 960};
        }
    }

    /** Launch extras: p2p_name + p2p_pass start a Wi-Fi Direct group, p2p_off removes it. */
    private void applyWifiDirect(Intent intent) {
        if (intent.getBooleanExtra("p2p_off", false)) {
            WifiDirectGroup.stop(this);
        } else if (intent.hasExtra("p2p_pass")) {
            WifiDirectGroup.start(this, intent.getStringExtra("p2p_name"),
                    intent.getStringExtra("p2p_pass"),
                    intent.getIntExtra("p2p_band", 2));
        }
    }

    @Override
    protected void onPause() {
        resumed = false;

        if (keepsX3StreamAlive()) {
            Log.i("GlassSender", "Activity paused; keeping X3 stream active");
        } else {
            stopCamera();
        }

        super.onPause();
    }

    @Override
    public void onResume() {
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

        // Split the display into left and right eye regions.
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

//        leftEye.setBackgroundColor(Color.RED);
//        rightEye.setBackgroundColor(Color.BLUE);

        leftEye.setScaleType(ImageView.ScaleType.CENTER_CROP);
        rightEye.setScaleType(ImageView.ScaleType.CENTER_CROP);

        LinearLayout.LayoutParams eyeParams =
                new LinearLayout.LayoutParams(
                        0,
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        1f
                );

        FrameLayout leftContainer = new FrameLayout(this);
        FrameLayout rightContainer = new FrameLayout(this);

        leftAgent = new AgentAvatarView(this);
        rightAgent = new AgentAvatarView(this);
        leftContainer.addView(leftEye, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        leftContainer.addView(leftAgent, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        rightContainer.addView(rightEye, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        rightContainer.addView(rightAgent, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        leftAlignment = new AlignmentOverlayView(this);
        rightAlignment = new AlignmentOverlayView(this);
        leftContainer.addView(leftAlignment, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        rightContainer.addView(rightAlignment, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        applyDisplayMode(getSharedPreferences(DISPLAY_PREFS, MODE_PRIVATE)
                .getString("mode", "overlay"));

        eyeRow.addView(leftContainer, eyeParams);
        eyeRow.addView(rightContainer,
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

        if (source == null) {throw new IOException("JPEG decode failed");}

        Matrix matrix = new Matrix();
        matrix.postRotate(90);

        Bitmap rotated = Bitmap.createBitmap(source, 0, 0, source.getWidth(), source.getHeight(),
                matrix, true);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        boolean success = rotated.compress(Bitmap.CompressFormat.JPEG, 70, output);

        if (rotated != source) {rotated.recycle();}

        source.recycle();

        if (!success) {throw new IOException("JPEG rotation failed");}

        return output.toByteArray();
    }

    private static final String CAMERA_PREFS = "camera_view";

    /** Commands from the phone: /display, /calib, /overlay, /parts (0..1 per eye). */
    private String handleDisplayCommand(String path, Map<String, String> query) {
        try {
            switch (path) {
                case "/display": {
                    String mode = query.getOrDefault("mode", "overlay");

                    if (!mode.equals("overlay") && !mode.equals("video"))
                        return "mode must be overlay or video";

                    getSharedPreferences(DISPLAY_PREFS, MODE_PRIVATE).edit().putString("mode",
                            mode).apply();
                    runOnUiThread(() -> applyDisplayMode(mode));
                    return "display " + mode;
                }
                case "/calib": {
                    if (query.containsKey("hide")) {
                        runOnUiThread(() -> showCross(null, null));
                        return "cross hidden";
                    }

                    String eye = query.getOrDefault("eye", "left");
                    float[] point = {Float.parseFloat(query.get("x")),
                            Float.parseFloat(query.get("y"))};
                    runOnUiThread(() -> showCross(eye, point));
                    return "cross " + eye + " " + point[0] + "," + point[1];
                }
                case "/overlay": {
                    float[] left = query.containsKey("clear") ? null : floats(query.get("left"));
                    float[] right = query.containsKey("clear") ? null : floats(query.get("right"));

                    // Optional yellow hint box per eye; absent means none.
                    float[] hintLeft =
                            query.containsKey("clear") ? null : floats(query.get("hintLeft"));
                    float[] hintRight =
                            query.containsKey("clear") ? null : floats(query.get("hintRight"));
                    runOnUiThread(() -> {
                        if (leftAlignment != null) {
                            leftAlignment.setBoard(left);
                            leftAlignment.setHint(hintLeft);
                        }

                        if (rightAlignment != null) {
                            rightAlignment.setBoard(right);
                            rightAlignment.setHint(hintRight);
                        }
                    });
                    return "ok";
                }
                case "/parts": {
                    String list = query.getOrDefault("list", "");
                    String[] lines = list.isEmpty() ? null : list.split("\n");
                    runOnUiThread(() -> {
                        if (leftAlignment != null) leftAlignment.setParts(lines);

                        if (rightAlignment != null) rightAlignment.setParts(lines);
                    });
                    return "ok";
                }
                default:
                    return "unknown " + path;
            }
        } catch (RuntimeException error) {
            return "bad request: " + error.getMessage();
        }
    }

    private static float[] floats(String csv) {
        if (csv == null || csv.isEmpty()) return null;

        String[] parts = csv.split(",");
        float[] values = new float[parts.length];

        for (int i = 0; i < parts.length; i++) values[i] = Float.parseFloat(parts[i]);

        return values;
    }

    private void applyDisplayMode(String mode) {
        int visibility = "video".equals(mode) ? View.VISIBLE : View.INVISIBLE;

        if (leftEye != null) leftEye.setVisibility(visibility);

        if (rightEye != null) rightEye.setVisibility(visibility);
    }

    private void showCross(String eye, float[] point) {
        if (leftAlignment != null)
            leftAlignment.setCross("left".equals(eye) || "both".equals(eye) ? point : null);

        if (rightAlignment != null)
            rightAlignment.setCross("right".equals(eye) || "both".equals(eye) ? point : null);
    }

    /** GET /camera?zoom=2&down=0.5&right=0 sets the digital zoom; saved on the glasses. */
    private String configureX3Camera(Map<String, String> query) {
        SharedPreferences prefs = getSharedPreferences(CAMERA_PREFS, MODE_PRIVATE);
        SharedPreferences.Editor editor = prefs.edit();

        try {
            for (String key : new String[]{"zoom", "down", "right"}) {
                if (query.containsKey(key)) editor.putFloat(key, Float.parseFloat(query.get(key)));
            }
        } catch (NumberFormatException error) {
            return "Numbers only: zoom (>=1), down and right (-1..1)";
        }

        editor.apply();
        applyCameraView();
        String reply = String.format(Locale.US, "zoom=%.2f down=%.2f right=%.2f",
                prefs.getFloat("zoom", 1f), prefs.getFloat("down", 0f),
                prefs.getFloat("right", 0f));
        Camera2H264Pipeline pipeline = x3Pipeline;

        // The phone skips frames older than this, so the old window is not mapped as the new.
        try {
            long since = pipeline == null ? -1 : pipeline.cropAppliedUs(1000);
            if (since >= 0) reply += " since_us=" + since;
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }

        return reply;
    }

    private void applyCameraView() {
        Camera2H264Pipeline pipeline = x3Pipeline;

        if (pipeline == null) return;

        SharedPreferences prefs = getSharedPreferences(CAMERA_PREFS, MODE_PRIVATE);
        float zoom = Math.max(1f, prefs.getFloat("zoom", 1f));
        float down = Math.max(-1f, Math.min(1f, prefs.getFloat("down", 0f)));
        float right = Math.max(-1f, Math.min(1f, prefs.getFloat("right", 0f)));
        float travel = (1f - 1f / zoom) / 2f;

        // The sensor is rotated: "down" is sensor +x, "right" is sensor -y.
        float centerX, centerY;

        if (videoRotation == 90) {
            centerX = .5f + down * travel;
            centerY = .5f - right * travel;
        } else {
            centerX = .5f + right * travel;
            centerY = .5f + down * travel;
        }

        pipeline.setCrop(zoom, centerX, centerY);
    }

    /** Called on a server thread; blocks until the camera delivers a full-resolution still. */
    private byte[] takeX3Snapshot(long timeoutMs) {
        Camera2H264Pipeline pipeline = x3Pipeline;

        if (pipeline == null) return null;

        CompletableFuture<byte[]> still =
                new CompletableFuture<>();
        pipeline.captureStill(still::complete);

        try {
            return still.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (Exception error) {
            Log.w("GlassSender", "Snapshot timed out", error);
            return null;
        }
    }

    private void startX3Camera2() {
        if (x3Pipeline != null) {
            return;
        }

        try {
            startStreamingKeepAlive();
            h264server = new H264StreamServer(
                    getGlassName(),
                    streamWidth,
                    streamHeight,
                    videoRotation
            );
            h264server.setVideoCodec(streamHevc ? "hevc" : "avc");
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
                                        "CAMERA2 " + (streamHevc ? "H.265" : "H.264") + " LIVE | "
                                                + streamWidth + "x" + streamHeight
                                                + " | frame " + frameCount
                                                + "\nVideo port " + H264StreamServer.PORT +
                                                (streamHevc ? " | /h265" : " | /h264")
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

            x3Pipeline.setCodec(streamHevc ? MediaFormat.MIMETYPE_VIDEO_HEVC
                    : MediaFormat.MIMETYPE_VIDEO_AVC);
            x3Pipeline.start();
            applyCameraView();
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            report("Opening Camera2 direct encoder");
        } catch (Exception error) {
            stopCamera();
            report("Camera2 start failed: " + error);
        }
    }

    private void startCamera() {
        boolean canStartWhilePaused = keepsX3StreamAlive();

        if ((!resumed && !canStartWhilePaused) || !preview.getHolder().getSurface().isValid()) {
            return;
        }

        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.CAMERA,
                    Manifest.permission.RECORD_AUDIO}, 1);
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

            List<String> antibandingModes = p.getSupportedAntibanding();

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

                            boolean compressed = new YuvImage(data, ImageFormat.NV21, streamWidth,
                                    streamHeight, null)
                                    .compressToJpeg(new Rect(0, 0, streamWidth, streamHeight),
                                            previewJpegQuality, previewOutput);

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
                                    sourceBitmap.getWidth(), sourceBitmap.getHeight(), matrix,
                                    true);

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
                                    sourceBitmap.getWidth(), sourceBitmap.getHeight(), matrix,
                                    true);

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
                            report("H.264 CAMERA LIVE | " + streamWidth + "x" + streamHeight +
                                    " | frame " + frameCount
                                    + "\nH.264 port " + H264StreamServer.PORT + " | /h264");
                        } else {
                            report("JPEG CAMERA LIVE | " + streamWidth + "x" + streamHeight +
                                    " | frame " + frameCount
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

        stopStreamingKeepAlive();
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    // Tap to talk. The X3 touchpad's events are unknown yet, so keys and short touches both count.
    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        Log.i("GlassInput", "key up " + KeyEvent.keyCodeToString(keyCode)
                + " source " + event.getSource());

        if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER
                || keyCode == KeyEvent.KEYCODE_ENTER
                || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER
                || keyCode == KeyEvent.KEYCODE_BUTTON_A) {
            onTapToTalk();
            return true;
        }

        return super.onKeyUp(keyCode, event);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        noteTouch(event);
        return super.dispatchTouchEvent(event);
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent event) {
        noteTouch(event);
        return super.dispatchGenericMotionEvent(event);
    }

    private void noteTouch(MotionEvent event) {
        int action = event.getActionMasked();

        if (action == MotionEvent.ACTION_DOWN) {
            touchDownMs = event.getEventTime();
            touchDownX = event.getX();
            touchDownY = event.getY();
        } else if (action == MotionEvent.ACTION_UP) {
            long held = event.getEventTime() - touchDownMs;
            float moved = Math.abs(event.getX() - touchDownX) + Math.abs(event.getY() - touchDownY);

            Log.i("GlassInput",
                    "touch source " + event.getSource() + " held " + held + " ms moved " + moved);

            if (held < 350 && moved < 40)
                onTapToTalk();   // a tap, not a swipe
        }
    }

    private void onTapToTalk() {
        if (micBusy.get()) return;

        new Thread(() -> {
            byte[] wav = recordWithNote(4000, 900, 10000);

            if (wav == null) return;

            tapAnswers.clear();
            tapAnswers.offer(wav);
        }, "tap-to-talk").start();
    }

    private byte[] recordWithNote(long onsetMs, long endSilenceMs, long maxSpeechMs) {
        if (!micBusy.compareAndSet(false, true)) return null;

        try {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
                    PackageManager.PERMISSION_GRANTED) {
                Log.w("GlassesMic", "no mic permission");
                return null;
            }

            setMicNote("Listening…");
            byte[] wav = glassesMic.recordAnswer(onsetMs, endSilenceMs, maxSpeechMs);
            setMicNote(wav == null ? null : "Got it…");

            if (wav != null) {
                new Handler(Looper.getMainLooper())
                        .postDelayed(() -> setMicNote(null), 4000);
            }

            return wav;
        } finally {
            micBusy.set(false);
        }
    }

    private void setMicNote(String note) {
        runOnUiThread(() -> {
            if (leftAgent != null) leftAgent.setMicNote(note);

            if (rightAgent != null) rightAgent.setMicNote(note);
        });
    }

    @Override
    protected void onDestroy() {
        stopCamera();

        if (agentGuidanceServer != null) {
            agentGuidanceServer.close();
            agentGuidanceServer = null;
        }

        super.onDestroy();
    }

    @Override
    public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);

        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCamera();
        } else {
            report("Camera permission required...");
        }
    }

    /** The address to type into the phone app; it changes per network. */
    private static String wifiStreamUrl() {
        try {
            for (NetworkInterface network : Collections.list(
                    NetworkInterface.getNetworkInterfaces())) {
                if (!network.isUp() || !network.getName().startsWith("wlan")) continue;

                for (InetAddress address : Collections.list(
                        network.getInetAddresses())) {
                    if (address instanceof Inet4Address) {
                        return "http://" + address.getHostAddress() + ":" + H264StreamServer.PORT +
                                "/h264";
                    }
                }
            }
        } catch (Exception ignored) {
        }

        return "No Wi-Fi address";
    }

    private void report(String message) {
        status.setText(getGlassName() + " | " + wifiStreamUrl() + "\n" + message);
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
        if (keepsX3StreamAlive()) {
            Log.i("GlassSender", "Preview surface destroyed; keeping X3 stream active");
        } else {
            stopCamera();
        }
    }

    private boolean keepsX3StreamAlive() {
        return isX3Pro() && X3_MODE == X3PipelineMode.CAMERA2_H264;
    }

    private void startStreamingKeepAlive() {
        Intent serviceIntent = new Intent(this, StreamingKeepAliveService.class);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(serviceIntent);
        } else {
            startService(serviceIntent);
        }
    }

    private void stopStreamingKeepAlive() {
        stopService(new Intent(this, StreamingKeepAliveService.class));
    }
}
