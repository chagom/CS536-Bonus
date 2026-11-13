package com.goeum.bonusglass.agent;

import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * The glasses' own mic (sender app, port 8082). It sits by the wearer's mouth, so it hears them
 * over a noisy room much better than the phone does. Both calls block.
 */
public final class GlassesVoice {
    private static final String TAG = "GlassesVoice";
    private final String base;
    private volatile boolean reachable;

    public GlassesVoice(String host, int port) {
        base = "http://" + host + ":" + port;
    }

    /** Whether the glasses answered the last call; false before any call. */
    public boolean reachable() { return reachable; }

    /** Records an answer right now. @return WAV, or null when nobody spoke or no glasses */
    public byte[] listen() { return get("/listen", 20_000); }

    /** Waits up to about 25 s for the wearer to tap and speak. @return WAV, or null */
    public byte[] awaitTap() { return get("/tap-answer", 35_000); }

    private byte[] get(String path, int readTimeoutMs) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(base + path).openConnection();
            c.setConnectTimeout(2000);
            c.setReadTimeout(readTimeoutMs);
            int status = c.getResponseCode();
            reachable = status == 200 || status == 204;
            if (status != 200) return null;
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buffer = new byte[16384];
                int n;
                while ((n = in.read(buffer)) > 0) out.write(buffer, 0, n);
                return out.toByteArray();
            }
        } catch (IOException error) {
            reachable = false;
            Log.d(TAG, path + " failed: " + error);
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }
}
