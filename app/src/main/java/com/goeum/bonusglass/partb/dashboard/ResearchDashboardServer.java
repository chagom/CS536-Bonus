package com.goeum.bonusglass.partb.dashboard;

import android.util.Log;

import java.io.BufferedReader;
import java.io.Closeable;
import java.io.DataOutputStream;
import java.io.InputStreamReader;
import java.net.Inet4Address;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Collections;
import java.util.ArrayDeque;

import org.json.JSONObject;

import java.net.InetAddress;
import java.util.List;

/** Read-only local dashboard for demos and research observation. */
public final class ResearchDashboardServer implements Closeable {
    public static final int PORT = 8090;
    private static final String TAG = "ResearchDashboard";

    private final ServerSocket server;
    private final String page;
    private volatile boolean running = true;
    private volatile String stateJson = "{\"status\":\"waiting\"}";
    private final ArrayDeque<String> metricRows = new ArrayDeque<>();

    private static final int MAX_METRIC_ROWS = 36_000;

    /** @param page the dashboard HTML (assets/dashboard.html) */
    public ResearchDashboardServer(String page) throws Exception {
        this.page = page;
        server = new ServerSocket();
        server.setReuseAddress(true);
        server.bind(new InetSocketAddress(PORT));
    }

    public void start() {
        new Thread(() -> {
            while (running) {
                try {
                    Socket socket = server.accept();
                    new Thread(() -> serve(socket), "dashboard-client").start();
                } catch (Exception error) {
                    if (running) Log.w(TAG, "Dashboard accept failed", error);
                }
            }
        }, "dashboard-server").start();
        Log.i(TAG, "Dashboard listening at " + address());
    }

    public synchronized void update(String json) {
        if (json == null || json.trim().isEmpty()) return;

        stateJson = json;

        try {
            JSONObject d = new JSONObject(json);
            metricRows.addLast(System.currentTimeMillis() + "," + csv(d.optString("circuit")) + ","
                    + d.optBoolean("cvEnabled", true) + "," + d.optDouble("receivedFps") + ","
                    + d.optDouble("payloadMbps") + ","
                    + d.optDouble("arrivalJitterMs") + "," + d.optLong("stalls") + ","
                    + d.optLong("stallDurationMs") + "," + d.optLong("decoderDrops") + ","
                    + d.optLong("senderDrops") + ","
                    + d.optLong("processingMs") + "," + csv(d.optString("trackingState")) + ","
                    + d.optDouble("confidence") + "," + d.optBoolean("gridFitted") + ","
                    + d.optBoolean("autoZoom") + "," + d.optDouble("zoom") + ","
                    + d.optDouble("boardFill") + ","
                    + csv(d.optString("streamSource", "unknown")));

            while (metricRows.size() > MAX_METRIC_ROWS) metricRows.removeFirst();
        } catch (Exception error) {
            Log.w(TAG, "Unable to append metric row", error);
        }
    }

    public String address() {
        return "http://" + localIpv4() + ":" + PORT;
    }

    private void serve(Socket socket) {
        try (Socket client = socket) {
            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(client.getInputStream()));
            String request = reader.readLine();

            if (request == null) return;

            String line;

            while ((line = reader.readLine()) != null && !line.isEmpty()) {
            }

            if (request.startsWith("GET /api/state ")) {
                respond(client, "application/json; charset=utf-8", stateJson);
            } else if (request.startsWith("GET /api/metrics.csv ")) {
                respond(client, "text/csv; charset=utf-8", metricsCsv());
            } else if (request.startsWith("GET / ")) {
                respond(client, "text/html; charset=utf-8", page);
            } else {
                respond(client, "text/plain; charset=utf-8", "Not found");
            }
        } catch (Exception error) {
            Log.w(TAG, "Dashboard request failed", error);
        }
    }

    private static void respond(Socket socket, String contentType, String content) throws
            Exception {
        byte[] body = content.getBytes("UTF-8");
        DataOutputStream output = new DataOutputStream(socket.getOutputStream());

        output.writeBytes("HTTP/1.1 200 OK\r\nContent-Type: " + contentType
                + "\r\nCache-Control: no-store\r\nAccess-Control-Allow-Origin: *"
                + "\r\nContent-Length: "
                + body.length + "\r\nConnection: close\r\n\r\n");
        output.write(body);
        output.flush();
    }

    private synchronized String metricsCsv() {
        StringBuilder csv = new StringBuilder("unix_time_ms,circuit,cv_enabled,received_fps,"
                + "application_mbps,arrival_jitter_ms,stalls,stall_duration_ms,decoder_drops,"
                + "sender_drops,cv_processing_ms,tracking_state,tracking_confidence,grid_fitted,"
                + "auto_zoom,zoom,board_fill,stream_source\n");

        for (String row : metricRows) csv.append(row).append('\n');

        return csv.toString();
    }

    private static String csv(String value) {
        return "\"" + (value == null ? "" : value.replace("\"", "\"\"")) + "\"";
    }

    /** Wi-Fi first, then the hotspot; never the mobile data link, which a laptop cannot reach. */
    private static String localIpv4() {
        try {
            List<NetworkInterface> networks =
                    Collections.list(NetworkInterface.getNetworkInterfaces());

            for (String prefix : new String[]{"wlan", "swlan", "ap", ""}) {
                for (NetworkInterface network : networks) {
                    String name = network.getName();

                    if (!name.startsWith(prefix) || name.startsWith("rmnet") ||
                            name.startsWith("ccmni")
                            || name.startsWith("dummy") || name.startsWith("tun"))
                        continue;

                    String address = ipv4Of(network);

                    if (address != null) return address;
                }
            }
        } catch (Exception ignored) {
        }

        return "127.0.0.1";
    }

    private static String ipv4Of(NetworkInterface network) throws Exception {
        if (!network.isUp() || network.isLoopback()) return null;

        for (InetAddress address : Collections.list(network.getInetAddresses())) {
            if (address instanceof Inet4Address && !address.isLoopbackAddress()) {
                return address.getHostAddress();
            }
        }

        return null;
    }

    @Override
    public void close() {
        running = false;

        try {
            server.close();
        } catch (Exception ignored) {
        }
    }
}
