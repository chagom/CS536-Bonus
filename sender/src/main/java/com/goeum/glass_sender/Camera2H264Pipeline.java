package com.goeum.glass_sender;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.ImageFormat;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.CaptureResult;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.util.Log;
import android.util.Range;
import android.util.Size;
import android.view.Surface;

import java.io.Closeable;
import java.io.IOException;
import java.util.Arrays;

import android.media.MediaCodec;
import android.media.MediaFormat;
import android.graphics.ImageFormat;
import android.graphics.Rect;
import android.graphics.YuvImage;
import android.media.Image;
import android.media.ImageReader;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.nio.ByteBuffer;

import android.hardware.camera2.TotalCaptureResult;

public final class Camera2H264Pipeline implements Closeable {
    public interface PreviewListener {
        void onPreviewJpeg(byte[] jpeg);
    }

    /** Receives a full-resolution JPEG, or null when stills are unavailable. */
    public interface StillListener {
        void onStill(byte[] jpeg);
    }

    private final int previewFrameInterval;
    private final int previewJpegQuality;
    private final PreviewListener previewListener;

    private ImageReader imageReader;

    // Full-sensor JPEG stills for the assistant; null when the device cannot add the stream.
    private ImageReader stillReader;
    private final List<StillListener> pendingStills = new ArrayList<>();
    private int autoFocusMode = CaptureRequest.CONTROL_AF_MODE_OFF;

    // Digital zoom: the part of the sensor sent as video and stills (null = whole sensor).
    private Rect activeArray;
    private Rect cropRegion;
    private int cropGeneration;
    // Sensor time (us) of the first frame with the newest crop; the encoder keeps it as pts.
    private volatile long cropAppliedUs = -1;
    // Counts the frames the camera delivers and notes when a new crop takes effect.
    private final CameraCaptureSession.CaptureCallback frameCounter =
            new CameraCaptureSession.CaptureCallback() {
        @Override
        public void onCaptureCompleted(CameraCaptureSession session, CaptureRequest request,
                                       TotalCaptureResult result) {
            StreamStats.cameraFrame();
            Long sensorNs = result.get(CaptureResult.SENSOR_TIMESTAMP);

            if (cropAppliedUs < 0 && sensorNs != null
                    && Integer.valueOf(cropGeneration).equals(request.getTag())) {
                // The sensor counts sleep time (boot clock); encoder pts do not (monotonic).
                long boot = SystemClock.elapsedRealtimeNanos(), mono = System.nanoTime();

                if (Math.abs(sensorNs - boot) < Math.abs(sensorNs - mono))
                    sensorNs -= boot - mono;

                cropAppliedUs = sensorNs / 1000;
            }
        }
    };
    private CaptureRequest.Builder repeatingRequest;
    private long previewFrameCount;

    private static final String TAG = "Camera2H264Pipeline";

    private final Context context;
    private final int width;
    private final int height;
    private final int frameRate;
    private final int bitRate;
    private String codec = MediaFormat.MIMETYPE_VIDEO_AVC;
    private final SurfaceH264Encoder.Listener listener;

    private HandlerThread cameraThread;
    private Handler cameraHandler;
    private CameraDevice cameraDevice;
    private CameraCaptureSession captureSession;
    private SurfaceH264Encoder encoder;

    private volatile boolean closed;

    public Camera2H264Pipeline(Context context, int width, int height, int frameRate, int bitRate,
                               int previewFrameInterval, int previewJpegQuality,
                               SurfaceH264Encoder.Listener listener,
                               PreviewListener previewListener) {
        this.context = context;
        this.width = width;
        this.height = height;
        this.frameRate = frameRate;
        this.bitRate = bitRate;
        this.previewFrameInterval = previewFrameInterval;
        this.previewJpegQuality = previewJpegQuality;
        this.listener = listener;
        this.previewListener = previewListener;
    }

