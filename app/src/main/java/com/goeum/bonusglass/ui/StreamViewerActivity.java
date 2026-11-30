package com.goeum.bonusglass.ui;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.Surface;
import android.view.TextureView;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.goeum.bonusglass.H264Decoder;
import com.goeum.bonusglass.R;
import com.goeum.bonusglass.partb.metrics.StreamMetrics;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;

import android.media.MediaCodec;

/** Part A: the glasses' video (H.264 or JPEG frames) with its receive metrics. */
public final class StreamViewerActivity extends AppCompatActivity {
    private static final String PREFS = "stream_viewer";
    private static final String ENDPOINT = "endpoint";

    private EditText endpoint;
    private TextView status;
    private TextureView video;

    private final StreamMetrics metrics = new StreamMetrics();
    private volatile int session;
    private volatile HttpURLConnection connection;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_stream_viewer);

        endpoint = findViewById(R.id.streamEndpoint);
        status = findViewById(R.id.streamStatus);
        video = findViewById(R.id.streamVideo);
        endpoint.setText(getSharedPreferences(PREFS, MODE_PRIVATE)
                .getString(ENDPOINT, "http://127.0.0.1:8081/h264"));

        Button connect = findViewById(R.id.streamConnect);
        Button disconnect = findViewById(R.id.streamDisconnect);

        connect.setOnClickListener(view -> connect());
        disconnect.setOnClickListener(view -> {
            stop();
            status.setText("Disconnected");
        });
    }

    @Override
    protected void onDestroy() {
        stop();
        super.onDestroy();
    }

    private void connect() {
        stop();
        String address = endpoint.getText().toString().trim();
        URL url;

        try {
            url = new URL(address);
        } catch (IOException error) {
            status.setText("Enter the stream address, e.g. http://192.168.0.10:8081/h264");
            return;
        }

        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(ENDPOINT, address).apply();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        status.setText("Connecting…");

        int mine = ++session;
        new Thread(() -> receive(url, mine), "part-a-stream").start();
    }

    private void stop() {
        session++;
        HttpURLConnection old = connection;
        connection = null;

        if (old != null) old.disconnect();

        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    private void receive(URL url, int mine) {
        try {
            metrics.reset();
            HttpURLConnection c = (HttpURLConnection) url.openConnection();
            c.setConnectTimeout(5000);
            c.setReadTimeout(5000);
            connection = c;

            if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());

            String device = c.getHeaderField("X-Glass-Device");

            if (device == null) device = "glasses";

            if (!video.isAvailable()) throw new IOException("video view is not ready");

            String type = c.getContentType();

            try (DataInputStream input = new DataInputStream(
                    new BufferedInputStream(c.getInputStream()))) {
                if ("application/x-bonusglass-h264".equals(type))
                    receiveH264(c, input, device, mine);
                else if ("application/x-glass-frames".equals(type))
                    receiveJpeg(input, device, mine);
                else throw new IOException("not a glasses stream: " + type);
            }
        } catch (Exception error) {
            String message = error.getMessage() == null ? error.getClass().getSimpleName() :
                    error.getMessage();
            runOnUiThread(() -> {
                if (session == mine) status.setText("Stream stopped: " + message);
            });
        }
    }

    /** Packets {int32 length, int64 ptsUs, int32 flags, data} into the decoder. */
    private void receiveH264(HttpURLConnection c, DataInputStream input, String device, int mine)
            throws IOException {
        int width = header(c, "X-Video-Width", 640);
        int height = header(c, "X-Video-Height", 480);
        int rotation = header(c, "X-Video-Rotation", 0);

        video.getSurfaceTexture().setDefaultBufferSize(width, height);
        runOnUiThread(() -> fitVideo(width, height, rotation));

        Surface surface = new Surface(video.getSurfaceTexture());
        H264Decoder decoder = new H264Decoder(c.getHeaderField("X-Video-Codec"), width, height,
                0, surface);

        try {
            long lastShown = 0;

            while (session == mine) {
                int size = input.readInt();
                long ptsUs = input.readLong();
                int flags = input.readInt();

                if (size <= 0 || size > 2 * 1024 * 1024)
                    throw new IOException("bad packet length " + size);

                byte[] packet = new byte[size];
                input.readFully(packet);
                boolean frame = (flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0;
                boolean decoded = decoder.queuePacket(packet, ptsUs, flags & 0xFFFF);

                metrics.record(size + 16, ptsUs, frame, decoded, SystemClock.elapsedRealtimeNanos(),
                        flags);
                lastShown = showMetrics(lastShown, "H.264", device, width, height, true, mine);
            }
        } finally {
            decoder.close();
            surface.release();
        }
    }

    /** {int32 length, JPEG} frames drawn onto the view; they carry no timestamps, so no jitter. */
    private void receiveJpeg(DataInputStream input, String device, int mine) throws IOException {
        boolean rotate = device.contains("X3");   // the X3 Pro camera is mounted sideways
        long lastShown = 0;
        Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);

        while (session == mine) {
            int size = input.readInt();

            if (size <= 0 || size > 2 * 1024 * 1024)
                throw new IOException("bad frame length " + size);

            byte[] jpeg = new byte[size];
            input.readFully(jpeg);
            Bitmap frame = BitmapFactory.decodeByteArray(jpeg, 0, size);
            metrics.record(size + 4, 0, true, frame != null, SystemClock.elapsedRealtimeNanos());

            if (frame == null) continue;

            Canvas canvas = video.lockCanvas();

            if (canvas != null) {
                canvas.drawColor(Color.BLACK);
                canvas.drawBitmap(frame,
                        fitMatrix(frame.getWidth(), frame.getHeight(), rotate ? 90 : 0,
                                canvas.getWidth(), canvas.getHeight()), paint);
                video.unlockCanvasAndPost(canvas);
            }

            lastShown = showMetrics(lastShown, "JPEG", device, frame.getWidth(), frame.getHeight(),
                    false, mine);
            frame.recycle();
        }
    }

    /** Once a second. @return when the metrics were last shown */
    private long showMetrics(long lastShown, String codec, String device, int width, int height,
                             boolean timed, int mine) {
        long now = SystemClock.elapsedRealtime();

        if (now - lastShown < 1000) return lastShown;

        StreamMetrics.Snapshot m = metrics.snapshot();
        String timing = timed
                ? String.format(Locale.US, " · jitter %.1f ms · %d stalls · %d dropped",
                m.arrivalJitterMs, m.stalls, m.senderDrops)
                : "";
        String text = String.format(Locale.US,
                "LIVE · %s · %s %dx%d\n%.1f fps · %.2f Mbps%s · %d frames",
                device, codec, width, height, m.receivedFps, m.payloadMbps, timing,
                m.receivedFrames);
        runOnUiThread(() -> {
            if (session == mine) status.setText(text);
        });
        return now;
    }

    /** Pixels of a width x height image, rotated, scaled to fit and centered in a view. */
    private static Matrix fitMatrix(int width, int height, int rotation, float viewW, float viewH) {
        boolean sideways = rotation % 180 != 0;
        float shownW = sideways ? height : width, shownH = sideways ? width : height;
        float scale = Math.min(viewW / shownW, viewH / shownH);
        Matrix matrix = new Matrix();

        matrix.setTranslate(-width / 2f, -height / 2f);
        matrix.postRotate(rotation);
        matrix.postScale(scale, scale);
        matrix.postTranslate(viewW / 2, viewH / 2);
        return matrix;
    }

    /** Rotates the video upright for the wearer and keeps its aspect inside the view. */
    private void fitVideo(int width, int height, int rotation) {
        float viewW = video.getWidth(), viewH = video.getHeight();
        boolean sideways = rotation % 180 != 0;
        float shownW = sideways ? height : width, shownH = sideways ? width : height;
        float scale = Math.min(viewW / shownW, viewH / shownH);
        Matrix matrix = new Matrix();

        // The texture is stretched to the view; undo that, rotate about the center, then scale.
        matrix.setScale(width / viewW, height / viewH, viewW / 2, viewH / 2);
        matrix.postRotate(rotation, viewW / 2, viewH / 2);
        matrix.postScale(scale, scale, viewW / 2, viewH / 2);
        video.setTransform(matrix);
    }

    private static int header(HttpURLConnection c, String name, int fallback) {
        try {
            return Integer.parseInt(c.getHeaderField(name));
        } catch (Exception error) {
            return fallback;
        }
    }
}
