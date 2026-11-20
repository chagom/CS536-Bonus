package com.goeum.bonusglass.agent;

import android.util.Base64;
import android.os.SystemClock;
import android.util.Log;

import com.goeum.bonusglass.partb.circuit.CircuitDefinition;
import com.goeum.bonusglass.partb.circuit.ComponentDefinition;
import com.goeum.bonusglass.partb.circuit.CircuitDefinition.ReferenceNet;
import com.goeum.bonusglass.partb.circuit.ComponentDefinition.TerminalDefinition;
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
import java.util.concurrent.atomic.AtomicLong;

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
        /** @param answer true when this answers the learner's question */
        void onReply(String text, boolean answer);
        /**
         * What the model made of the photo.
         * @param kind "notice", "show_me", "confirm", or null
         * @param holes terminal holes it means, for the yellow box; may be empty
         * @param alsoSeen wires and parts it sees that the camera pipeline missed; may be empty
         * @param checked checklist items it saw or the learner confirmed ("plus5v", "gnd")
         */
        void onLook(String seen, String kind, List<String> holes, List<String> alsoSeen,
                    List<String> checked);
        void onError(String message);
        void onBusyChanged(boolean busy);
        /** Every reply, before it is applied; for the session log. */
        default void onTurn(String kind, String trigger, JSONObject reply) { }
        /** Adds the current help level to a turn, so the server can hold the reply to it. */
        default void addHelpState(JSONObject turn) throws JSONException { }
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
    // Do not re-capture a high-resolution image for repeated "does this look right?" questions.
    private static final long MIN_VISUAL_QUESTION_GAP_MS = 10_000L;

    private volatile String serverUrl;
    private volatile String accessCode = "";
    private final CircuitDefinition circuit;
    private final Host host;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(
            runnable -> new Thread(runnable, "assembly-agent"));
    private final AtomicBoolean busy = new AtomicBoolean();
    private volatile long lastVisualQuestionMs;
    private volatile BoardSnapshot latestSnapshot;
    private final ModelCallGate gate = new ModelCallGate();
    private final AtomicLong questionsAsked = new AtomicLong();
    private volatile boolean learnerSpeaking;
    private String sessionId;

    public AssemblyAgent(String serverUrl, CircuitDefinition circuit, Host host) {
        setServer(serverUrl, "");
        this.circuit = circuit;
        this.host = host;
    }

    /** Where the laptop server is. The access code is typed on the phone and never built into the APK. */
    public void setServer(String url, String code) {
        serverUrl = url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
        accessCode = code;
    }

    private HttpURLConnection open(String path) throws IOException {
        URL target = new URL(serverUrl + path);
        HttpURLConnection connection = (HttpURLConnection) target.openConnection();
        connection.setRequestProperty("X-Access-Code", accessCode);
        return connection;
    }

    /** A question or remark from the learner. Text questions reuse the latest circuit summary. */
    public void ask(String userText) {
        ask(userText, null);
    }

    /** @param answerTo the bot's question these words answer, or null for a request */
    public void ask(String userText, String answerTo) {
        long asked = questionsAsked.incrementAndGet();
        gate.noteQuestion(SystemClock.elapsedRealtime());
        worker.execute(() -> {
            // The tutor answers from what it sees, so questions carry a fresh photo, except when
            // asked again within a few seconds.
            boolean needsImage = System.currentTimeMillis() - lastVisualQuestionMs >= MIN_VISUAL_QUESTION_GAP_MS;
            BoardSnapshot snapshot;
            if (needsImage) {
                lastVisualQuestionMs = System.currentTimeMillis();
                snapshot = host.scanBoard("user_question");
                latestSnapshot = snapshot;
            } else {
                BoardSnapshot previous = latestSnapshot;
                snapshot = previous == null
                        ? BoardSnapshot.unavailable("user_question",
                        "no board observation has been made yet")
                        : previous.withoutImage();
            }
            runTurn("user", userText, answerTo, snapshot, asked);
        });
    }

    /** The latest board reading, for every tracking sample. */
    public void noteBoardState(String state, long nowMs) {
        gate.noteState(state, nowMs);
    }

    /** While the learner is speaking a question, automatic looks do not call the model. */
    public void setLearnerSpeaking(boolean speaking) {
        learnerSpeaking = speaking;
    }

    /** Whether an automatic look could reach the model right now. */
    public boolean canObserve() {
        return !learnerSpeaking && !busy.get();
    }

    /**
     * The local vision pipeline inspects the board continuously; {@link ModelCallGate} decides
     * which of those looks are worth a model call.
     */
    public void observe(BoardSnapshot snapshot, long nowMs) {
        latestSnapshot = snapshot;
        if (!canObserve()) return;
        String trigger = gate.admit(snapshot.trigger, nowMs);
        if (trigger == null) return;
        BoardSnapshot outgoing = snapshot.withTrigger(trigger);
        long asked = questionsAsked.get();
        worker.execute(() -> {
            // A question came in first: its turn carries the board state, so skip this call.
            if (questionsAsked.get() == asked) runTurn("event", null, null, outgoing, asked);
        });
    }

    /** Study condition: false sends the model no automatic looks; questions still go. */
    public void setEvents(boolean on) {
        gate.setEvents(on);
    }

    public String serverSession() {
        return sessionId;
    }

    public void shutdown() {
        worker.shutdownNow();
    }

    /** @param asked the question count when this turn began; a later question silences its reply */
    private void runTurn(String kind, String text, String answerTo, BoardSnapshot snapshot, long asked) {
        setBusy(true);
        try {
            // A high-resolution still is only useful when this request will carry an image.
            long startedMs = SystemClock.elapsedRealtime();
            if (snapshot.jpeg != null) snapshot = host.sharpen(snapshot);
            long sharpenedMs = SystemClock.elapsedRealtime();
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
            if (answerTo != null) turn.put("answer_to", answerTo);
            host.addHelpState(turn);
            JSONObject reply;
            try {
                reply = post("/v1/turn", turn);
            } catch (ServerException error) {
                if (error.status != 404) throw error;
                // The server restarted and forgot the session; start a new one and retry once.
                sessionId = null;
                runTurn(kind, text, answerTo, snapshot, asked);
                return;
            }
            Log.i(TAG, kind + " turn: sharpen " + (sharpenedMs - startedMs) + " ms, reply "
                    + (SystemClock.elapsedRealtime() - sharpenedMs) + " ms");
            host.onTurn(kind, snapshot.trigger, reply);
            applyReply(reply, "user".equals(kind), asked);
        } catch (ServerException error) {
            Log.e(TAG, "Agent server error " + error.status + ": " + error.getMessage());
            host.onError(friendlyServerError(error));
        } catch (IOException | JSONException error) {
            Log.e(TAG, "Agent server unreachable at " + serverUrl, error);
            host.onError("I cannot reach the assistant server on the laptop.");
        } finally {
            setBusy(false);
        }
    }

    private void applyReply(JSONObject reply, boolean answer, long asked) {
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
        boolean current = asked == questionsAsked.get();
        JSONObject look = reply.optJSONObject("look");
        if (look != null && current) {
            String kind = look.isNull("kind") ? null : look.optString("kind", null);
            host.onLook(look.optString("seen", ""), kind, stringList(look.optJSONArray("holes")),
                    stringList(look.optJSONArray("also_seen")), stringList(look.optJSONArray("checked")));
        }
        if (!speak.isEmpty() && current) host.onReply(speak, answer);
    }

    public static final class Heard {
        public final String text;
        public final double confidence;
        Heard(String text, double confidence) {
            this.text = text;
            this.confidence = confidence;
        }
    }

    /** Laptop speech-to-text (Azure; not a model call). Blocks. @return null on failure */
    public Heard transcribe(byte[] wav) {
        HttpURLConnection connection = null;
        try {
            connection = open("/v1/transcribe");
            connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(10_000);
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "audio/wav");
            connection.setFixedLengthStreamingMode(wav.length);
            try (OutputStream out = connection.getOutputStream()) {
                out.write(wav);
            }
            if (connection.getResponseCode() != 200) {
                Log.w(TAG, "transcribe failed: HTTP " + connection.getResponseCode());
                return null;
            }
            JSONObject heard = new JSONObject(readAll(connection.getInputStream()));
            return new Heard(heard.optString("text", ""), heard.optDouble("confidence", -1));
        } catch (IOException | JSONException error) {
            Log.w(TAG, "transcribe failed", error);
            return null;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    /** What the Arduino has reported lately; a plain read on the laptop, not a model call. */
    public JSONObject arduinoFeed() throws IOException, JSONException {
        HttpURLConnection connection = open("/v1/arduino");
        try {
            connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(CONNECT_TIMEOUT_MS);
            int status = connection.getResponseCode();
            if (status != 200) throw new IOException("HTTP " + status);
            return new JSONObject(readAll(connection.getInputStream()));
        } finally {
            connection.disconnect();
        }
    }

    private JSONObject post(String path, JSONObject body) throws IOException, JSONException {
        HttpURLConnection connection = open(path);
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

    private static String friendlyServerError(ServerException error) {
        if (error.status == 401) return "The assistant access code is wrong. Check it on the phone.";
        String detail = error.getMessage();
        if (detail != null && detail.contains("credit_balance_exhausted")) {
            return "The assistant API project has no remaining credits. Add credits, then try again.";
        }
        if (detail != null && (detail.contains("project_spend_limit_exceeded")
                || detail.contains("organization_spend_limit_exceeded"))) {
            return "The assistant API spend limit was reached. Increase the project limit to continue.";
        }
        return "The assistant had a server problem (error " + error.status + ").";
    }

    /** Ignores transient confidence values so a steady board does not re-trigger the LLM. */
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
