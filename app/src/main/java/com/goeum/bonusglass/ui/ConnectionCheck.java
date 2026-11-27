package com.goeum.bonusglass.ui;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.io.ByteArrayOutputStream;

import org.json.JSONObject;

/** Quick checks run before an assembly starts; each returns one status line. */
final class ConnectionCheck {
    private static final int TIMEOUT_MS = 3000;

    private ConnectionCheck() {
    }

    /** The glasses answer and send at least one packet header. */
    static String video(String address) {
        HttpURLConnection connection = null;

        try {
            connection = open(address, null);

            if (connection.getResponseCode() != 200)
                return "✕ Glasses video · answered " + connection.getResponseCode();

            InputStream in = connection.getInputStream();
            byte[] header = new byte[16];
            int read = 0;

            while (read < header.length) {
                int n = in.read(header, read, header.length - read);

                if (n < 0) break;

                read += n;
            }

            return read == header.length ? "✓ Glasses video · frames arriving" :
                    "✕ Glasses video · no frames";
        } catch (Exception error) {
            return "✕ Glasses video · no answer (" + error.getClass().getSimpleName() + ")";
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    static String server(String base, String code) {
        try {
            int status = get(base + "/health", code);

            if (status == 200) return "✓ AI server · ready";

            if (status == 401) return "✕ AI server · access code rejected";

            return "✕ AI server · answered " + status;
        } catch (Exception error) {
            return "✕ AI server · no answer";
        }
    }

    /** The Arduino is optional: without it the game circuit is checked by camera and AI only. */
    static String arduino(String base, String code) {
        HttpURLConnection connection = null;

        try {
            connection = open(base + "/v1/arduino", code);

            if (connection.getResponseCode() != 200) return "– Arduino · server did not answer";

            ByteArrayOutputStream body = new ByteArrayOutputStream();
            InputStream in = connection.getInputStream();
            byte[] buffer = new byte[1024];

            for (int n; (n = in.read(buffer)) > 0; ) body.write(buffer, 0, n);

            return new JSONObject(body.toString("UTF-8")).optBoolean("available", false)
                    ? "✓ Arduino · reporting" : "– Arduino · not reporting (optional)";
        } catch (Exception error) {
            return "– Arduino · unknown (server not reached)";
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private static int get(String address, String code) throws Exception {
        HttpURLConnection connection = open(address, code);

        try {
            return connection.getResponseCode();
        } finally {
            connection.disconnect();
        }
    }

    private static HttpURLConnection open(String address, String code) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(address).openConnection();
        connection.setConnectTimeout(TIMEOUT_MS);
        connection.setReadTimeout(TIMEOUT_MS);

        if (code != null && !code.isEmpty()) connection.setRequestProperty("X-Access-Code", code);

        return connection;
    }
}
