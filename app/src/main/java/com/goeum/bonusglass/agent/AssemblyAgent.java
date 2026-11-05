package com.goeum.bonusglass.agent;

import android.util.Base64;
import android.util.Log;

import com.goeum.bonusglass.partb.circuit.CircuitDefinition;
import com.goeum.bonusglass.partb.circuit.ComponentDefinition;
import com.goeum.bonusglass.partb.circuit.ReferenceNet;
import com.goeum.bonusglass.partb.circuit.TerminalDefinition;
import com.goeum.bonusglass.partb.circuit.TerminalRef;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Voice tutor for one assembly session. The model runs behind the laptop agent server
 * (agent_server/server.py), which holds the API key; this class only sends each turn with a
 * fresh board snapshot and applies the reply. Turns run on one thread so they stay in order.
 */
public final class AssemblyAgent {
    public interface Host {
        /** Takes a fresh look at the board; may block for a few seconds. Never null. */
        BoardSnapshot scanBoard(String trigger);
        /** Replaces the image with a sharper one when possible; may block. Never null. */
        BoardSnapshot sharpen(BoardSnapshot snapshot);
        void showOnGlasses(int level, String message);
        void onProgress(Progress progress);
        void onReply(String text);
        void onError(String message);
        void onBusyChanged(boolean busy);
    }

    public static final class Progress {
        public final List<String> completed;
        public final List<String> incorrect;
        public final String nextStep;
        public final String summary;

        Progress(List<String> completed, List<String> incorrect, String nextStep, String summary) {
            this.completed = Collections.unmodifiableList(completed);
            this.incorrect = Collections.unmodifiableList(incorrect);
            this.nextStep = nextStep;
            this.summary = summary;
        }
    }

    private static final String TAG = "AssemblyAgent";
    private static final int CONNECT_TIMEOUT_MS = 3000;
    // Model calls with an image can take a while.
    private static final int READ_TIMEOUT_MS = 60_000;
    // Automatic observations speak at most this often so the learner is not narrated at.
    private static final long MIN_OBSERVATION_GAP_MS = 20_000L;

    private final String serverUrl;
    private final CircuitDefinition circuit;
    private final Host host;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(
            runnable -> new Thread(runnable, "assembly-agent"));
    private final AtomicBoolean busy = new AtomicBoolean();
    private volatile long lastObservationMs;
    private String sessionId;

    public AssemblyAgent(String serverUrl, CircuitDefinition circuit, Host host) {
        this.serverUrl = serverUrl.endsWith("/")
                ? serverUrl.substring(0, serverUrl.length() - 1) : serverUrl;
        this.circuit = circuit;
        this.host = host;
    }

    /** A question or remark from the learner. Always answered, with a fresh look at the board. */
    public void ask(String userText) {
        worker.execute(() -> {
            BoardSnapshot snapshot = host.scanBoard("user_question");
            runTurn("user", userText, snapshot);
        });
    }

    /**
     * The app noticed something on its own (board found, hands lifted, ...). Dropped while the
     * agent is already working or spoke recently; the next trigger will catch up.
     */
    public void observe(BoardSnapshot snapshot, long nowMs) {
        boolean important = ScanTriggerPolicy.BOARD_FOUND.equals(snapshot.trigger);
        if (busy.get()) return;
        if (!important && nowMs - lastObservationMs < MIN_OBSERVATION_GAP_MS) return;
        lastObservationMs = nowMs;
        worker.execute(() -> runTurn("event", null, snapshot));
    }

    public void shutdown() {
        worker.shutdownNow();
    }

    private void runTurn(String kind, String text, BoardSnapshot snapshot) {
        setBusy(true);
        try {
            snapshot = host.sharpen(snapshot);
            if (sessionId == null) {
                JSONObject started = post("/v1/session",
                        new JSONObject().put("circuit", circuitJson(circuit)));
                sessionId = started.getString("session_id");
            }
            JSONObject turn = new JSONObject()
                    .put("session_id", sessionId)
                    .put("kind", kind)
                    .put("snapshot", snapshotJson(snapshot));
            if (text != null) turn.put("text", text);
            JSONObject reply;
            try {
                reply = post("/v1/turn", turn);
            } catch (ServerException error) {
                if (error.status != 404) throw error;
                // The server restarted and forgot the session; start a new one and retry once.
                sessionId = null;
                runTurn(kind, text, snapshot);
                return;
            }
            applyReply(reply);
        } catch (ServerException error) {
            Log.e(TAG, "Agent server error " + error.status + ": " + error.getMessage());
            host.onError("The assistant had a problem (error " + error.status + ").");
        } catch (IOException | JSONException error) {
            Log.e(TAG, "Agent server unreachable at " + serverUrl, error);
            host.onError("I cannot reach the assistant server on the laptop.");
        } finally {
            setBusy(false);
        }
    }

