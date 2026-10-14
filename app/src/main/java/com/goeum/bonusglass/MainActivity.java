package com.goeum.bonusglass;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import android.os.Bundle;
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

public class MainActivity extends AppCompatActivity {
    private volatile int connectionId = 0;
    private volatile HttpURLConnection connection;
    private volatile boolean frameBuffer;

    private EditText endpoint;
    private TextView status;
    private ImageView video;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        endpoint = findViewById(R.id.endpoint);
        status = findViewById(R.id.status);
        video = findViewById(R.id.video);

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
        status.setText("Conecting...");
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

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

                        final Bitmap frame = BitmapFactory.decodeByteArray(jpeg, 0, size);
                        if (frame == null) throw new IOException("Incomplete JPEG");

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

    private void disconnect() {
        connectionId++;

        HttpURLConnection old = connection;
        connection = null;

        if (old != null) new Thread(old::disconnect).start();
        video.setImageDrawable(null);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

    }
}