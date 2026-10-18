package com.goeum.bonusglass;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import android.os.Build;
import android.os.Bundle;
import android.view.SurfaceView;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;

import android.graphics.Matrix;
import android.graphics.Matrix;
import android.graphics.RectF;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;

public class MainActivity extends AppCompatActivity {
    private volatile int connectionId = 0;
    private volatile HttpURLConnection connection;
    private volatile boolean frameBuffer;

    private EditText endpoint;
    private TextView status;
    private ImageView video;
    private TextView deviceName;
    private TextureView videoTexture;
    private volatile H264Decoder h264Decoder;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        endpoint = findViewById(R.id.endpoint);
        status = findViewById(R.id.status);
        video = findViewById(R.id.video);
        videoTexture = findViewById(R.id.videoTexture);
        deviceName = findViewById(R.id.deviceName);


        Button connectButton = findViewById(R.id.connectButton);
        Button disconnectButton = findViewById(R.id.disconnectButton);

        String savedEndpoint = getPreferences(0).getString("endpoint", "http://127.0.0.1:8080/frames");
        endpoint.setText(savedEndpoint);

        connectButton.setOnClickListener(view->connect());
        disconnectButton.setOnClickListener(view -> {
            disconnect();
            status.setText("Disconnected");
        });
    }

    @Override
    protected void onStop() {
        super.onStop();
        disconnect();
        status.setText("Paused: tap Connect to resume");
    }

    private void connect() {
        disconnect();

        final String address = endpoint.getText().toString().trim();
        final URL url;

        try {
            url = new URL(address);

            if (!url.getProtocol().equals("http") && !url.getProtocol().equals("https"))
                throw new IOException();
        } catch (Exception e) {
            status.setText("Enter a streaming url");
            return;
        }
        getPreferences(0).edit().putString("endpoint", address).apply();

        final int session = connectionId;
        status.setText("Connecting...");
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        if ("/h264".equals(url.getPath())) {
            video.setVisibility(View.GONE);
            videoTexture.setVisibility(View.VISIBLE);
            connectH264(url, session);
            return;
        }

        videoTexture.setVisibility(View.GONE);
        video.setVisibility(View.VISIBLE);

        new Thread(() -> {
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) url.openConnection();
                c.setConnectTimeout(5000);
                c.setReadTimeout(15000);

                // to distinguish the prev connection and the current one
                synchronized (this) {
                    if (connectionId != session) return;
                    connection = c;
                }

                if (c.getResponseCode() != 200)
                    throw new IOException("HTTP " + c.getResponseCode());

                if (!"application/x-glass-frames".equals(c.getContentType()))
                    throw new IOException("Wrong endpoint");

                String reportedName = c.getHeaderField("X-Glass-Device");

                if (reportedName == null || reportedName.trim().isEmpty()) { reportedName = "Unknown glasses"; }

                final String connectedName = reportedName;
                final boolean rotateX3 =
                        "RayNeo X3 Pro".equalsIgnoreCase(connectedName);

                runOnUiThread(() -> {
                    if (connectionId == session) { deviceName.setText("Live video from " + connectedName); } });

                long count = 0, began = System.nanoTime();

                try (DataInputStream in = new DataInputStream(new BufferedInputStream(c.getInputStream()))){
                    while (connectionId == session) {
                        int size = in.readInt();
                        if (size <= 0 || size > 2*1024*1024) throw new IOException("Invalid frame length");

                        byte[] jpeg = new byte[size];
                        in.readFully(jpeg);
                        count++;

                        if (frameBuffer) continue;

                        BitmapFactory.Options bounds = new BitmapFactory.Options();
                        bounds.inJustDecodeBounds = true;
                        BitmapFactory.decodeByteArray(jpeg, 0, size, bounds);
                        // Size 1920 * 1080
                        if (bounds.outWidth < 1 || bounds.outWidth > 1920 || bounds.outHeight < 1 || bounds.outHeight > 1080) throw new IOException("Supported frame dimension: 1920x1080..");

                        Bitmap decoded = BitmapFactory.decodeByteArray(jpeg, 0, size);
                        if (decoded == null) {
                            throw new IOException("Incomplete JPEG");
                        }

                        final Bitmap frame;

                        if (rotateX3) {
                            Matrix matrix = new Matrix();
                            matrix.postRotate(90);

                            frame = Bitmap.createBitmap(
                                    decoded,
                                    0,
                                    0,
                                    decoded.getWidth(),
                                    decoded.getHeight(),
                                    matrix,
                                    true
                            );

                            if (frame != decoded) {
                                decoded.recycle();
                            }
                        } else {
                            frame = decoded;
                        }

                        final String label = String.format(java.util.Locale.US, "LIVE | %d frames | %.1f fps",
                                count, count * 1e9 / (System.nanoTime() - began));
                        frameBuffer = true;

                        runOnUiThread(()-> {
                            if (connectionId == session) {
                                video.setImageBitmap(frame);
                                status.setText(label);
                            } else frame.recycle();
                            frameBuffer = false;
                        });

                    }
                }
            } catch (IOException e) {
                final String message =
                        e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                runOnUiThread(() -> {
                    if (connectionId == session) {
                        status.setText("Stopped · " + message + " · check server/network and reconnect");
                        video.setImageDrawable(null);
                        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    }
                });
            } finally {
                if (c != null) c.disconnect();
            }
        }, "stream-receiver").start();

    }

    private void connectH264(URL url, int session) {
        new Thread(() -> {
            HttpURLConnection c = null;
            H264Decoder decoder = null;
            Surface decoderSurface = null;

            try {
                c = (HttpURLConnection) url.openConnection();
                c.setConnectTimeout(5000);
                c.setReadTimeout(15000);

                synchronized (this) {
                    if (connectionId != session) return;
                    connection = c;
                }

                if (c.getResponseCode() != 200) {
                    throw new IOException("HTTP " + c.getResponseCode());
                }

                String contentType = c.getContentType();
                if (!"application/x-bonusglass-h264".equals(contentType)) {
                    throw new IOException("Wrong H.264 endpoint: " + contentType);
                }

                String reportedName = c.getHeaderField("X-Glass-Device");
                if (reportedName == null || reportedName.trim().isEmpty()) {
                    reportedName = "Unknown glasses";
                }

                int width = readIntHeader(c, "X-Video-Width", 640);
                int height = readIntHeader(c, "X-Video-Height", 480);
                int rotation = readIntHeader(c, "X-Video-Rotation", 0);

                long surfaceDeadline = System.currentTimeMillis() + 3000;

                while (!videoTexture.isAvailable()
                        && System.currentTimeMillis() < surfaceDeadline) {
                    Thread.sleep(20);
                }

                if (!videoTexture.isAvailable() || videoTexture.getSurfaceTexture() == null) {
                    throw new IOException("Video texture is not ready");
                }

                videoTexture.getSurfaceTexture().setDefaultBufferSize(width, height);
                configureVideoTransform(width, height, rotation);

                decoderSurface = new Surface(videoTexture.getSurfaceTexture());
                decoder = new H264Decoder(width, height, 0, decoderSurface);

                synchronized (this) {
                    if (connectionId != session) {
                        decoder.close();
                        return;
                    }

                    h264Decoder = decoder;
                }

                final String connectedName = reportedName;
                runOnUiThread(() -> {
                    if (connectionId == session) {
                        deviceName.setText("Live H.264 video from " + connectedName);
                    }
                });

                long count = 0;
                long fpsWindowFrames = 0;
                long fpsWindowStarted = System.nanoTime();

                try (DataInputStream input = new DataInputStream(
                        new BufferedInputStream(c.getInputStream()))) {

                    while (connectionId == session) {
                        int size = input.readInt();
                        long presentationTimeUs = input.readLong();
                        int flags = input.readInt();

                        if (size <= 0 || size > 2 * 1024 * 1024) {
                            throw new IOException("Invalid H.264 packet length: " + size);
                        }

                        byte[] packet = new byte[size];
                        input.readFully(packet);

                        if (decoder.queuePacket(packet, presentationTimeUs, flags)) {
                            count++;
                            fpsWindowFrames++;
                        }

                        if (fpsWindowFrames >= 30) {
                            long now = System.nanoTime();
                            final long displayedCount = count;
                            final double fps = fpsWindowFrames * 1_000_000_000.0 / (now - fpsWindowStarted);

                            fpsWindowFrames = 0;
                            fpsWindowStarted = now;

                            runOnUiThread(() -> {
                                if (connectionId == session) {
                                    status.setText(String.format(
                                            java.util.Locale.US,
                                            "H.264 LIVE | %d frames | %.1f fps",
                                            displayedCount,
                                            fps
                                    ));
                                }
                            });
                        }
                    }
                }
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
            } catch (Exception error) {
                final String message = error.getMessage() == null
                        ? error.getClass().getSimpleName()
                        : error.getMessage();

                runOnUiThread(() -> {
                    if (connectionId == session) {
                        status.setText("H.264 stopped · " + message);
                        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    }
                });
            } finally {
                if (decoder != null) {
                    decoder.close();
                    if (decoderSurface != null) {
                        decoderSurface.release();
                    }
                }

                synchronized (this) {
                    if (h264Decoder == decoder) {
                        h264Decoder = null;
                    }
                }

                if (c != null) {
                    c.disconnect();
                }
            }
        }, "h264-receiver").start();
    }

    private int readIntHeader(HttpURLConnection connection, String name, int fallback) {
        String value = connection.getHeaderField(name);

        if (value == null) {
            return fallback;
        }

        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private void disconnect() {
        connectionId++;

        HttpURLConnection old = connection;
        connection = null;

        H264Decoder oldDecoder = h264Decoder;
        h264Decoder = null;

        if (oldDecoder != null) {
            oldDecoder.close();
        }

        if (old != null) new Thread(old::disconnect).start();
        video.setImageDrawable(null);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        videoTexture.setVisibility(View.GONE);
        video.setVisibility(View.VISIBLE);

        deviceName.setText("No glasses connected");
    }

    private void configureVideoTransform(int videoWidth, int videoHeight, int rotation) {
        videoTexture.post(() -> {
            int viewWidth = videoTexture.getWidth();
            int viewHeight = videoTexture.getHeight();

            if (viewWidth == 0 || viewHeight == 0) return;

            float centerX = viewWidth / 2f;
            float centerY = viewHeight / 2f;

            RectF viewRect = new RectF(0, 0, viewWidth, viewHeight);
            Matrix transform = new Matrix();

            if (rotation == 90 || rotation == 270) {
                RectF bufferRect = new RectF(0, 0, videoHeight, videoWidth);
                bufferRect.offset(
                        centerX - bufferRect.centerX(),
                        centerY - bufferRect.centerY()
                );

                transform.setRectToRect(viewRect, bufferRect, Matrix.ScaleToFit.CENTER);

                float scale = Math.max(
                        viewHeight / (float) videoHeight,
                        viewWidth / (float) videoWidth
                );

                transform.postScale(scale, scale, centerX, centerY);
                transform.postRotate(rotation, centerX, centerY);
            } else {
                float scale = Math.max(
                        viewWidth / (float) videoWidth,
                        viewHeight / (float) videoHeight
                );

                transform.postScale(scale, scale, centerX, centerY);

                if (rotation == 180) {
                    transform.postRotate(180, centerX, centerY);
                }
            }

            videoTexture.setTransform(transform);
        });
    }
}