    private void applyReply(JSONObject reply) {
        JSONObject progress = reply.optJSONObject("progress");
        if (progress != null) {
            host.onProgress(new Progress(stringList(progress.optJSONArray("completed")),
                    stringList(progress.optJSONArray("incorrect")),
                    progress.optString("next_step", ""),
                    progress.optString("summary", "")));
        }
        JSONObject glasses = reply.optJSONObject("glasses");
        if (glasses != null) {
            host.showOnGlasses(glasses.optInt("level", 2), glasses.optString("message", ""));
        }
        String speak = reply.isNull("speak") ? "" : reply.optString("speak", "").trim();
        if (!speak.isEmpty()) host.onReply(speak);
    }

    private JSONObject post(String path, JSONObject body) throws IOException, JSONException {
        HttpURLConnection connection = (HttpURLConnection) new URL(serverUrl + path).openConnection();
        try {
            connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(READ_TIMEOUT_MS);
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json");
            byte[] data = body.toString().getBytes(StandardCharsets.UTF_8);
            connection.setFixedLengthStreamingMode(data.length);
            try (OutputStream out = connection.getOutputStream()) {
                out.write(data);
            }
            int status = connection.getResponseCode();
            InputStream stream = status < 400 ? connection.getInputStream() : connection.getErrorStream();
            String response = stream == null ? "" : readAll(stream);
            if (status >= 400) throw new ServerException(status, response);
            return new JSONObject(response);
        } finally {
            connection.disconnect();
        }
    }

    private static String readAll(InputStream stream) throws IOException {
        try (InputStream in = stream) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) > 0) out.write(buffer, 0, read);
            return out.toString("UTF-8");
        }
    }

    private static JSONObject snapshotJson(BoardSnapshot snapshot) throws JSONException {
        JSONObject json = new JSONObject()
                .put("trigger", snapshot.trigger)
                .put("board_tracked", snapshot.boardTracked)
                .put("tracking_confidence", snapshot.trackingConfidence)
                .put("empty_board_captured", snapshot.emptyBoardCaptured)
                .put("wire_summary", snapshot.wireSummary)
                .put("image_is_rectified", snapshot.jpegIsRectified)
                .put("image_source", snapshot.imageSource);
        if (snapshot.jpeg != null) {
            json.put("image_jpeg_base64", Base64.encodeToString(snapshot.jpeg, Base64.NO_WRAP));
        }
        return json;
    }

    private static JSONObject circuitJson(CircuitDefinition circuit) throws JSONException {
        JSONArray components = new JSONArray();
        for (ComponentDefinition component : circuit.components) {
            JSONArray terminals = new JSONArray();
            for (TerminalDefinition terminal : component.terminals) {
                terminals.put(new JSONObject()
                        .put("id", terminal.id)
                        .put("label", terminal.label)
                        .put("polarity", terminal.polarity.name()));
            }
            components.put(new JSONObject()
                    .put("id", component.id)
                    .put("label", component.label)
                    .put("terminals", terminals));
        }
        JSONArray nets = new JSONArray();
        for (ReferenceNet net : circuit.referenceNets) {
            JSONArray terminals = new JSONArray();
            for (TerminalRef terminal : net.terminals) terminals.put(terminal.toString());
            nets.put(new JSONObject()
                    .put("id", net.id)
                    .put("label", net.label)
                    .put("terminals", terminals));
        }
        return new JSONObject()
                .put("id", circuit.id)
                .put("name", circuit.name)
                .put("description", circuit.description)
                .put("components", components)
                .put("nets", nets);
    }

    private static List<String> stringList(JSONArray array) {
        List<String> result = new ArrayList<>();
        if (array == null) return result;
        for (int i = 0; i < array.length(); i++) result.add(array.optString(i));
        return result;
    }

    private void setBusy(boolean value) {
        busy.set(value);
        host.onBusyChanged(value);
    }

    private static final class ServerException extends IOException {
        final int status;

        ServerException(int status, String body) {
            super(body);
            this.status = status;
        }
    }
}
