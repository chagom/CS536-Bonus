package com.goeum.glass_sender;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.ImageFormat;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Log;
import android.util.Range;
import android.util.Size;
import android.view.Surface;

import java.io.Closeable;
import java.io.IOException;
import java.util.Arrays;

import android.media.MediaCodec;
import android.graphics.ImageFormat;
import android.graphics.Rect;
import android.graphics.YuvImage;
import android.media.Image;
import android.media.ImageReader;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;

public final class Camera2H264Pipeline implements Closeable {
    public interface PreviewListener {
        void onPreviewJpeg(byte[] jpeg);
    }

    private final int previewFrameInterval;
    private final int previewJpegQuality;
    private final PreviewListener previewListener;

    private ImageReader imageReader;
    private long previewFrameCount;
    private static final String TAG = "Camera2H264Pipeline";

    private final Context context;
    private final int width;
    private final int height;
    private final int frameRate;
    private final int bitRate;
    private final SurfaceH264Encoder.Listener listener;

    private HandlerThread cameraThread;
    private Handler cameraHandler;
    private CameraDevice cameraDevice;
    private CameraCaptureSession captureSession;
    private SurfaceH264Encoder encoder;
    private volatile boolean closed;

    public Camera2H264Pipeline(Context context, int width, int height, int frameRate, int bitRate,
                               int previewFrameInterval, int previewJpegQuality,
                               SurfaceH264Encoder.Listener listener, PreviewListener previewListener) {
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

    @SuppressLint("MissingPermission")
    public void start() throws IOException {
        cameraThread = new HandlerThread("camera2-h264");
        cameraThread.start();
        cameraHandler = new Handler(cameraThread.getLooper());

        encoder = new SurfaceH264Encoder(width, height, frameRate, bitRate, listener);
        imageReader = ImageReader.newInstance(width, height, ImageFormat.YUV_420_888, 2);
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
        Range<Integer> fpsRange = chooseFpsRange(characteristics);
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
                    createSession(device, fpsRange);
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

    private void createSession(CameraDevice device, Range<Integer> fpsRange) {
        try {
            Surface encoderSurface = encoder.getInputSurface();
            Surface imageSurface = imageReader.getSurface();

            device.createCaptureSession(
                    Arrays.asList(imageSurface, encoderSurface),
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
                                request.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO);
                                request.set(CaptureRequest.CONTROL_AE_ANTIBANDING_MODE,
                                        CaptureRequest.CONTROL_AE_ANTIBANDING_MODE_60HZ);

                                if (fpsRange != null) {
                                    request.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fpsRange);
                                }

                                session.setRepeatingRequest(request.build(), null, cameraHandler);
                                Log.i(TAG, "Camera2 Surface streaming started");
                            } catch (Exception error) {
                                Log.e(TAG, "Unable to start Camera2 capture", error);
                            }
                        }

                        @Override
                        public void onConfigureFailed(CameraCaptureSession session) {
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

            boolean compressed = new YuvImage(nv21, ImageFormat.NV21, width, height, null)
                    .compressToJpeg(new Rect(0, 0, width, height), previewJpegQuality, output);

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