    /** video/avc (default) or video/hevc; before start(). */
    public void setCodec(String mime) {
        codec = mime;
    }

    @SuppressLint("MissingPermission")
    public void start() throws IOException {
        cameraThread = new HandlerThread("camera2-h264");
        cameraThread.start();
        cameraHandler = new Handler(cameraThread.getLooper());

        encoder = new SurfaceH264Encoder(codec, width, height, frameRate, bitRate, listener);
        // Small preview: a full-size YUV output beside the encoder slows the camera at 1920x1440.
        imageReader = ImageReader.newInstance(640, 480, ImageFormat.YUV_420_888, 2);
        imageReader.setOnImageAvailableListener(this::handlePreviewImage, cameraHandler);

        CameraManager manager = (CameraManager) context.getSystemService(Context.CAMERA_SERVICE);
        String cameraId = findCameraId(manager);
        CameraCharacteristics characteristics;

        try {
            characteristics = manager.getCameraCharacteristics(cameraId);
        } catch (Exception error) {
            throw new IOException("Unable to read Camera2 characteristics", error);
        }

        verifySize(characteristics);
        activeArray = characteristics.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
        Log.i(TAG, "Sensor active array: " + activeArray + ", stream " + width + "x" + height
                + " at " + bitRate / 1000 + " kbps");

        Range<Integer> fpsRange = chooseFpsRange(characteristics);
        autoFocusMode = chooseAutoFocusMode(characteristics);
        Size stillSize = chooseStillSize(characteristics);

        if (stillSize != null) {
            stillReader = ImageReader.newInstance(stillSize.getWidth(), stillSize.getHeight(),
                    ImageFormat.JPEG, 2);
            stillReader.setOnImageAvailableListener(this::handleStillImage, cameraHandler);
            Log.i(TAG, "Still capture size " + stillSize);
        }

        Log.i(TAG, "Opening camera " + cameraId + " | FPS range " + fpsRange);

        try {
            manager.openCamera(cameraId, new CameraDevice.StateCallback() {
                @Override
                public void onOpened(CameraDevice device) {
                    if (closed) {
                        device.close();
                        return;
                    }

                    cameraDevice = device;
                    createSession(device, fpsRange, autoFocusMode, stillReader != null);
                }

                @Override
                public void onDisconnected(CameraDevice device) {
                    Log.w(TAG, "Camera disconnected");
                    device.close();
                    cameraDevice = null;
                }

                @Override
                public void onError(CameraDevice device, int error) {
                    Log.e(TAG, "Camera error " + error);
                    device.close();
                    cameraDevice = null;
                }
            }, cameraHandler);
        } catch (Exception error) {
            throw new IOException("Unable to open Camera2 camera", error);
        }
    }

    private String findCameraId(CameraManager manager) throws IOException {
        try {
            String[] ids = manager.getCameraIdList();

            for (String id : ids) {
                if ("0".equals(id)) {
                    return id;
                }
            }

            if (ids.length == 0) {
                throw new IOException("No Camera2 cameras found");
            }

            return ids[0];
        } catch (Exception error) {
            throw new IOException("Unable to list Camera2 cameras", error);
        }
    }

    private void verifySize(CameraCharacteristics characteristics) throws IOException {
        Integer hardwareLevel =
                characteristics.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL);

        Log.i(TAG, "Camera2 hardware level: " + hardwareLevel);

