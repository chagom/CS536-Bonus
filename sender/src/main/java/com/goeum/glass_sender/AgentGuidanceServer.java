package com.goeum.glass_sender;

import android.util.Log;

import java.io.BufferedReader;
import java.io.Closeable;
import java.io.DataOutputStream;
import java.io.InputStreamReader;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;

/** Separate control plane so agent updates cannot disturb the H.264 stream. */
public final class AgentGuidanceServer implements Closeable {
    public interface Listener { void onGuidance(GuidanceCommand command); }
    /** Returns a full-resolution JPEG of the current camera view, or null if unavailable. */
    public interface SnapshotProvider { byte[] takeSnapshot(long timeoutMs); }
    private static final long SNAPSHOT_TIMEOUT_MS = 3000L;
    /** Applies camera settings from query parameters and describes the result. */
    public interface CameraControl { String configure(java.util.Map<String, String> query); }
    private volatile CameraControl cameraControl;
    /** Display commands from the phone: /display, /calib and /overlay with query parameters. */
    public interface DisplayControl { String handle(String path, java.util.Map<String, String> query); }
    private volatile DisplayControl displayControl;
    /** The glasses' mic, for spoken answers; see {@link GlassesMic}. */
    public interface AudioControl {
        /** Records an answer now (the assistant just asked something). @return WAV, or null */
        byte[] listenNow();
        /** Waits for the wearer to tap and speak. @return WAV, or null when the wait ran out */
        byte[] awaitTapAnswer(long timeoutMs);
    }
    private volatile AudioControl audioControl;
    private static final long TAP_WAIT_MS = 25_000L;
    public static final int PORT = 8082;
    private static final String TAG = "AgentGuidanceServer";
    private final Listener listener;
    private volatile SnapshotProvider snapshotProvider;
    private final ServerSocket server;
    private volatile boolean running = true;

    public AgentGuidanceServer(Listener listener) throws Exception {
        this.listener = listener;
        server = new ServerSocket();
        server.setReuseAddress(true);
        server.bind(new InetSocketAddress(PORT));
    }

    public void setDisplayControl(DisplayControl control) {
        displayControl = control;
    }

    public void setAudioControl(AudioControl control) {
        audioControl = control;
    }

    public void setCameraControl(CameraControl control) {
        cameraControl = control;
    }

    public void setSnapshotProvider(SnapshotProvider provider) {
        snapshotProvider = provider;
    }

    public void start() {
        new Thread(() -> {
            while (running) {
                try {
                    Socket socket = server.accept();
                    new Thread(() -> serve(socket), "agent-guidance-client").start();
                } catch (Exception error) {
                    if (running) Log.e(TAG, "Accept failed", error);
                }
            }
        }, "agent-guidance-accept").start();
        Log.i(TAG, "Listening on port " + PORT);
    }

    private void serve(Socket socket) {
        try (Socket client = socket) {
            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(client.getInputStream(), "UTF-8"));
            String request = reader.readLine();
            int contentLength = 0;
            String line;
            while ((line = reader.readLine()) != null && !line.isEmpty()) {
                int colon = line.indexOf(':');
                if (colon > 0 && "content-length".equalsIgnoreCase(line.substring(0, colon))) {
                    contentLength = Integer.parseInt(line.substring(colon + 1).trim());
                }
            }
            if (request != null && request.startsWith("GET /camera")) {
                CameraControl control = cameraControl;
                java.util.Map<String, String> query = parseQuery(request.split(" ")[1]);
                respond(client, control == null ? 503 : 200,
                        control == null ? "Camera control unavailable" : control.configure(query));
                return;
            }
            if (request != null && (request.startsWith("GET /display")
                    || request.startsWith("GET /calib") || request.startsWith("GET /overlay"))) {
                DisplayControl control = displayControl;
                String target = request.split(" ")[1];
                int question = target.indexOf('?');
                String path = question >= 0 ? target.substring(0, question) : target;
                respond(client, control == null ? 503 : 200,
                        control == null ? "Display control unavailable"
                                : control.handle(path, parseQuery(target)));
                return;
            }
            if (request != null && (request.startsWith("GET /listen ")
                    || request.startsWith("GET /tap-answer "))) {
                AudioControl audio = audioControl;
                if (audio == null) {
                    respond(client, 503, "Mic unavailable");
                    return;
                }
                byte[] wav = request.startsWith("GET /listen ")
                        ? audio.listenNow() : audio.awaitTapAnswer(TAP_WAIT_MS);
                if (wav == null) respond(client, 204, "text/plain", new byte[0]);
                else respond(client, 200, "audio/wav", wav);
                return;
            }
            if (request != null && request.startsWith("GET /snapshot ")) {
                SnapshotProvider provider = snapshotProvider;
                byte[] jpeg = provider == null ? null : provider.takeSnapshot(SNAPSHOT_TIMEOUT_MS);
                if (jpeg == null) {
                    respond(client, 503, "text/plain", "Snapshot unavailable".getBytes("UTF-8"));
                } else {
                    respond(client, 200, "image/jpeg", jpeg);
                    Log.i(TAG, "Served snapshot " + jpeg.length + " bytes");
                }
                return;
            }
            if (request == null || !request.startsWith("POST /guidance HTTP/")
                    || contentLength < 0 || contentLength > 16384) {
                respond(client, 404, "Use POST /guidance");
                return;
            }
            char[] body = new char[contentLength];
            int offset = 0;
            while (offset < body.length) {
                int read = reader.read(body, offset, body.length - offset);
                if (read < 0) break;
                offset += read;
            }
            GuidanceCommand command = GuidanceCommand.parse(new String(body, 0, offset));
            listener.onGuidance(command);
            respond(client, 200, "OK");
            Log.i(TAG, "level=" + command.level + " message=" + command.message);
        } catch (Exception error) {
            Log.w(TAG, "Invalid guidance request", error);
        }
    }

    private static java.util.Map<String, String> parseQuery(String target) throws Exception {
        java.util.Map<String, String> query = new java.util.HashMap<>();
        int question = target.indexOf('?');
        if (question < 0) return query;
        for (String pair : target.substring(question + 1).split("&")) {
            int equals = pair.indexOf('=');
            if (equals > 0) query.put(pair.substring(0, equals),
                    java.net.URLDecoder.decode(pair.substring(equals + 1), "UTF-8"));
        }
        return query;
    }

    private static void respond(Socket socket, int status, String text) throws Exception {
        respond(socket, status, "text/plain", text.getBytes("UTF-8"));
    }

    private static void respond(Socket socket, int status, String contentType, byte[] body)
            throws Exception {
        String reason = status == 200 ? " OK" : status == 204 ? " No Content" : status == 503 ? " Service Unavailable" : " Not Found";
        DataOutputStream output = new DataOutputStream(socket.getOutputStream());
        output.writeBytes("HTTP/1.1 " + status + reason + "\r\n"
                + "Content-Type: " + contentType + "\r\nContent-Length: " + body.length
                + "\r\nConnection: close\r\n\r\n");
        output.write(body);
        output.flush();
    }

    @Override public void close() {
        running = false;
        try { server.close(); } catch (Exception ignored) { }
    }
}
