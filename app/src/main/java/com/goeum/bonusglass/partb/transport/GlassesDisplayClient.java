package com.goeum.bonusglass.partb.transport;

import android.util.Log;

import java.io.OutputStream;
import java.io.UnsupportedEncodingException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Commands to the glasses app (AgentGuidanceServer, port 8082): assistant messages, calibration
 * crosses, display mode, and the board outline. One background thread; an outline update is
 * dropped while another is in flight, so a slow link never builds a backlog.
 */
public final class GlassesDisplayClient {
    private static final String TAG = "GlassesDisplay";
    private static final int TIMEOUT_MS = 1500;

    private final String baseUrl;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(
            runnable -> new Thread(runnable, "glasses-display"));
    private final AtomicBoolean overlayInFlight = new AtomicBoolean();

    public GlassesDisplayClient(String host, int port) {
        this.baseUrl = "http://" + host + ":" + port;
    }

    /**
     * The assistant's message beside the bot, at help level 0-4.
     */
    public void showGuidance(int level, String message) {
        String body = "level=" + level + "&message=" + encode(message);
        worker.execute(() -> post("/guidance", body));
    }

    public void setSeeThrough(boolean seeThrough) {
        send("/display?mode=" + (seeThrough ? "overlay" : "video"));
    }

    public void showCross(String eye, float x, float y) {
        send(String.format(Locale.US, "/calib?eye=%s&x=%.4f&y=%.4f", eye, x, y));
    }

    public void hideCross() {
        send("/calib?hide=1");
    }

    /**
     * Board outline per eye as x0,y0..x3,y3 in that eye's display coordinates.
     */
    public void showBoard(float[] left, float[] right) {
        showBoard(left, right, null, null);
    }

    /**
     * Board outline plus the assistant's yellow hint box per eye (null hint: none).
     */
    public void showBoard(float[] left, float[] right, float[] hintLeft, float[] hintRight) {
        if (!overlayInFlight.compareAndSet(false, true)) return;
        String path = "/overlay?left=" + csv(left) + "&right=" + csv(right)
                + (hintLeft != null || hintRight != null
                ? "&hintLeft=" + csv(hintLeft) + "&hintRight=" + csv(hintRight) : "");
        worker.execute(() -> {
            try {
                get(path);
            } finally {
                overlayInFlight.set(false);
            }
        });
    }

    /**
     * The list of detected parts for the corner of the view, one per line; empty hides it.
     */
    public void showParts(String lines) {
        send("/parts?list=" + encode(lines));
    }

    public void clearBoard() {
        send("/overlay?clear=1");
    }

    public void shutdown() {
        worker.shutdownNow();
    }

    private void send(String path) {
        worker.execute(() -> get(path));
    }

    private void get(String path) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(baseUrl + path).openConnection();
            connection.setConnectTimeout(TIMEOUT_MS);
            connection.setReadTimeout(TIMEOUT_MS);
            int status = connection.getResponseCode();
            if (status != 200) Log.w(TAG, path + " -> HTTP " + status);
        } catch (Exception error) {
            Log.w(TAG, path + " failed: " + error.getMessage());
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private void post(String path, String form) {
        HttpURLConnection connection = null;
        try {
            byte[] bytes = form.getBytes(StandardCharsets.UTF_8);
            connection = (HttpURLConnection) new URL(baseUrl + path).openConnection();
            connection.setConnectTimeout(TIMEOUT_MS);
            connection.setReadTimeout(TIMEOUT_MS);
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
            connection.setFixedLengthStreamingMode(bytes.length);
            try (OutputStream out = connection.getOutputStream()) {
                out.write(bytes);
            }
            int status = connection.getResponseCode();
            if (status != 200) Log.w(TAG, path + " -> HTTP " + status);
        } catch (Exception error) {
            Log.w(TAG, path + " failed: " + error.getMessage());
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private static String encode(String text) {
        try {
            return URLEncoder.encode(text == null ? "" : text, "UTF-8");
        } catch (UnsupportedEncodingException error) {
            throw new AssertionError(error);
        }
    }

    private static String csv(float[] values) {
        if (values == null) return "";
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < values.length; i++) {
            if (i > 0) text.append(',');
            text.append(String.format(Locale.US, "%.4f", values[i]));
        }
        return text.toString();
    }
}