        StreamConfigurationMap map =
                characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);

        if (map == null) {
            throw new IOException("Camera2 stream configuration unavailable");
        }

        Size[] encoderSizes = map.getOutputSizes(MediaCodec.class);

        if (encoderSizes == null || encoderSizes.length == 0) {
            throw new IOException("Camera2 MediaCodec Surface output is not supported");
        }

        boolean supported = false;

        for (Size size : encoderSizes) {
            Log.i(TAG, "MediaCodec output size: "
                    + size.getWidth() + "x" + size.getHeight());

            if (size.getWidth() == width && size.getHeight() == height) {
                supported = true;
            }
        }

        if (!supported) {
            throw new IOException(
                    "Camera2 MediaCodec output does not support "
                            + width + "x" + height
            );
        }
    }

    private Range<Integer> chooseFpsRange(CameraCharacteristics characteristics) {
        Range<Integer>[] ranges =
                characteristics.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);

        if (ranges == null || ranges.length == 0) {
            return null;
        }

        for (Range<Integer> range : ranges) {
            if (range.getLower() == frameRate && range.getUpper() == frameRate) {
                return range;
            }
        }

        for (Range<Integer> range : ranges) {
            if (range.contains(frameRate)) {
                return range;
            }
        }

        return ranges[0];
    }

    private int chooseAutoFocusMode(CameraCharacteristics characteristics) {
        int[] modes = characteristics.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES);

        if (modes != null) {
            for (int mode : modes) {
                if (mode == CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO) {
                    return mode;
                }
            }
        }

        Log.w(TAG, "Continuous video autofocus is unavailable; using AF mode off");
        return CaptureRequest.CONTROL_AF_MODE_OFF;
    }

    /** Zooms into part of the sensor (0..1, before rotation), keeping its aspect ratio. */
    public void setCrop(float zoom, float centerX, float centerY) {
        Handler handler = cameraHandler;

        if (handler == null) return;

        cropAppliedUs = -1;
        handler.post(() -> {
            Rect array = activeArray;

            if (array == null) return;

            float clampedZoom = Math.max(1f, zoom);

            // Keep the window's edges even and on the sensor, or the camera stops.
            int cropWidth = ((int) (array.width() / clampedZoom)) & ~1;
            int cropHeight = ((int) (array.height() / clampedZoom)) & ~1;
            int left = Math.round(centerX * array.width() - cropWidth / 2f);
            int top = Math.round(centerY * array.height() - cropHeight / 2f);

            left = Math.max(0, Math.min(array.width() - cropWidth, left)) & ~1;
            top = Math.max(0, Math.min(array.height() - cropHeight, top)) & ~1;
            cropRegion = clampedZoom <= 1f ? null : new Rect(array.left + left, array.top + top,
                    array.left + left + cropWidth, array.top + top + cropHeight);
            Log.i(TAG, "Crop region "
                    + (cropRegion == null ? "full sensor" : cropRegion.toShortString()));

            CameraCaptureSession session = captureSession;
            CaptureRequest.Builder request = repeatingRequest;

            if (session == null || request == null || closed) return;

            try {
                request.set(CaptureRequest.SCALER_CROP_REGION,
                        cropRegion != null ? cropRegion : array);
                request.setTag(++cropGeneration);
                session.setRepeatingRequest(request.build(), frameCounter, handler);
            } catch (Exception error) {
                Log.e(TAG, "Unable to apply crop region", error);
            }
        });
    }

    /** Sensor time (us) of the first frame with the last crop; waits, -1 if it never came. */
    public long cropAppliedUs(long timeoutMs) throws InterruptedException {
        long end = System.currentTimeMillis() + timeoutMs;

        while (cropAppliedUs < 0 && System.currentTimeMillis() < end) Thread.sleep(10);

        return cropAppliedUs;
    }

    /** Largest JPEG size with the stream's aspect ratio, so stream coordinates map onto it. */
    private Size chooseStillSize(CameraCharacteristics characteristics) {
        StreamConfigurationMap map =
                characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
        Size[] sizes = map == null ? null : map.getOutputSizes(ImageFormat.JPEG);

        if (sizes == null) return null;

        Size best = null;

        for (Size size : sizes) {
            boolean sameAspect = (long) size.getWidth() * height == (long) size.getHeight() * width;

            if (sameAspect && (best == null
                    || (long) size.getWidth() * size.getHeight()
                    > (long) best.getWidth() * best.getHeight())) {
                best = size;
            }
        }

        return best;
    }

    /** Captures one full-resolution JPEG without interrupting the video stream. */
    public void captureStill(StillListener stillListener) {
        Handler handler = cameraHandler;

        if (handler == null) {
            stillListener.onStill(null);
            return;
        }

        handler.post(() -> {
            CameraCaptureSession session = captureSession;
            CameraDevice device = cameraDevice;

            if (closed || session == null || device == null || stillReader == null) {
                stillListener.onStill(null);
                return;
            }

            boolean alreadyCapturing = !pendingStills.isEmpty();
            pendingStills.add(stillListener);

            if (alreadyCapturing) return;

            try {
                CaptureRequest.Builder request =
                        device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE);
                request.addTarget(stillReader.getSurface());
                request.addTarget(encoder.getInputSurface());

                request.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO);
                request.set(CaptureRequest.CONTROL_AF_MODE, autoFocusMode);
                request.set(CaptureRequest.JPEG_QUALITY, (byte) 90);

                // Keep sensor orientation so the still lines up with the unrotated stream frames.
                request.set(CaptureRequest.JPEG_ORIENTATION, 0);

                if (cropRegion != null) request.set(CaptureRequest.SCALER_CROP_REGION, cropRegion);

                StreamStats.still("requested");
                session.capture(request.build(), null, handler);
            } catch (Exception error) {
                Log.e(TAG, "Still capture failed", error);
                deliverStill(null);
            }
        });
    }

    private void handleStillImage(ImageReader reader) {
        Image image = reader.acquireLatestImage();

        if (image == null) return;

        try {
            ByteBuffer buffer = image.getPlanes()[0].getBuffer();
            byte[] jpeg = new byte[buffer.remaining()];

            buffer.get(jpeg);
            deliverStill(jpeg);
        } finally {
            image.close();
        }
    }

    private void deliverStill(byte[] jpeg) {
        StreamStats.still(jpeg == null ? "failed" : "delivered");
        List<StillListener> listeners = new ArrayList<>(pendingStills);
        pendingStills.clear();

        for (StillListener stillListener : listeners) stillListener.onStill(jpeg);
    }

    private void createSession(CameraDevice device, Range<Integer> fpsRange, int autoFocusMode,
                               boolean withStill) {
        try {
            Surface encoderSurface = encoder.getInputSurface();
            Surface imageSurface = imageReader.getSurface();
            List<Surface> outputs = new ArrayList<>(Arrays.asList(imageSurface, encoderSurface));

            if (withStill) outputs.add(stillReader.getSurface());

            device.createCaptureSession(
                    outputs,
                    new CameraCaptureSession.StateCallback() {
                        @Override
                        public void onConfigured(CameraCaptureSession session) {
                            if (closed) {
                                session.close();
                                return;
                            }

                            captureSession = session;

                            try {
                                CaptureRequest.Builder request =
                                        device.createCaptureRequest(CameraDevice.TEMPLATE_RECORD);

                                request.addTarget(imageSurface);
                                request.addTarget(encoderSurface);
                                request.set(CaptureRequest.CONTROL_MODE,
                                        CaptureRequest.CONTROL_MODE_AUTO);
                                request.set(CaptureRequest.CONTROL_AF_MODE, autoFocusMode);
                                request.set(CaptureRequest.CONTROL_AE_ANTIBANDING_MODE,
                                        CaptureRequest.CONTROL_AE_ANTIBANDING_MODE_60HZ);

                                if (fpsRange != null) {
                                    request.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE,
                                            fpsRange);
                                }

                                if (cropRegion != null) {
                                    request.set(CaptureRequest.SCALER_CROP_REGION, cropRegion);
                                }

                                repeatingRequest = request;
                                session.setRepeatingRequest(request.build(), frameCounter,
                                        cameraHandler);
                                Log.i(TAG, "Camera2 Surface streaming started | AF mode "
                                        + autoFocusMode);
                            } catch (Exception error) {
                                Log.e(TAG, "Unable to start Camera2 capture", error);
                            }
                        }

                        @Override
                        public void onConfigureFailed(CameraCaptureSession session) {
                            if (withStill && !closed) {
                                // Some devices cannot add a full-size JPEG stream; keep video.
                                Log.w(TAG, "Session with stills failed; retrying video only");
                                stillReader.close();
                                stillReader = null;
                                createSession(device, fpsRange, autoFocusMode, false);
                                return;
                            }

                            Log.e(TAG, "Camera2 session configuration failed");
                        }
                    },
                    cameraHandler
            );
        } catch (Exception error) {
            Log.e(TAG, "Unable to create Camera2 session", error);
        }
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }

        closed = true;

        if (captureSession != null) {
            try {
                captureSession.stopRepeating();
            } catch (Exception ignored) {
            }

            captureSession.close();
            captureSession = null;
        }

        if (cameraDevice != null) {
            cameraDevice.close();
            cameraDevice = null;
        }

        if (imageReader != null) {
            imageReader.close();
            imageReader = null;
        }

        if (stillReader != null) {
            stillReader.close();
            stillReader = null;
        }

        if (encoder != null) {
            encoder.close();
            encoder = null;
        }

        if (cameraThread != null) {
            cameraThread.quitSafely();

            if (Thread.currentThread() != cameraThread) {
                try {
                    cameraThread.join(500);
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                }
            }

            cameraThread = null;
            cameraHandler = null;
        }

        Log.i(TAG, "Stopped");
    }

    private void handlePreviewImage(ImageReader reader) {
        Image image = reader.acquireLatestImage();

        if (image == null) {
            return;
        }

        try {
            previewFrameCount++;

            if (previewFrameCount % previewFrameInterval != 0) {
                return;
            }

            byte[] nv21 = yuv420ToNv21(image);
            ByteArrayOutputStream output = new ByteArrayOutputStream();

            int w = image.getWidth(), h = image.getHeight();
            boolean compressed = new YuvImage(nv21, ImageFormat.NV21, w, h, null)
                    .compressToJpeg(new Rect(0, 0, w, h), previewJpegQuality, output);

            if (compressed && previewListener != null) {
                previewListener.onPreviewJpeg(output.toByteArray());
            }
        } catch (Exception error) {
            Log.e(TAG, "Preview conversion failed", error);
        } finally {
            image.close();
        }
    }

    private static byte[] yuv420ToNv21(Image image) {
        int width = image.getWidth();
        int height = image.getHeight();
        byte[] nv21 = new byte[width * height * 3 / 2];
        Image.Plane[] planes = image.getPlanes();

        ByteBuffer yBuffer = planes[0].getBuffer();
        int yBase = yBuffer.position();
        int yRowStride = planes[0].getRowStride();
        int yPixelStride = planes[0].getPixelStride();
        int outputIndex = 0;

        for (int row = 0; row < height; row++) {
            for (int column = 0; column < width; column++) {
                nv21[outputIndex++] =
                        yBuffer.get(yBase + row * yRowStride + column * yPixelStride);
            }
        }

        ByteBuffer uBuffer = planes[1].getBuffer();
        ByteBuffer vBuffer = planes[2].getBuffer();
        int uBase = uBuffer.position();
        int vBase = vBuffer.position();
        int uRowStride = planes[1].getRowStride();
        int vRowStride = planes[2].getRowStride();
        int uPixelStride = planes[1].getPixelStride();
        int vPixelStride = planes[2].getPixelStride();

        for (int row = 0; row < height / 2; row++) {
            for (int column = 0; column < width / 2; column++) {
                nv21[outputIndex++] =
                        vBuffer.get(vBase + row * vRowStride + column * vPixelStride);
                nv21[outputIndex++] =
                        uBuffer.get(uBase + row * uRowStride + column * uPixelStride);
            }
        }

        return nv21;
    }
}
