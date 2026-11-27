package com.goeum.bonusglass.agent;

import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** The glasses' mic (port 8082). Calls block. */
public final class GlassesVoice {
    private final String base;
    private volatile boolean reachable;

    public GlassesVoice(String host, int port) {
        base = "http://" + host + ":" + port;
    }

    public boolean reachable() {
        return reachable;
    }

    /** Records an answer now. @return WAV or null */
    public byte[] listen() {
        return get("/listen", 20_000);
    }

    /** Waits up to 25 s for a tap and speech. @return WAV or null */
    public byte[] awaitTap() {
        return get("/tap-answer", 35_000);
    }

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

                return out.size() > 44 ? out.toByteArray() :
                        null;   // a WAV header alone is no answer
            }
        } catch (IOException error) {
            reachable = false;
            Log.d("GlassesVoice", path + " failed: " + error);
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }
}
