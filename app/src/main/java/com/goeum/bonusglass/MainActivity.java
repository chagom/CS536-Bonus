package com.goeum.bonusglass;

import android.annotation.SuppressLint;
import android.Manifest;
import android.content.pm.PackageManager;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.BitmapFactory;

import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.util.Log;
import android.view.PixelCopy;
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

import android.graphics.Matrix;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;

import com.goeum.bonusglass.partb.BoardTrackingOverlayView;
import com.goeum.bonusglass.agent.AssemblyAgent;
import com.goeum.bonusglass.agent.BoardSnapshot;
import com.goeum.bonusglass.agent.PartsReport;
import com.goeum.bonusglass.agent.ScanTriggerPolicy;
import com.goeum.bonusglass.partb.dashboard.ResearchDashboardServer;
import com.goeum.bonusglass.partb.metrics.StreamMetrics;
import com.goeum.bonusglass.partb.vision.BoardActivityMeter;
import com.goeum.bonusglass.partb.calibration.DisplayCalibration;
import com.goeum.bonusglass.partb.vision.AutoZoom;
import com.goeum.bonusglass.partb.transport.GlassesDisplayClient;
import com.goeum.bonusglass.partb.circuit.CircuitCatalog;
import com.goeum.bonusglass.partb.circuit.CircuitDefinition;
import com.goeum.bonusglass.partb.circuit.ComponentDefinition;
import com.goeum.bonusglass.partb.circuit.CircuitDefinition.ReferenceNet;
import com.goeum.bonusglass.partb.circuit.ComponentDefinition.TerminalDefinition;
import com.goeum.bonusglass.partb.circuit.TerminalRef;
import com.goeum.bonusglass.partb.model.BoardTrackingResult.BoardRegion;
import com.goeum.bonusglass.partb.model.BoardTrackingResult;
import com.goeum.bonusglass.partb.model.ResistorDetectionResult;
import com.goeum.bonusglass.partb.session.AssemblySessionConfig;
import com.goeum.bonusglass.partb.vision.PlanarBreadboardTracker;
import com.goeum.bonusglass.partb.vision.ResistorLeadDetector;
import com.goeum.bonusglass.partb.board.BreadboardLattice;
import com.goeum.bonusglass.partb.board.FootprintSelector;
import com.goeum.bonusglass.partb.observation.SightingMemory;
import com.goeum.bonusglass.partb.observation.VisionObservation;
import com.goeum.bonusglass.partb.vision.PowerLeadDetector;
import com.goeum.bonusglass.partb.vision.JumperWireDetector;
import com.goeum.bonusglass.partb.vision.OledScreenDetector;
import com.goeum.bonusglass.partb.vision.PartBodyDetector;
import com.goeum.bonusglass.ui.VoiceNarrator;

import org.opencv.android.OpenCVLoader;
import org.json.JSONArray;
import org.json.JSONObject;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class MainActivity extends AppCompatActivity {
    private volatile int connectionId = 0;
    private volatile HttpURLConnection connection;
    private volatile boolean frameBuffer;

    private EditText endpoint;
    private EditText assistantServer;
    private EditText assistantCode;
    private TextView status;
    private ImageView video;
    private TextView deviceName;
    private TextView sessionName;
    private TextView dashboardAddress;
    private TextureView videoTexture;
    private BoardTrackingOverlayView boardTrackingOverlay;
    private com.goeum.bonusglass.ui.BBotOverlayView bbot;
    private TextView coverageSummary;
    private TextView circuitGraphSummary;
    private TextView assistantMessage;
    private EditText assistantInput;
    private CircuitDefinition activeCircuit;
    private volatile BoardTrackingResult latestTrackingResult;
    private VoiceNarrator narrator;
    private Button voiceMuteButton;
    private volatile BoardTrackingResult.State narratedTrackingState;
    private BoardTrackingResult.State pendingTrackingState;
    private long pendingTrackingSinceMs;
    private long lastTrackingAnnouncementMs;
    private static final long MIN_TRACKING_ANNOUNCEMENT_GAP_MS = 6000L;
    private SpeechRecognizer speechRecognizer;
    private Intent speechIntent;
    private Button assistantMicButton;
    private TextView detectedPartsList;
    private Button demoModeButton;
    private volatile boolean emptyBoardCaptured;   // this session
    private volatile boolean positivePinned, groundPinned;   // supply lead recorded, no longer re-read
    private int positiveSteady, groundSteady;   // frames in a row the lead was read in one place
    private static final int PIN_SIGHTINGS = 10, MOVE_SIGHTINGS = 20;
    private Elsewhere positiveElsewhere, groundElsewhere;

    /** Where a pinned lead keeps being read instead, and how many times in a row. */
    private static final class Elsewhere {
        final PowerLeadDetector.Lead lead;
        final int count;

        Elsewhere(PowerLeadDetector.Lead lead, int count) {
            this.lead = lead;
            this.count = count;
        }
    }
    private volatile BoardTrackingOverlayView.RailGuides latestRailGuides;
    private final ResistorLeadDetector resistorDetector = new ResistorLeadDetector();
    // Hole names (A-J, 1..30) follow the wearer's view; the board may lie either way round.
    private static final int BOARD_COLUMNS = 30;
    private static final String BOARD_PREFS = "board_layout";
    private static final String[] LANDMARK_HOLES = {"A1", "A30", "J1", "J30"};
    private volatile int videoRotation;
    private volatile boolean boardTurnedAround;
    private volatile BreadboardLattice latestLattice;
    private final PowerLeadDetector powerDetector = new PowerLeadDetector();
    private final JumperWireDetector jumperDetector = new JumperWireDetector();
    private final PartBodyDetector partDetector = new PartBodyDetector();
    private final com.goeum.bonusglass.partb.vision.OledScreenDetector oledDetector =
            new com.goeum.bonusglass.partb.vision.OledScreenDetector();
    private volatile boolean circuitHasOled;
    private volatile double[] latestOledBox;
    // Adaptive scaffolding: the help level for the current problem and where to look.
    private final com.goeum.bonusglass.partb.scaffolding.HintLadder hintLadder =
            new com.goeum.bonusglass.partb.scaffolding.HintLadder();
    private volatile com.goeum.bonusglass.partb.evaluation.CircuitEvaluation latestEvaluation;
    private volatile int hintLevel;
    private volatile String hintProblem;
    private String readingProblem;   // what the latest evaluation says is wrong, held or not
    private long readingSinceMs;
    private static final long PROBLEM_SETTLE_MS = com.goeum.bonusglass.partb.scaffolding.HintLadder.SETTLE_MS;
    private volatile double[] hintBox;          // lattice columns/rows, or null
    // The area the assistant pointed at after looking at the photo, and until when it shows.
    private volatile double[] aiBox;
    private volatile long aiBoxUntilMs;
    private volatile String aiSeen;
    private volatile String aiLookKind;
    // The Connections panel in words, for the assistant: what is proven, what is still open.
    private volatile String connectionProgress;
    // Connections the assistant judged from the photo; shown apart from the Arduino's proof.
    private volatile java.util.Set<String> aiSeenNets = java.util.Collections.emptySet();
    private volatile java.util.Set<String> aiWrongNets = java.util.Collections.emptySet();   // kind of the look that came with the pending reply
    /** Checklist state of each reference net, by net id, for the dashboard. */
    private volatile java.util.Map<String, String> netStates = java.util.Collections.emptyMap();
    /** Last line sent to the glasses display, for the dashboard. */
    private volatile String glassesLine = "";
    private com.goeum.bonusglass.partb.scaffolding.BuildGuide buildGuide;
    // Wires and parts the assistant saw in the photo that the camera pipeline missed.
    private volatile List<String> aiAlsoSeen = new ArrayList<>();
    // Checklist items the assistant ticked after seeing them or asking the learner.
    private final java.util.Set<String> aiChecked = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static final long AI_BOX_MS = 25_000L;
    private volatile float[] hintFrameCorners;  // normalized frame corners, or null
    private volatile long lastHandsActiveMs = -1;
    private volatile int reportedHintLevel;
    private boolean voiceListening;
    private volatile String awaitingAnswerKey;   // question line that opens the mic when finished
    private boolean listeningForAnswer;
    private final com.goeum.bonusglass.partb.scaffolding.PendingQuestion pendingQuestion =
            new com.goeum.bonusglass.partb.scaffolding.PendingQuestion();
    private volatile com.goeum.bonusglass.partb.session.SessionLog sessionLog;
    private final Object levelLock = new Object();
    private String loggedProblem;
    private int loggedLevel;
    // Study condition: "progressive" keeps the assistant within the help level, "direct" does not.
    private String condition = "progressive";
    private volatile boolean enforce = true;
    // Study toggles: the assistant's boxes, and its unprompted looks at the board.
    private volatile boolean aiBoxes = true;
    private boolean aiEvents = true;
    private volatile String aiBoxKind;
    private String aiBoxAction;
    private CharSequence lineBeforeListening;
    private boolean speechBegan;
    private volatile com.goeum.bonusglass.agent.GlassesVoice glassesVoice;
    private Button answerModeButton;
    private static final String ANSWER_PREFS = "answers";
    private static final String ANSWER_AUTO = "auto";
    private static final long ANSWER_ONSET_MS = 3000L;   // later speech is the room
    /** Hands counted as on the board for this long after the last busy sample. */
    private static final long HANDS_RECENT_MS = 3000L;
    private static final float HEAD_MOVING_SHIFT = .08f;   // of the frame per sample: a head turn, overlay would lag
    private static final int BUSY_SAMPLES_FOR_WORK = 3;
    /** How long the yellow box may stay without a fresh grid fit. */
    private static final long HINT_HOLD_MS = 2000L;
    private static final String DEMO_PREFS = "assembly_demo";
    private static final String DEMO_ON = "demo_on";
    private static final long DEMO_FIRST_HINT_MS = 15_000L;
    private static final long DEMO_NEXT_HINT_MS = 10_000L;
    private static final long DEMO_STALL_MS = 30_000L;
    private long lastHintFitMs;
    private int busySamples;
    /** The screen state the assistant last heard about, to report changes once. */
    private com.goeum.bonusglass.partb.vision.OledScreenDetector.State reportedOled;
    private volatile boolean screenLitSeen;   // lit since last seen dark
    private OledScreenDetector.State screenNow;   // for the parts list, power or not
    private int litSamples;
    // Glare on a hand or wire can read lit for a frame or two; a real screen stays lit.
    private static final int LIT_SAMPLES_TO_TRUST = 6;
    private volatile com.goeum.bonusglass.partb.vision.OledScreenDetector.State latestOled =
            com.goeum.bonusglass.partb.vision.OledScreenDetector.State.NOT_SEEN;
    private volatile PartBodyDetector.Result latestParts;
    private volatile List<JumperWireDetector.Jumper> latestJumpers = new ArrayList<>();
    // Parts already spoken about this session; later sightings only tick the checklist.
    private final java.util.Set<String> announcedParts = new java.util.HashSet<>();
    private String shownPartsList = "";
    private String sentGlassesPartsList;
    private final com.goeum.bonusglass.partb.scaffolding.ButtonCheck buttonCheck =
            new com.goeum.bonusglass.partb.scaffolding.ButtonCheck();
    private Thread buttonCheckThread;
    private volatile boolean arduinoReporting;
    private volatile boolean arduinoDisplayAnswers;
    private volatile boolean buttonCheckReady;
    private final com.goeum.bonusglass.partb.scaffolding.StallWatch stallWatch =
            new com.goeum.bonusglass.partb.scaffolding.StallWatch();
    private volatile boolean arduinoDisplayProven;
    // What the checklist and the model are told; the overlay draws only the current sightings,
    // because a remembered position no longer matches the picture once the camera moves.
    private final SightingMemory<ResistorDetectionResult> resistorMemory =
            new SightingMemory<ResistorDetectionResult>(FORGET_AFTER_UNSEEN_FRAMES)
                    .byMostCommon(r -> r.terminalA + "-" + r.terminalB);
    private final SightingMemory<FootprintSelector.Led> ledMemory =
            new SightingMemory<FootprintSelector.Led>(FORGET_AFTER_UNSEEN_FRAMES)
                    .byMostCommon(l -> l.holeA + "-" + l.holeB);
    private final SightingMemory<FootprintSelector.Button> buttonMemory =
            new SightingMemory<>(FORGET_AFTER_UNSEEN_FRAMES, MainActivity::sameButton)
                    .byMostCommon(b -> b.sideA[0] + "-" + b.sideB[0]);
    private final SightingMemory<PowerLeadDetector.Lead> positiveMemory =
            new SightingMemory<PowerLeadDetector.Lead>(FORGET_AFTER_UNSEEN_FRAMES).byMostCommon(l -> l.railHole);
    private final SightingMemory<PowerLeadDetector.Lead> groundMemory =
            new SightingMemory<PowerLeadDetector.Lead>(FORGET_AFTER_UNSEEN_FRAMES).byMostCommon(l -> l.railHole);
    private final SightingMemory<JumperWireDetector.Jumper> jumperMemory =
            new SightingMemory<>(FORGET_AFTER_UNSEEN_FRAMES, JumperWireDetector::sameWire)
                    .byMostCommon(j -> j.color + " " + j.key());
    private volatile PowerLeadDetector.Result latestPower;
    private volatile boolean circuitHasResistor = true;
    private final com.goeum.bonusglass.partb.board.BreadboardDefinition boardDefinition =
            BreadboardLattice.definition(BOARD_COLUMNS);
    private Button boardOrientationButton;
    private final AtomicBoolean baselineCaptureRequested = new AtomicBoolean();
    private volatile ResistorDetectionResult latestResistorDetection;
    private volatile H264Decoder h264Decoder;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final AtomicBoolean trackingFramePending = new AtomicBoolean();
    private final PlanarBreadboardTracker boardTracker = new PlanarBreadboardTracker(
            new BoardRegion(.18f, .24f, .58f, .58f));
    private volatile HandlerThread trackingThread;
    private volatile Handler trackingHandler;
    private volatile int trackingGeneration;
    private boolean visionAvailable;
    private boolean visionAnalysisEnabled = true;
    private volatile double latestStreamFps;
    private final StreamMetrics streamMetrics = new StreamMetrics();
    // Replay behind a public URL: sent as X-Access-Code. Launch extra only, never saved or logged.
    private volatile String streamAccessCode;
    private volatile String streamSource = "unknown";   // live-glasses or replay (X-Stream-Source) once connected
    private ResearchDashboardServer dashboardServer;
    private static final long TRACKING_SAMPLE_INTERVAL_MS = 250L;
    // Frames with a fitted hole grid, about 20 seconds at the measured analysis rate.
    private static final int FORGET_AFTER_UNSEEN_FRAMES = 30;
    private volatile AssemblyAgent agent;
    private final ScanTriggerPolicy scanTriggers = new ScanTriggerPolicy();
    private final BoardActivityMeter activityMeter = new BoardActivityMeter();
    private final AtomicReference<CompletableFuture<BoardSnapshot>> pendingScan =
            new AtomicReference<>();
    private static final long AGENT_SCAN_TIMEOUT_MS = 4000L;
    private static final int AGENT_IMAGE_WIDTH = 800;
    private static final int AGENT_IMAGE_HEIGHT = 500;
    // A board crop from a 12 MP still holds roughly this much real detail.
    private static final int AGENT_STILL_WIDTH = 1200;
    private static final int AGENT_STILL_HEIGHT = 900;
    private static final int SNAPSHOT_PORT = 8082;
    private volatile String snapshotUrl;
    // Digital zoom that follows the board (real glasses only).
    private volatile AutoZoom autoZoom;
    private volatile String cameraControlUrl;
    private boolean autoZoomOn = true;
    private Button autoZoomButton;
    // The stream can drop (USB hiccup, glasses busy); reconnect on our own unless the user
    // pressed Disconnect. Frames are what everything else waits for.
    private volatile boolean userDisconnected;
    private static final long RECONNECT_DELAY_MS = 2000L;
    private static final double FIT_MARGIN = 1.35;
    private volatile long lastFrameAtMs;

    // Registration of the see-through display with the real board (one homography per eye).
    private static final String CALIBRATION_PREFS = "glasses_calibration";
    // Saved for the whole sensor, so any zoom reuses it; the per-eye nudge corrects the distance
    // to the board, which changes from place to place.
    private static final String[] EYES = {"left_sensor", "right_sensor"};
    private static final int NUDGE = 2;   // calibrationEye while nudging
    private static final String[] EYE_NAMES = {"left", "right"};
    // Width / height of the unrotated video frame and of one eye's drawing area on the X3 Pro
    // (640 x 399 px below the status strip).
    private static final float CAMERA_ASPECT = 1280f / 960f;
    private static final float EYE_DISPLAY_ASPECT = 640f / 399f;
    private static final long CALIBRATION_SAMPLE_WINDOW_MS = 1500L;   // frames are analyzed about every 0.6 s
    private static final long CALIBRATION_LAG_MS = 500L;
    private static final double MAX_NUDGE = .35;
    private volatile GlassesDisplayClient glassesDisplay;
    private final DisplayCalibration[] eyeCalibrations = new DisplayCalibration[2];   // for the current window
    private final DisplayCalibration[] sensorCalibrations = new DisplayCalibration[2];
    private final double[][] nudges = new double[2][2];
    private volatile double[] cameraWindowNow = {.5, .5, 1};
    private volatile String overlayEye = "right";   // left, right or both; pref overlay_eye
    private final java.util.ArrayDeque<float[]> recentBoardCenters = new java.util.ArrayDeque<>();
    private View calibrationPanel;
    private TextView calibrationInstruction;
    private volatile int calibrationEye = -1;
    private int calibrationTarget;
    private final List<float[]> calibrationCamera = new ArrayList<>();
    private final List<float[]> calibrationDisplay = new ArrayList<>();
    private volatile boolean boardOverlayShown;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        visionAvailable = OpenCVLoader.initLocal();
        visionAnalysisEnabled = !getIntent().getBooleanExtra("disable_vision", false);
        Log.i("BoardTracker", "OpenCV initialized=" + visionAvailable);
        // For trying voices: --es assembly.voice <name> --es assembly.say "<line>"
        String voiceExtra = getIntent().getStringExtra("assembly.voice");
        if (voiceExtra != null) VoiceNarrator.setPreferredVoice(this, voiceExtra);
        narrator = new VoiceNarrator(this);
        narrator.setLineListener(key -> runOnUiThread(() -> {
            if (key.equals(awaitingAnswerKey)) {
                awaitingAnswerKey = null;
                listenForAnswer();
            }
        }));
        String sayExtra = getIntent().getStringExtra("assembly.say");
        if (sayExtra != null) {
            // After the opening line, which would otherwise take its place.
            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(
                    () -> {
                        String key = "voice-try-" + System.nanoTime();
                        noteQuestion(key, sayExtra);
                        narrator.speak(key, sayExtra, true);
                    }, 7000);
        }
        setContentView(R.layout.activity_main);

        endpoint = findViewById(R.id.endpoint);
        assistantServer = findViewById(R.id.assistantServer);
        assistantCode = findViewById(R.id.assistantCode);
        status = findViewById(R.id.status);
        video = findViewById(R.id.video);
        videoTexture = findViewById(R.id.videoTexture);
        boardTrackingOverlay = findViewById(R.id.boardTrackingOverlay);
        bbot = findViewById(R.id.bbotOverlay);
        coverageSummary = findViewById(R.id.coverageSummary);
        circuitGraphSummary = findViewById(R.id.circuitGraphSummary);
        assistantMessage = findViewById(R.id.assistantMessage);
        assistantInput = findViewById(R.id.assistantInput);
        assistantMicButton = findViewById(R.id.assistantMicButton);
        detectedPartsList = findViewById(R.id.detectedPartsList);
        demoModeButton = findViewById(R.id.demoModeButton);
        answerModeButton = findViewById(R.id.answerModeButton);
        updateAnswerModeLabel();
        answerModeButton.setOnClickListener(view -> {
            getSharedPreferences(ANSWER_PREFS, MODE_PRIVATE).edit()
                    .putBoolean(ANSWER_AUTO, !answersAuto()).apply();
            updateAnswerModeLabel();
        });
        applyDemoTiming();
        demoModeButton.setOnClickListener(view -> {
            getSharedPreferences(DEMO_PREFS, MODE_PRIVATE).edit()
                    .putBoolean(DEMO_ON, !isDemoOn()).apply();
            applyDemoTiming();
        });
        voiceMuteButton = findViewById(R.id.voiceMuteButton);
        Button voiceRepeatButton = findViewById(R.id.voiceRepeatButton);
        Button captureEmptyBoardButton = findViewById(R.id.captureEmptyBoardButton);
        Button resetWireDetectionButton = findViewById(R.id.resetWireDetectionButton);
        calibrationPanel = findViewById(R.id.calibrationPanel);
        calibrationInstruction = findViewById(R.id.calibrationInstruction);
        findViewById(R.id.calibrateGlassesButton).setOnClickListener(view -> startCalibration(false));
        findViewById(R.id.calibrateGlassesButton).setOnLongClickListener(view -> {
            startCalibration(true);
            return true;
        });
        findViewById(R.id.fitCameraButton).setOnClickListener(view -> fitCameraToGlassesScreen());
        autoZoomButton = findViewById(R.id.autoZoomButton);
        autoZoomOn = getSharedPreferences(BOARD_PREFS, MODE_PRIVATE).getBoolean("auto_zoom", true);
        streamAccessCode = getIntent().getStringExtra("assembly.stream_code");
        String eyeExtra = getIntent().getStringExtra("assembly.overlay_eye");   // left / right / both
        if (eyeExtra != null) getSharedPreferences(CALIBRATION_PREFS, MODE_PRIVATE).edit().putString("overlay_eye", eyeExtra).apply();
        String zoomExtra = getIntent().getStringExtra("assembly.auto_zoom");   // field trials: on / off
        if (zoomExtra != null) {
            autoZoomOn = zoomExtra.equals("on");
            getSharedPreferences(BOARD_PREFS, MODE_PRIVATE).edit().putBoolean("auto_zoom", autoZoomOn).apply();
        }
        autoZoomButton.setText(autoZoomOn ? "Zoom auto" : "Zoom off");
        autoZoomButton.setOnClickListener(view -> {
            autoZoomOn = !autoZoomOn;
            getSharedPreferences(BOARD_PREFS, MODE_PRIVATE).edit().putBoolean("auto_zoom", autoZoomOn).apply();
            autoZoomButton.setText(autoZoomOn ? "Zoom auto" : "Zoom off");
            if (autoZoomOn) startAutoZoom();
            else new Thread(this::stopAutoZoom, "auto-zoom").start();
        });
        if (visionAvailable && resistorDetector.loadBaseline(getFilesDir(), BOARD_COLUMNS)) {
            Log.i("ResistorDetector", "Loaded saved empty-board baseline");
        }
        boardOrientationButton = findViewById(R.id.boardOrientationButton);
        boardTurnedAround = getSharedPreferences(BOARD_PREFS, MODE_PRIVATE)
                .getBoolean("turned_around", false);
        updateBoardOrientationLabel();
        boardOrientationButton.setOnClickListener(view -> {
            boardTurnedAround = !boardTurnedAround;
            getSharedPreferences(BOARD_PREFS, MODE_PRIVATE).edit()
                    .putBoolean("turned_around", boardTurnedAround).apply();
            updateBoardOrientationLabel();
            // Hole names change, so earlier answers no longer apply.
            resistorDetector.reset();
            latestResistorDetection = null;
            boardTrackingOverlay.setResistorDetection(null);
            powerDetector.reset();
            latestPower = null;
            boardTrackingOverlay.setNotice(null);
            jumperDetector.reset();
            latestJumpers = new ArrayList<>();
            partDetector.reset();
            latestParts = null;
            forgetSightings();
        });
        findViewById(R.id.calibrationOkButton).setOnClickListener(view -> {
            // The video runs behind the head: use frames that arrive after the press.
            long pressedAt = SystemClock.elapsedRealtime();
            view.setEnabled(false);
            calibrationInstruction.setText("Hold still…");
            view.postDelayed(() -> {
                view.setEnabled(true);
                confirmCalibrationPoint(pressedAt + CALIBRATION_LAG_MS);
            }, CALIBRATION_LAG_MS + 1300);
        });
        findViewById(R.id.calibrationCancelButton).setOnClickListener(view -> finishCalibration(false));
        loadCalibration();
        deviceName = findViewById(R.id.deviceName);
        sessionName = findViewById(R.id.sessionName);
        dashboardAddress = findViewById(R.id.dashboardAddress);

        AssemblySessionConfig sessionConfig = AssemblySessionConfig.from(getIntent());
        CircuitDefinition circuit = sessionConfig == null
                ? null : CircuitCatalog.find(sessionConfig.circuitId);
        if (circuit == null) {
            finish();
            return;
        }
        activeCircuit = circuit;
        // A detector for a part the circuit does not have can only produce false sightings.
        circuitHasResistor = circuit.hasComponentType("RESISTOR");
        partDetector.setLedExpected(circuit.hasComponentType("LED"));
        circuitHasOled = circuit.hasComponentType("OLED_DISPLAY");
        showUnobservedCircuit(circuit);
        createAgent(circuit);
        startSessionLog(circuit);
        buildGuide = com.goeum.bonusglass.partb.scaffolding.BuildGuide.create(circuit.id,
                findViewById(R.id.buildGuidePanel), findViewById(R.id.buildGuideTitle),
                findViewById(R.id.buildGuideImage), findViewById(R.id.buildGuideText),
                findViewById(R.id.buildGuideLeft), findViewById(R.id.buildGuideRight),
                (spoken, glasses) -> {   // the panel shows the words; the chat keeps answers and hints
                    sendAgentGuidance(0, glasses);
                    narrator.interrupt();
                    narrator.speak("guide-" + System.nanoTime(), spoken, true);
                });
        if (buildGuide != null) buildGuide.ask();
        sessionName.setText(circuit.name + " · "
                + (AssemblySessionConfig.MODE_DEMO.equals(sessionConfig.inputMode)
                ? "Demo mode" : "X3 Pro"));
        startDashboard();


        Button connectButton = findViewById(R.id.connectButton);
        Button disconnectButton = findViewById(R.id.disconnectButton);
        Button assistantAskButton = findViewById(R.id.assistantAskButton);

        String savedEndpoint = getPreferences(0).getString("endpoint", "http://127.0.0.1:8080/frames");
        endpoint.setText(savedEndpoint);
        assistantServer.setText(getPreferences(0).getString("assistant_server", BuildConfig.AGENT_SERVER_URL));
        assistantCode.setText(getPreferences(0).getString("assistant_code", ""));
        applyAssistantServer();

        if (AssemblySessionConfig.MODE_DEMO.equals(sessionConfig.inputMode)) {
            status.setText("No video yet");
        }

        connectButton.setOnClickListener(view -> {
            userDisconnected = false;
            applyAssistantServer();
            connect();
        });
        // Addresses were checked during setup; open them only to switch to another server.
        View connectionPanel = findViewById(R.id.connectionPanel);
        Button connectionToggle = findViewById(R.id.connectionToggle);
        connectionToggle.setOnClickListener(view -> {
            boolean open = connectionPanel.getVisibility() != View.VISIBLE;
            connectionPanel.setVisibility(open ? View.VISIBLE : View.GONE);
            connectionToggle.setText(open ? "Connection ▾" : "Connection ▸");
        });
        if (AssemblySessionConfig.MODE_X3_PRO.equals(sessionConfig.inputMode)) {
            mainHandler.post(connectButton::performClick);
        }
        disconnectButton.setOnClickListener(view -> {
            userDisconnected = true;
            slog("disconnect", "why", "button");
            disconnect();
            status.setText("Disconnected");
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        });
        assistantAskButton.setOnClickListener(view -> answerCircuitQuestion("typed"));
        assistantMicButton.setOnClickListener(view -> startVoiceQuestion());
        configureSpeechRecognition();
        voiceMuteButton.setOnClickListener(view -> {
            narrator.toggleMuted();
            updateVoiceMuteLabel();
        });
        voiceRepeatButton.setOnClickListener(view -> narrator.repeat());
        captureEmptyBoardButton.setOnClickListener(view -> {
            if (SystemClock.elapsedRealtime() - lastFrameAtMs > 1500) {
                String message = "I'm not getting the glasses video. Tap Connect and try again.";
                assistantMessage.setText("B·BOT · " + message);
                narrator.speak("baseline-no-video-" + System.nanoTime(), message, true);
                return;
            }
            baselineCaptureRequested.set(true);
            assistantMessage.setText("B·BOT · Hold the empty board still for a sec while I grab it.");
            // If no usable frame arrives soon, say why instead of waiting silently.
            mainHandler.postDelayed(() -> {
                if (!baselineCaptureRequested.getAndSet(false)) return;
                String message = SystemClock.elapsedRealtime() - lastFrameAtMs > 1500
                        ? "The glasses video stopped. Tap Connect and try again."
                        : latestLattice == null
                        ? "I can't make out the holes. Get the whole board in view and try again."
                        : "I still see parts on the board. Take them all off and try again.";
                assistantMessage.setText("B·BOT · " + message);
                narrator.speak("baseline-timeout-" + System.nanoTime(), message, true);
            }, 4000);
        });
        resetWireDetectionButton.setOnClickListener(view -> {
            emptyBoardCaptured = false;
            resistorDetector.reset();
            latestResistorDetection = null;
            forgetSightings();
            // Reset starts a new round: parts may be announced again, and the assistant's ticks
            // go too. Nothing else clears them, so a checked item stays checked.
            announcedParts.clear();
            aiChecked.clear();
            aiSeenNets = java.util.Collections.emptySet();
            aiWrongNets = java.util.Collections.emptySet();
            boardTrackingOverlay.setResistorDetection(null);
            showUnobservedCircuit(activeCircuit);
            assistantMessage.setText("B·BOT · Okay, I forgot the empty board.");
            updateDashboard();
        });
        updateVoiceMuteLabel();
        if (buildGuide == null) {   // with a guide, B·BOT's question is the greeting
            narrator.speak("assembly-open-" + circuit.id,
                    "Get the whole breadboard in view, and keep the power unplugged while you build.");
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        slog("disconnect", "why", "app_stopped");
        disconnect();
        status.setText("Paused: tap Connect to resume");
    }

    private void connect() {
        disconnect();
        applyAssistantServer();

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
        snapshotUrl = url.getProtocol() + "://" + url.getHost() + ":" + SNAPSHOT_PORT + "/snapshot";
        GlassesDisplayClient oldDisplay = glassesDisplay;
        if (oldDisplay != null) oldDisplay.shutdown();
        glassesDisplay = new GlassesDisplayClient(url.getHost(), SNAPSHOT_PORT);
        com.goeum.bonusglass.agent.GlassesVoice voice =
                new com.goeum.bonusglass.agent.GlassesVoice(url.getHost(), SNAPSHOT_PORT);
        glassesVoice = voice;
        startTapToTalkLoop(voice, connectionId);
        sentGlassesPartsList = null;   // a new connection has shown nothing yet
        if (eyeCalibrations[0] != null) glassesDisplay.setSeeThrough(true);
        startAutoZoom();

        final int session = connectionId;
        status.setText("Connecting...");
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        if ("/h264".equals(url.getPath())) {
            video.setVisibility(View.GONE);
            videoTexture.setVisibility(View.VISIBLE);
            connectH264(url, session);
            return;
        }

        videoTexture.setVisibility(View.GONE);
        video.setVisibility(View.VISIBLE);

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

                String reportedName = c.getHeaderField("X-Glass-Device");

                if (reportedName == null || reportedName.trim().isEmpty()) { reportedName = "Unknown glasses"; }

                final String connectedName = reportedName;
                final boolean rotateX3 =
                        "RayNeo X3 Pro".equalsIgnoreCase(connectedName);

                runOnUiThread(() -> {
                    if (connectionId == session) { deviceName.setText("Live video from " + connectedName); } });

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

                        Bitmap decoded = BitmapFactory.decodeByteArray(jpeg, 0, size);
                        if (decoded == null) {
                            throw new IOException("Incomplete JPEG");
                        }

                        final Bitmap frame;

                        if (rotateX3) {
                            Matrix matrix = new Matrix();
                            matrix.postRotate(90);

                            frame = Bitmap.createBitmap(
                                    decoded,
                                    0,
                                    0,
                                    decoded.getWidth(),
                                    decoded.getHeight(),
                                    matrix,
                                    true
                            );

                            if (frame != decoded) {
                                decoded.recycle();
                            }
                        } else {
                            frame = decoded;
                        }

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

    @SuppressLint("ThreadConstraint")
    private void connectH264(URL url, int session) {
        new Thread(() -> {
            HttpURLConnection c = null;
            H264Decoder decoder = null;
            Surface decoderSurface = null;

            try {
                streamMetrics.reset();
                streamSource = "unknown";
                c = (HttpURLConnection) url.openConnection();
                String code = streamAccessCode;
                if (code != null) c.setRequestProperty("X-Access-Code", code);
                c.setConnectTimeout(5000);
                c.setReadTimeout(5000);

                synchronized (this) {
                    if (connectionId != session) return;
                    connection = c;
                }

                if (c.getResponseCode() != 200) {
                    throw new IOException("HTTP " + c.getResponseCode());
                }

                String contentType = c.getContentType();
                if (!"application/x-bonusglass-h264".equals(contentType)) {
                    throw new IOException("Wrong H.264 endpoint: " + contentType);
                }

                String reportedName = c.getHeaderField("X-Glass-Device");
                if (reportedName == null || reportedName.trim().isEmpty()) {
                    reportedName = "Unknown glasses";
                }

                int width = readIntHeader(c, "X-Video-Width", 640);
                int height = readIntHeader(c, "X-Video-Height", 480);
                int rotation = readIntHeader(c, "X-Video-Rotation", 0);

                long surfaceDeadline = System.currentTimeMillis() + 3000;

                while (!videoTexture.isAvailable()
                        && System.currentTimeMillis() < surfaceDeadline) {
                    Thread.sleep(20);
                }

                if (!videoTexture.isAvailable() || videoTexture.getSurfaceTexture() == null) {
                    throw new IOException("Video texture is not ready");
                }

                videoTexture.getSurfaceTexture().setDefaultBufferSize(width, height);
                videoRotation = rotation;
                configureVideoTransform(width, height, rotation);

                decoderSurface = new Surface(videoTexture.getSurfaceTexture());
                decoder = new H264Decoder(width, height, 0, decoderSurface);

                synchronized (this) {
                    if (connectionId != session) {
                        decoder.close();
                        return;
                    }

                    h264Decoder = decoder;
                }

                if (visionAnalysisEnabled) {
                    startBoardTracking(session, decoderSurface, width, height);
                }

                final String connectedName = reportedName;
                runOnUiThread(() -> {
                    if (connectionId == session) {
                        deviceName.setText("Live H.264 video from " + connectedName);
                    }
                });

                long count = 0;
                long fpsWindowFrames = 0;
                long fpsWindowStarted = System.nanoTime();

                try (DataInputStream input = new DataInputStream(
                        new BufferedInputStream(c.getInputStream()))) {
                    String source = c.getHeaderField("X-Stream-Source");   // the glasses send none
                    streamSource = source == null ? "live-glasses" : source;

                    while (connectionId == session) {
                        int size = input.readInt();
                        long presentationTimeUs = input.readLong();
                        int flags = input.readInt();

                        if (size <= 0 || size > 2 * 1024 * 1024) {
                            throw new IOException("Invalid H.264 packet length: " + size);
                        }

                        byte[] packet = new byte[size];
                        input.readFully(packet);

                        boolean videoFrame = (flags & android.media.MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0;
                        boolean decoded = decoder.queuePacket(packet, presentationTimeUs, flags & 0xFFFF);
                        streamMetrics.record(size + 16, presentationTimeUs, videoFrame, decoded,
                                SystemClock.elapsedRealtimeNanos(), flags);
                        if (decoded && videoFrame) {
                            count++;
                            fpsWindowFrames++;
                        }

                        if (fpsWindowFrames >= 30) {
                            long now = System.nanoTime();
                            final long displayedCount = count;
                            final double fps = fpsWindowFrames * 1_000_000_000.0 / (now - fpsWindowStarted);
                            latestStreamFps = fps;

                            fpsWindowFrames = 0;
                            fpsWindowStarted = now;

                            runOnUiThread(() -> {
                                if (connectionId == session) {
                                    status.setText(String.format(
                                            java.util.Locale.US,
                                            "H.264 LIVE | %d frames | %.1f fps",
                                            displayedCount,
                                            fps
                                    ));
                                    updateDashboard();
                                }
                            });
                        }
                    }
                }
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
            } catch (Exception error) {
                final String message = error.getMessage() == null
                        ? error.getClass().getSimpleName()
                        : error.getMessage();

                runOnUiThread(() -> {
                    if (connectionId == session) {
                        status.setText("H.264 stopped · " + message + " · reconnecting…");
                        scheduleReconnect(session);
                    }
                });
            } finally {
                if (connectionId == session) {
                    stopBoardTracking();
                }
                if (decoder != null) {
                    decoder.close();
                    if (decoderSurface != null) {
                        decoderSurface.release();
                    }
                }

                synchronized (this) {
                    if (h264Decoder == decoder) {
                        h264Decoder = null;
                    }
                }

                if (c != null) {
                    c.disconnect();
                }
            }
        }, "h264-receiver").start();
    }

    private int readIntHeader(HttpURLConnection connection, String name, int fallback) {
        String value = connection.getHeaderField(name);

        if (value == null) {
            return fallback;
        }

        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private void disconnect() {
        if (autoZoom != null) new Thread(this::stopAutoZoom, "auto-zoom").start();
        connectionId++;
        glassesVoice = null;
        latestStreamFps = 0;
        streamMetrics.reset();
        stopBoardTracking();

        HttpURLConnection old = connection;
        connection = null;
        com.goeum.bonusglass.partb.session.SessionLog log = sessionLog;
        if (log != null) log.close();

        H264Decoder oldDecoder = h264Decoder;
        h264Decoder = null;

        if (oldDecoder != null) {
            oldDecoder.close();
        }

        if (old != null) new Thread(old::disconnect).start();
        video.setImageDrawable(null);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        videoTexture.setVisibility(View.GONE);
        video.setVisibility(View.VISIBLE);

        deviceName.setText("No glasses connected");
    }

    private void startBoardTracking(int session, Surface surface, int width, int height) {
        stopBoardTracking();
        if (!visionAvailable) {
            Log.e("BoardTracker", "Tracking disabled because OpenCV failed to initialize");
            return;
        }
        boardTracker.reset();
        int generation = ++trackingGeneration;
        HandlerThread thread = new HandlerThread("board-tracking");
        thread.start();
        trackingThread = thread;
        trackingHandler = new Handler(thread.getLooper());
        scheduleTrackingSample(session, generation, surface, width, height, 0L);
    }

    private void scheduleTrackingSample(int session, int generation, Surface surface,
                                        int width, int height, long delayMs) {
        mainHandler.postDelayed(() -> {
            if (connectionId != session || generation != trackingGeneration
                    || !surface.isValid()) return;
            Handler worker = trackingHandler;
            if (worker == null) return;
            if (!trackingFramePending.compareAndSet(false, true)) {
                scheduleTrackingSample(session, generation, surface, width, height,
                        TRACKING_SAMPLE_INTERVAL_MS);
                return;
            }

            Bitmap sample = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            try {
                PixelCopy.request(surface, sample, copyResult -> {
                    AutoZoom zoom = autoZoom;
                    if (copyResult == PixelCopy.SUCCESS && connectionId == session
                            && generation == trackingGeneration
                            && (zoom == null || !zoom.settling(SystemClock.elapsedRealtime()))) {
                        lastFrameAtMs = SystemClock.elapsedRealtime();
                        BoardTrackingResult result = boardTracker.analyze(sample);
                        followBoard(zoom, result);
                        boolean baselineCaptured = false;
                        ResistorDetectionResult resistorResult = null;
                        long stageStart = SystemClock.elapsedRealtime();
                        long[] stages = new long[6];
                        BreadboardLattice lattice = result.hasReliablePose() && result.holeCenters != null
                                ? BreadboardLattice.fit(result.holeCenters, result.boardCorners,
                                BOARD_COLUMNS, videoRotation, boardTurnedAround, latestLattice) : null;
                        if (lattice == null && result.hasReliablePose()) {
                            Log.i("BoardLattice", "fit failed: " + BreadboardLattice.lastFailure);
                        }
                        stages[0] = SystemClock.elapsedRealtime();
                        if (lattice != null) Log.d("BoardPose", lattice.poseSummary());
                        latestLattice = lattice;
                        boolean partsOnBoard = resistorDetector.sawBodyLastFrame()
                                || !latestJumpers.isEmpty();
                        if (result.hasReliablePose() && partsOnBoard
                                && baselineCaptureRequested.getAndSet(false)) {
                            // An "empty" photo with parts on it would hide those parts later.
                            Log.i("ResistorDetector", "Empty-board baseline refused: parts on the board");
                            runOnUiThread(() -> {
                                assistantMessage.setText("B·BOT · Hmm, the board isn't empty yet. Take off "
                                        + "the resistor and wires, then tap Empty board again.");
                                narrator.speak("baseline-refused-" + System.nanoTime(),
                                        "Hmm, the board isn't empty yet. Clear it off and try again.", true);
                            });
                        } else if (result.hasReliablePose() && lattice != null
                                && baselineCaptureRequested.getAndSet(false)) {
                            // Only frames with a fitted hole grid can be used; until then the
                            // request stays pending and the next good frame takes the photo.
                            if (result.boardCorners != null) {
                                emptyBoardCaptured = true;
                                baselineCaptured = true;
                            }
                            boolean resistorBaseline = resistorDetector.captureBaseline(sample, lattice)
                                    && resistorDetector.saveBaseline(getFilesDir());
                            Log.i("ResistorDetector", "Empty-board baseline "
                                    + (resistorBaseline ? "captured" : "could not be saved"));
                            runOnUiThread(() -> {
                                String message = resistorBaseline
                                        ? "Got the empty board! You can put the parts back."
                                        : "Hmm, I couldn't save the empty board. Try again?";
                                assistantMessage.setText("B·BOT · " + message);
                                narrator.speak("baseline-" + System.nanoTime(), message, true);
                            });
                        }
                        if (result.hasReliablePose()) {
                            java.util.Set<String> jumperEnds = new java.util.HashSet<>();
                            for (JumperWireDetector.Jumper j : latestJumpers) {
                                jumperEnds.add(j.holeA);
                                jumperEnds.add(j.holeB);
                            }
                            resistorResult = circuitHasResistor
                                    ? resistorDetector.detect(sample, lattice, jumperEnds)
                                    : ResistorDetectionResult.none("circuit has no resistor");
                            stages[1] = SystemClock.elapsedRealtime();
                            Log.i("ResistorDetector", resistorResult.detected
                                    ? resistorResult.terminalA + "-" + resistorResult.terminalB
                                    + " " + resistorResult.detail : resistorResult.detail);
                            PowerLeadDetector.Result power = powerDetector.detect(sample, lattice);
                            stages[2] = SystemClock.elapsedRealtime();
                            latestPower = power;
                            latestRailGuides = railGuides(lattice, power.stripes);
                            Log.i("PowerDetector", power.summary() + " | " + power.detail);
                            ResistorDetectionResult knownResistor = resistorResult.detected
                                    ? resistorResult : null;
                            jumperDetector.setExcludedAreas(partAreas(lattice));
                            List<JumperWireDetector.Jumper> jumpers = jumperDetector.detect(sample,
                                    lattice, knownResistor == null ? null : knownResistor.imageEndpoints);
                            latestJumpers = jumpers;
                            stages[3] = SystemClock.elapsedRealtime();
                            StringBuilder confirmedText = new StringBuilder();
                            for (JumperWireDetector.Jumper j : jumpers) {
                                confirmedText.append(j.color).append(' ').append(j.key()).append(", ");
                            }
                            Log.i("JumperDetector", jumpers.size() + " confirmed: " + confirmedText
                                    + "| " + jumperDetector.lastDetail());
                            // LED and button legs hide under their bodies; holes already used by
                            // the resistor or a wire cannot be theirs.
                            java.util.Set<String> taken = new java.util.HashSet<>(jumperEnds);
                            for (JumperWireDetector.Jumper j : jumpers) { taken.add(j.holeA); taken.add(j.holeB); }
                            if (knownResistor != null) {
                                taken.add(knownResistor.terminalA);
                                taken.add(knownResistor.terminalB);
                            }
                            PartBodyDetector.Result parts = partDetector.detect(sample, lattice, taken);
                            latestParts = parts;
                            if (circuitHasOled) {
                                com.goeum.bonusglass.partb.vision.OledScreenDetector.Result oled =
                                        oledDetector.detect(sample, lattice);
                                latestOled = oled.state;
                                if (oled.glassBox != null) latestOledBox = oled.glassBox;
                                Log.i("OledScreen", oled.state + " | " + oled.detail);
                            }
                            // Hands on the board give partial, wrong reads; keep what was known.
                            boolean handsOn = lastHandsActiveMs >= 0
                                    && SystemClock.elapsedRealtime() - lastHandsActiveMs < HANDS_RECENT_MS;
                            if (!handsOn) rememberSightings(lattice != null, resistorResult, power, jumpers, parts);
                            updateHint(lattice, SystemClock.elapsedRealtime());
                            stages[4] = SystemClock.elapsedRealtime();
                            Log.i("FrameTiming", String.format(Locale.US,
                                    "tracker=%d grid=%d resistor=%d power=%d jumper=%d parts=%d ms",
                                    result.processingTimeMs, stages[0] - stageStart, stages[1] - stages[0],
                                    stages[2] - stages[1], stages[3] - stages[2], stages[4] - stages[3]));
                            Log.i("PartDetector", "LED " + (parts.led == null ? "-" : parts.led.holeA + "-"
                                    + parts.led.holeB) + ", button " + describeButtons(parts.buttons) + " | " + parts.detail);
                        }
                        if (!result.hasReliablePose()) clearStaleHint(SystemClock.elapsedRealtime());
                        handleScanTriggers(sample, result);
                        updateGlassesOverlay(result);
                        dumpTrackingFrameIfRequested(sample, result);
                        final boolean capturedForUi = baselineCaptured;
                        final ResistorDetectionResult resistorForUi = resistorResult;
                        Log.i("BoardTracker", result.state + " confidence="
                                + String.format(java.util.Locale.US, "%.2f", result.confidence)
                                + " latencyMs=" + result.processingTimeMs
                                + String.format(java.util.Locale.US, " shift=%.3f", boardTracker.lastShift())
                                + " " + result.detail);
                        runOnUiThread(() -> {
                            if (connectionId == session && generation == trackingGeneration) {
                                latestTrackingResult = result;
                                boardTrackingOverlay.setTrackingResult(result);
                                bbot.setBoard(result.outlineOrBoard());
                                boardTrackingOverlay.setMoving(boardTracker.lastShift() > HEAD_MOVING_SHIFT);
                                boardTrackingOverlay.setLandmarks(landmarks(lattice), LANDMARK_HOLES);
                                updateAssistantForTracking(result);
                                if (capturedForUi) {
                                    assistantMessage.setText("B·BOT · Got the empty board! "
                                            + "Now put in one colored wire.");
                                    narrator.speak("empty-board-captured",
                                            "Got the empty board! Now put in one colored wire.");
                                }
                                if (resistorForUi != null) {
                                    updateObservedResistor(resistorForUi);
                                }
                                if (result.hasReliablePose()) {
                                    updateCircuitProgress();
                                }
                                updateDashboard();
                            }
                        });
                    } else if (copyResult != PixelCopy.SUCCESS) {
                        Log.w("BoardTracker", "PixelCopy failed: " + copyResult);
                    }
                    sample.recycle();
                    if (generation == trackingGeneration) {
                        trackingFramePending.set(false);
                    }
                    scheduleTrackingSample(session, generation, surface, width, height,
                            TRACKING_SAMPLE_INTERVAL_MS);
                }, worker);
            } catch (RuntimeException error) {
                sample.recycle();
                trackingFramePending.set(false);
                Log.w("BoardTracker", "Unable to sample decoder surface", error);
                scheduleTrackingSample(session, generation, surface, width, height,
                        TRACKING_SAMPLE_INTERVAL_MS);
            }
        }, delayMs);
    }

    private void stopBoardTracking() {
        trackingGeneration++;
        scanTriggers.reset();
        activityMeter.reset();
        CompletableFuture<BoardSnapshot> waiting = pendingScan.getAndSet(null);
        if (waiting != null) waiting.complete(BoardSnapshot.unavailable("agent_request",
                "the glasses video is disconnected"));
        trackingFramePending.set(false);
        boardTracker.reset();
        latestTrackingResult = null;
        HandlerThread oldThread = trackingThread;
        trackingThread = null;
        trackingHandler = null;
        if (oldThread != null) oldThread.quitSafely();
        if (boardTrackingOverlay != null) {
            mainHandler.post(boardTrackingOverlay::clearTracking);
            mainHandler.post(() -> bbot.setBoard(null));
        }
    }

    private void showUnobservedCircuit(CircuitDefinition circuit) {
        coverageSummary.setText("Progress · 0 / " + circuit.referenceNets.size());
        StringBuilder graph = new StringBuilder("Current circuit graph · no wires seen yet\n");
        for (com.goeum.bonusglass.partb.circuit.CircuitDefinition.ReferenceNet net : circuit.referenceNets) {
            graph.append("○ ").append(net.label).append(" · UNKNOWN\n");
        }
        circuitGraphSummary.setText(withFootnote(graph.toString().trim(), "arduino-dino-game".equals(circuit.id)
                ? "Confirmed by Arduino 0 · by the screen 0 · Seen by AI 0" : null));
        updateDashboard();
    }

    /** The list, with a small gray note under it. */
    private static CharSequence withFootnote(String list, String note) {
        if (note == null) return list;
        android.text.SpannableStringBuilder text = new android.text.SpannableStringBuilder(list).append("\n\n");
        int start = text.length();
        text.append(note);
        text.setSpan(new android.text.style.RelativeSizeSpan(.8f), start, text.length(), 0);
        text.setSpan(new android.text.style.ForegroundColorSpan(0xFF87909F), start, text.length(), 0);
        return text;
    }

    /**
     * Evaluates what the camera currently sees (resistor, supply wires) against the circuit
     * and shows the progress. Jumper wires and LEDs are not recognized yet, so connections
     * that depend on them stay UNKNOWN or MISSING rather than being guessed.
     */
    private void updateCircuitProgress() {
        VisionObservation.Seen seen = new VisionObservation.Seen();
        ResistorDetectionResult resistor = resistorMemory.current();
        if (resistor != null) seen.resistorHoles = new String[]{resistor.terminalA, resistor.terminalB};
        PowerLeadDetector.Lead positive = positiveLead(), ground = groundLead();
        if (positive != null) seen.positiveRailHole = positive.railHole;
        if (ground != null) seen.groundRailHole = ground.railHole;
        List<JumperWireDetector.Jumper> jumpers = jumperMemory.all();
        for (JumperWireDetector.Jumper j : jumpers) seen.jumpers.add(new String[]{j.holeA, j.holeB});
        // LED and button legs hide under their bodies, so their holes are only guesses. They stay
        // out of the circuit check: their connections read UNKNOWN, never falsely done or wrong.
        FootprintSelector.Led led = ledMemory.current();
        FootprintSelector.Button button = buttonMemory.current();
        boardTrackingOverlay.setParts(latestParts);
        boardTrackingOverlay.setPowerLeads(latestPower);
        boardTrackingOverlay.setRailGuides(latestRailGuides);
        boardTrackingOverlay.setJumpers(latestJumpers);
        VisionObservation.Outcome outcome;
        try {
            outcome = VisionObservation.evaluate(activeCircuit, boardDefinition, seen);
        } catch (IllegalArgumentException error) {
            Log.w("CircuitProgress", "Observation outside the board definition", error);
            return;
        }
        com.goeum.bonusglass.partb.evaluation.CircuitEvaluation e = outcome.evaluation;
        latestEvaluation = e;
        logVerdictChange(seen, e);
        if (!"arduino-dino-game".equals(activeCircuit.id)) coverageSummary.setText(String.format(Locale.US,
                "Coverage · %.0f%%", e.coverage * 100));
        // Only the controlled LED scenarios have a calibrated camera-to-component profile.
        // New scenario definitions remain honest UNKNOWNs until their own multi-part detectors exist.
        boolean controlledLedProfile = "led-button".equals(activeCircuit.id)
                || "led-basic-mvp".equals(activeCircuit.id);
        StringBuilder text = new StringBuilder("Parts on the board\n");
        if (controlledLedProfile) {
            text.append(check(seen.resistorHoles != null)).append("Resistor")
                    .append(resistor == null ? "" : " · around columns " + columnOf(resistor.terminalA)
                            + "–" + columnOf(resistor.terminalB)).append('\n');
            // Leg holes of these parts are estimates, so only their rough place is shown.
            text.append(check(led != null)).append("Red LED")
                    .append(led == null ? "" : " · around column " + columnOf(led.holeA))
                    .append('\n');
            text.append(check(button != null)).append("Push button")
                    .append(button == null ? "" : " · around column " + columnOf(button.sideA[0]))
                    .append('\n');
            appendSupplyLines(text, seen);
            if (jumpers.isEmpty()) text.append(check(false)).append("Jumper wires\n");
            for (JumperWireDetector.Jumper j : jumpers) {
                text.append(check(true)).append(capitalize(j.color)).append(" wire · ").append(j.holeA)
                        .append("–").append(j.holeB).append('\n');
            }
        } else if ("arduino-dino-game".equals(activeCircuit.id)) {
            // Buttons, supply wires and board jumpers are recognized; the OLED and the wires that
            // leave the board for the Arduino are not, so their connections stay UNKNOWN.
            List<FootprintSelector.Button> buttons = buttonMemory.all();
            buttons.sort((x, y) -> Integer.compare(Integer.parseInt(x.sideA[0].substring(1)), Integer.parseInt(y.sideA[0].substring(1))));
            String[] names = {"First push button", "Second push button"};
            for (int i = 0; i < names.length; i++) {
                FootprintSelector.Button b = i < buttons.size() ? buttons.get(i) : null;
                text.append(check(b != null)).append(names[i])
                        .append(b == null ? "" : " · around column " + columnOf(b.sideA[0])).append('\n');
            }
            com.goeum.bonusglass.partb.vision.OledScreenDetector.State oled = screenState();
            text.append(check(oled != com.goeum.bonusglass.partb.vision.OledScreenDetector.State.NOT_SEEN))
                    .append("I2C OLED display")
                    .append(oled == com.goeum.bonusglass.partb.vision.OledScreenDetector.State.LIT ? " · screen on"
                            : oled == com.goeum.bonusglass.partb.vision.OledScreenDetector.State.DARK
                            ? " · screen dark (with power on, check SDA and SCL)" : "")
                    .append('\n');
            appendSupplyLines(text, seen);
            for (JumperWireDetector.Jumper j : jumpers) {
                text.append(check(true)).append(capitalize(j.color)).append(" wire · ").append(j.holeA)
                        .append("–").append(j.holeB).append('\n');
            }
        } else {
            for (ComponentDefinition component : activeCircuit.components) {
                text.append("○ ").append(component.label).append(" · visual profile not configured\n");
            }
        }
        text.append("\nConnections\n");
        boolean gameCircuit = "arduino-dino-game".equals(activeCircuit.id);
        java.util.Set<String> proven = gameCircuit
                ? com.goeum.bonusglass.partb.scaffolding.GameWiringProof.provenNets(
                        arduinoDisplayProven, buttonCheck.done())
                : java.util.Collections.emptySet();
        java.util.Set<String> seenByAi = aiSeenNets, wrongByAi = aiWrongNets;
        java.util.Set<String> byScreen = new java.util.HashSet<>(gameCircuit
                ? com.goeum.bonusglass.partb.scaffolding.GameWiringProof.screenNets(screenLitSeen)
                : java.util.Collections.<String>emptySet());
        byScreen.removeAll(proven);
        String sources = null;
        if (gameCircuit) {
            int onlySeen = 0;
            for (String id : seenByAi) {
                if (!proven.contains(id) && !byScreen.contains(id) && !wrongByAi.contains(id)) onlySeen++;
            }
            int total = activeCircuit.referenceNets.size();
            int done = proven.size() + byScreen.size() + onlySeen;
            coverageSummary.setText(String.format(Locale.US, "Progress · %d / %d", done, total));
            sources = String.format(Locale.US, "Confirmed by Arduino %d · by the screen %d · Seen by AI %d%s",
                    proven.size(), byScreen.size(), onlySeen, arduinoReporting ? "" : " · no Arduino connected");
        } else {   // the counts go small under the list; the box keeps only the percentage
            sources = String.format(Locale.US, "%d done · %d missing · %d unknown · %d incorrect",
                    e.satisfied.size(), e.missing.size(), e.unknown.size(), e.incorrect.size());
        }
        List<String> progressWords = new ArrayList<>();
        java.util.Map<String, String> states = new java.util.HashMap<>();
        for (com.goeum.bonusglass.partb.circuit.CircuitDefinition.ReferenceNet net : activeCircuit.referenceNets) {
            String state = "UNKNOWN";
            for (com.goeum.bonusglass.partb.circuit.CircuitDefinition.ElectricalConstraint c : e.satisfied)
                if (c.terminals.equals(net.terminals)) state = "DONE";
            for (com.goeum.bonusglass.partb.circuit.CircuitDefinition.ElectricalConstraint c : e.missing)
                if (c.terminals.equals(net.terminals)) state = "NOT YET";
            if (gameCircuit) {
                state = com.goeum.bonusglass.partb.scaffolding.GameWiringProof.state(
                        net.id, proven, byScreen, seenByAi, wrongByAi, state);
            }
            text.append(state.startsWith("DONE") ? "✓ " : state.equals("SEEN BY AI") ? "◐ "
                    : state.startsWith("LOOKS WRONG") ? "✕ " : "○ ").append(net.label).append(" · ")
                    .append(state).append('\n');
            progressWords.add(net.label + " " + state);
            states.put(net.id, state);
        }
        if (!states.equals(netStates)) slog("progress", "states", new java.util.TreeMap<>(states));
        netStates = states;
        connectionProgress = "connection progress (DONE = "
                + (gameCircuit ? "proven by the Arduino; DONE (screen on) = the camera sees the display lit, which proves its power, SDA and SCL" : "seen by the camera")
                + ", SEEN BY AI / LOOKS WRONG (AI) = your own earlier judgment from the photo"
                + ", UNKNOWN = not proven yet, NOT YET = seen missing): " + String.join(", ", progressWords);
        circuitGraphSummary.setText(withFootnote(text.toString().trim(), sources));

        updateDetectedList(jumpers, led != null, button != null,
                seen.positiveRailHole != null || aiChecked.contains("plus5v"),
                seen.groundRailHole != null || aiChecked.contains("gnd"));
    }

    /** Lines for the overlay: each side's red printed line, and its two rail rows marked + and -. */
    private BoardTrackingOverlayView.RailGuides railGuides(BreadboardLattice lattice,
                                                           PowerLeadDetector.Stripes stripes) {
        if (lattice == null || stripes == null) return null;
        List<Float> lines = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        List<Integer> colors = new ArrayList<>();
        for (boolean jSide : new boolean[]{false, true}) {
            String side = jSide ? "RJ" : "RA";
            double red = jSide ? stripes.redJ : stripes.redA;
            double[] rails = jSide ? stripes.railsJ : stripes.railsA;
            if (rails == null) {
                rails = new double[]{BreadboardLattice.railPosition(side + "1"), BreadboardLattice.railPosition(side + "2")};
            }
            String plus = powerDetector.positiveLine(jSide);
            if (!Double.isNaN(red)) addGuide(lattice, red, "", Color.rgb(239, 68, 68), lines, labels, colors);
            for (int line = 0; line < 2; line++) {
                String name = side + (line + 1);
                String mark = plus == null ? "?" : plus.equals(name) ? "+" : "−";
                int color = plus == null ? Color.rgb(148, 163, 184)
                        : plus.equals(name) ? Color.rgb(251, 113, 133) : Color.rgb(96, 165, 250);
                addGuide(lattice, rails[line], mark, color, lines, labels, colors);
            }
        }
        float[] lineArray = new float[lines.size()];
        for (int i = 0; i < lineArray.length; i++) lineArray[i] = lines.get(i);
        int[] colorArray = new int[colors.size()];
        for (int i = 0; i < colorArray.length; i++) colorArray[i] = colors.get(i);
        return new BoardTrackingOverlayView.RailGuides(lineArray, labels.toArray(new String[0]), colorArray);
    }

    private static void addGuide(BreadboardLattice lattice, double rowPosition, String label, int color,
                                 List<Float> lines, List<String> labels, List<Integer> colors) {
        float[] a = lattice.framePoint(1, rowPosition), b = lattice.framePoint(lattice.columns, rowPosition);
        lines.add(a[0]);
        lines.add(a[1]);
        lines.add(b[0]);
        lines.add(b[1]);
        labels.add(label);
        colors.add(color);
    }

    private PowerLeadDetector.Lead positiveLead() {
        return powerDetector.remap(positiveMemory.current(), true);
    }

    private PowerLeadDetector.Lead groundLead() {
        return powerDetector.remap(groundMemory.current(), false);
    }

    private String lastVerdictLog = "";

    /** Logs what the circuit check was given whenever its verdict or input changes. */
    private void logVerdictChange(VisionObservation.Seen seen,
                                  com.goeum.bonusglass.partb.evaluation.CircuitEvaluation e) {
        StringBuilder wires = new StringBuilder();
        for (String[] j : seen.jumpers) wires.append(j[0]).append('-').append(j[1]).append(' ');
        String line = "resistor " + (seen.resistorHoles == null ? "-" : String.join("-", seen.resistorHoles))
                + ", +5V " + seen.positiveRailHole + ", GND " + seen.groundRailHole + ", wires " + wires
                + "| " + e.satisfied.size() + " done, " + e.incorrect.size() + " wrong";
        if (line.equals(lastVerdictLog)) return;
        lastVerdictLog = line;
        Log.i("CircuitProgress", line);
    }

    /** Runs on the tracking thread. Without a fitted grid, nothing can be said about any part. */
    private void rememberSightings(boolean gridFitted, ResistorDetectionResult resistor,
                                   PowerLeadDetector.Result power,
                                   List<JumperWireDetector.Jumper> jumpers,
                                   PartBodyDetector.Result parts) {
        // While its body is in view but the holes are unclear, the resistor is still there.
        resistorMemory.update(resistor != null && resistor.detected ? resistor : null,
                gridFitted && !resistorDetector.sawBodyLastFrame());
        // Supply leads go in first and then stay: once confirmed they are kept, even when covered,
        // until a power problem is suspected (dark screen) or the board is reset.
        // A lead being plugged in is read in passing places; pin it only once it holds still.
        if (!positivePinned) {
            positiveSteady = steady(positiveMemory.current(), power.positive, positiveSteady);
            positiveMemory.update(power.positive, gridFitted);
            positivePinned = positiveSteady >= PIN_SIGHTINGS;
        } else {
            positiveElsewhere = movePin(positiveMemory, positiveElsewhere, power.positive);
        }
        if (!groundPinned) {
            groundSteady = steady(groundMemory.current(), power.ground, groundSteady);
            groundMemory.update(power.ground, gridFitted);
            groundPinned = groundSteady >= PIN_SIGHTINGS;
        } else {
            groundElsewhere = movePin(groundMemory, groundElsewhere, power.ground);
        }
        jumperMemory.update(jumpers, gridFitted);
        ledMemory.update(parts.led, gridFitted);
        buttonMemory.update(parts.buttons, gridFitted);
    }

    /**
     * A lead pinned while a hand was still plugging it in sits elsewhere: once it is read steadily
     * in one other place, it moves there.
     */
    private static Elsewhere movePin(SightingMemory<PowerLeadDetector.Lead> memory, Elsewhere elsewhere,
                                     PowerLeadDetector.Lead seen) {
        PowerLeadDetector.Lead pin = memory.current();
        if (seen == null || pin == null) return elsewhere;
        if (steady(pin, seen, 1) > 1) return null;   // seen at the pin
        int count = elsewhere == null ? 1 : steady(elsewhere.lead, seen, elsewhere.count);
        if (count < MOVE_SIGHTINGS) return new Elsewhere(seen, count);
        Log.i("PowerDetector", "lead moved from " + pin.railHole + " to " + seen.railHole);
        memory.reset();
        memory.update(seen, true);
        return null;
    }

    /** Sightings in a row at about the same rail hole; a frame without the lead does not count. */
    private static int steady(PowerLeadDetector.Lead before, PowerLeadDetector.Lead seen, int count) {
        if (seen == null) return count;
        if (before == null) return 1;
        String a = before.railHole, b = seen.railHole;
        boolean sameLine = a.substring(0, a.indexOf(':')).equals(b.substring(0, b.indexOf(':')));
        int columns = Math.abs(Integer.parseInt(a.substring(a.indexOf(':') + 1))
                - Integer.parseInt(b.substring(b.indexOf(':') + 1)));
        return sameLine && columns <= 1 ? count + 1 : 1;
    }

    /**
     * Lattice polygons of part bodies seen in the last frame, which the wire detector must not
     * read as wires: a large button's black base and a display module.
     */
    private List<double[]> partAreas(BreadboardLattice lattice) {
        List<double[]> areas = new ArrayList<>();
        if (lattice == null) return areas;   // the wire detector skips frames without a grid
        // Remembered buttons, not just this frame's: a button missed for a frame still has a body.
        {
            List<FootprintSelector.Button> buttons = new ArrayList<>(buttonMemory.all());
            PartBodyDetector.Result lastParts = latestParts;   // not yet remembered, already a body
            if (lastParts != null) buttons.addAll(lastParts.buttons);
            for (FootprintSelector.Button b : buttons) {
                double minC = 1e9, maxC = -1e9, minR = 1e9, maxR = -1e9;
                for (String[] side : new String[][]{b.sideA, b.sideB}) {
                    for (String hole : side) {
                        float[] f = lattice.framePoint(hole);
                        double[] p = lattice.latticePoint(f[0], f[1]);
                        minC = Math.min(minC, p[0]); maxC = Math.max(maxC, p[0]);
                        minR = Math.min(minR, p[1]); maxR = Math.max(maxR, p[1]);
                    }
                }
                // A large (12 mm) button's tall cap leans out in the view: its red cap read as a
                // wire up to 4 pitches from the center on x3pro-runner-05. A small one is 2.5 wide.
                double half = maxR - minR >= 4.5 ? 4.0 : 1.4;
                double c = (minC + maxC) / 2, r = (minR + maxR) / 2;
                double hc = Math.max(half, (maxC - minC) / 2 + .3), hr = Math.max(half, (maxR - minR) / 2 + .3);
                areas.add(new double[]{c - hc, r - hr, c + hc, r - hr, c + hc, r + hr, c - hc, r + hr});
            }
        }
        double[] glass = latestOledBox;
        if (circuitHasOled && glass != null) {
            // The module's blue board and pin header reach past the glass.
            double m = 1.5;
            areas.add(new double[]{glass[0] - m, glass[1] - m, glass[2] + m, glass[1] - m,
                    glass[2] + m, glass[3] + m, glass[0] - m, glass[3] + m});
        }
        return areas;
    }

    /**
     * The parts a problem concerns, for the help ladder: the supply and the Arduino are left
     * out, as nearly every connection touches them.
     */
    private String targetOf(java.util.Collection<TerminalRef> terminals, String problem) {
        java.util.TreeSet<String> ids = new java.util.TreeSet<>();
        for (TerminalRef t : terminals) {
            for (ComponentDefinition c : activeCircuit.components) {
                if (c.id.equals(t.componentId) && !"POWER_SOURCE".equals(c.type)
                        && !"MICROCONTROLLER".equals(c.type)) ids.add(c.id);
            }
        }
        return ids.isEmpty() ? problem : String.join(",", ids);
    }

    /**
     * Finds the problem the learner faces now, climbs the help ladder, and places the yellow
     * box: wide at level 2 ("look around here"), tight from level 3. Runs on the tracking thread.
     */
    private void updateHint(BreadboardLattice lattice, long now) {
        String problem = null, target = null;   // the exact error, and the parts it concerns
        List<double[]> points = new ArrayList<>();
        com.goeum.bonusglass.partb.evaluation.CircuitEvaluation e = latestEvaluation;
        if (e != null && !e.incorrect.isEmpty()) {
            com.goeum.bonusglass.partb.evaluation.CircuitEvaluation.IncorrectConnection wrong = e.incorrect.get(0);
            problem = "wrong connection " + wrong.referenceNetIds;
            target = targetOf(wrong.terminals, problem);
            for (com.goeum.bonusglass.partb.circuit.TerminalRef t : wrong.terminals) {
                addComponentPoints(t.componentId, lattice, points);
            }
        } else if (circuitHasOled && arduinoReporting && screenState() == com.goeum.bonusglass.partb.vision.OledScreenDetector.State.DARK) {
            problem = "display stays dark";
            target = "display";
            double[] glass = latestOledBox;
            if (glass != null) {
                // The glass and the wires to its pins, rail to rail.
                points.add(new double[]{glass[0], -4.5});
                points.add(new double[]{glass[2], 15.5});
            }
        } else if (arduinoReporting && buttonCheck.problem() != null) {
            problem = buttonCheck.problem();
            target = "buttons";
            for (ComponentDefinition c : activeCircuit.components) {
                if ("PUSH_BUTTON".equals(c.type)) {   // one id covers every button seen
                    addComponentPoints(c.id, lattice, points);
                    break;
                }
            }
        } else if (e != null && !e.missing.isEmpty()
                // Wires that leave the board for the Arduino always read as missing here.
                && !"arduino-dino-game".equals(activeCircuit.id)
                && (resistorMemory.current() != null
                || !jumperMemory.all().isEmpty() || !buttonMemory.all().isEmpty())) {
            com.goeum.bonusglass.partb.circuit.CircuitDefinition.ElectricalConstraint next = e.missing.get(0);
            problem = "missing connection " + next.id;
            target = targetOf(next.terminals, problem);
            for (com.goeum.bonusglass.partb.circuit.TerminalRef t : next.terminals) {
                addComponentPoints(t.componentId, lattice, points);
            }
        }
        boolean working = lastHandsActiveMs >= 0 && now - lastHandsActiveMs < HANDS_RECENT_MS;
        // Head moves and hands give a few odd readings: the problem changes only once the new
        // reading has held for a while with the hands away.
        String reading = String.valueOf(problem), held = hintLadder.problem();
        if (!reading.equals(readingProblem)) {
            readingProblem = reading;
            readingSinceMs = now;
        }
        boolean settled = now - readingSinceMs >= PROBLEM_SETTLE_MS;
        if (held != null && !held.equals(problem) && (working || !settled)) {
            problem = held;
            target = hintLadder.target();
            points.clear();   // they belong to the new reading
        }
        int level = hintLadder.update(target, problem, working, settled, now);
        com.goeum.bonusglass.partb.scaffolding.HintLadder.Attempt attempt = hintLadder.takeAttempt();
        if (attempt != null) {
            slog("attempt", "target", attempt.target, "problem_before", attempt.before,
                    "problem_after", attempt.after, "result", attempt.result, "level", level);
        }
        noteLevel(level, problem, attempt != null && "failed".equals(attempt.result) ? "attempt" : null);
        if ("display stays dark".equals(problem) && !problem.equals(hintProblem)
                && (positivePinned || groundPinned)) {
            Log.i("PowerDetector", "screen dark: checking the supply leads again");
            positivePinned = false;
            groundPinned = false;
            positiveSteady = 0;
            groundSteady = 0;
            positiveElsewhere = null;
            groundElsewhere = null;
        }
        hintProblem = problem;
        hintLevel = level;
        double[] raw = now < aiBoxUntilMs ? aiBox : null;
        double[] pointed = com.goeum.bonusglass.partb.scaffolding.LevelGate.aiBox(raw, aiBoxKind, level, enforce, aiBoxes);
        String act = raw == null ? null : com.goeum.bonusglass.partb.scaffolding.LevelGate.action(raw, pointed, aiBoxes);
        if (!java.util.Objects.equals(act, aiBoxAction)) {
            aiBoxAction = act;
            if (act != null) slog("ai_box", "action", act, "kind", aiBoxKind, "level", level,
                    "reason", aiBoxes ? "level" : "condition");
        }
        double[] box = null;
        if (!points.isEmpty()) {
            box = new double[]{1e9, 1e9, -1e9, -1e9};
            for (double[] p : points) {
                box[0] = Math.min(box[0], p[0]); box[1] = Math.min(box[1], p[1]);
                box[2] = Math.max(box[2], p[0]); box[3] = Math.max(box[3], p[1]);
            }
            double margin = level >= 3 ? .8 : 3;
            box = new double[]{box[0] - margin, box[1] - margin, box[2] + margin, box[3] + margin};
        }
        hintBox = box;
        // What the assistant pointed at wins over the ladder's wide box: it is what it is talking about.
        if (pointed != null && (box == null || level < 3)) box = pointed;
        // Grid fits drop out for a frame or two, so a box survives a short gap rather than
        // blinking. It must not outlive that: with hands over the board or the board gone, the
        // old position no longer matches what the wearer sees.
        boolean wanted = box != null && (level >= 2 || box == pointed) && !working;
        if (wanted && lattice == null && hintFrameCorners != null
                && now - lastHintFitMs < HINT_HOLD_MS) {
            return;
        }
        float[] corners = null;
        if (wanted && lattice != null) {
            lastHintFitMs = now;
            corners = new float[8];
            double[][] c = {{box[0], box[1]}, {box[2], box[1]}, {box[2], box[3]}, {box[0], box[3]}};
            for (int i = 0; i < 4; i++) {
                float[] f = lattice.framePoint(c[i][0], c[i][1]);
                corners[i * 2] = f[0];
                corners[i * 2 + 1] = f[1];
            }
        }
        if ((corners == null) != (hintFrameCorners == null)) {
            Log.i("Scaffolding", (corners == null ? "box off" : "box on")
                    + (working ? " (hands on the board)" : lattice == null ? " (no grid)" : ""));
            slog("hint_box", "on", corners != null, "level", level, "problem", problem,
                    "why", working ? "hands" : lattice == null ? "no_grid" : null);
        }
        hintFrameCorners = corners;
        boardTrackingOverlay.setHint(corners);
        bbot.follow(corners);
        if (problem != null) {
            Log.i("Scaffolding", "level " + level + " | " + problem + (corners == null ? ""
                    : String.format(Locale.US, " | box center %.2f,%.2f",
                    (corners[0] + corners[4]) / 2, (corners[1] + corners[5]) / 2)));
        }
    }

    /** The board is out of sight (often a hand over it): the box must not stay behind. */
    private void clearStaleHint(long now) {
        if (hintFrameCorners == null || now - lastHintFitMs < HINT_HOLD_MS) return;
        Log.i("Scaffolding", "box off (board not tracked)");
        slog("hint_box", "on", false, "why", "not_tracked");
        hintFrameCorners = null;
        boardTrackingOverlay.setHint(null);
        bbot.follow(null);
    }

    /** Where a part of the circuit was seen, as lattice points; nothing for parts off the board. */
    private void addComponentPoints(String componentId, BreadboardLattice lattice, List<double[]> points) {
        if (lattice == null) return;
        String type = null;
        for (ComponentDefinition c : activeCircuit.components) if (c.id.equals(componentId)) type = c.type;
        if (type == null) return;
        List<String> holes = new ArrayList<>();
        switch (type) {
            case "RESISTOR": {
                ResistorDetectionResult r = resistorMemory.current();
                if (r != null) { holes.add(r.terminalA); holes.add(r.terminalB); }
                break;
            }
            case "LED": {
                FootprintSelector.Led led = ledMemory.current();
                if (led != null) { holes.add(led.holeA); holes.add(led.holeB); }
                break;
            }
            case "PUSH_BUTTON":
                for (FootprintSelector.Button b : buttonMemory.all()) {
                    java.util.Collections.addAll(holes, b.sideA);
                    java.util.Collections.addAll(holes, b.sideB);
                }
                break;
            case "OLED_DISPLAY": {
                double[] glass = latestOledBox;
                if (glass != null) {
                    points.add(new double[]{glass[0], glass[1]});
                    points.add(new double[]{glass[2], glass[3]});
                }
                break;
            }
            default:
                break;
        }
        for (String hole : holes) {
            if (hole == null) continue;
            float[] f = lattice.framePoint(hole);
            points.add(lattice.latticePoint(f[0], f[1]));
        }
    }

    /** The supply wires: ticked by the camera, or by the assistant after it saw or asked. */
    private void appendSupplyLines(StringBuilder text, VisionObservation.Seen seen) {
        String[][] items = {{"plus5v", "Red +5V wire", seen.positiveRailHole},
                {"gnd", "Black GND wire", seen.groundRailHole}};
        for (String[] item : items) {
            boolean byCamera = item[2] != null;
            boolean byAi = aiChecked.contains(item[0]);
            text.append(check(byCamera || byAi)).append(item[1])
                    .append(byCamera ? " · rail " + item[2].split(":")[0] : byAi ? " · confirmed by AI" : "")
                    .append('\n');
        }
    }

    private static String describeRows(double from, double to) {
        if (from >= 6) return "in rows F-J";
        if (to <= 5) return "in rows A-E";
        return "across rows A-J";
    }

    private static String describeButtons(List<FootprintSelector.Button> buttons) {
        if (buttons.isEmpty()) return "-";
        List<String> parts = new ArrayList<>();
        for (FootprintSelector.Button b : buttons) {
            parts.add(String.join("/", b.sideA) + " | " + String.join("/", b.sideB));
        }
        return String.join(" ; ", parts);
    }

    /** The same button can read one column or row off from frame to frame. */
    private static boolean sameButton(FootprintSelector.Button a, FootprintSelector.Button b) {
        return SightingMemory.holesAdjacent(a.sideA[0], b.sideA[0])
                || SightingMemory.holesAdjacent(a.sideA[0], b.sideB[0]);
    }

    private void forgetSightings() {
        resistorMemory.reset();
        positiveMemory.reset();
        groundMemory.reset();
        positivePinned = false;
        groundPinned = false;
        positiveSteady = 0;
        groundSteady = 0;
        positiveElsewhere = null;
        groundElsewhere = null;
        jumperMemory.reset();
        ledMemory.reset();
        buttonMemory.reset();
        oledDetector.reset();
        latestOled = com.goeum.bonusglass.partb.vision.OledScreenDetector.State.NOT_SEEN;
        hintLadder.reset();
        noteLevel(0, null, "reset");
        stallWatch.reset();
        hintLevel = 0;
        hintProblem = null;
        hintBox = null;
        aiBox = null;
        aiBoxUntilMs = 0;
        aiSeen = null;
        connectionProgress = null;
        aiAlsoSeen = new ArrayList<>();
        hintFrameCorners = null;
        reportedHintLevel = 0;
        reportedOled = null;
        screenLitSeen = false;
        screenNow = null;
        litSamples = 0;
        if (buttonCheckThread != null) buttonCheckThread.interrupt();
        buttonCheckThread = null;
        buttonCheck.reset();
        arduinoReporting = false;
        arduinoDisplayProven = false;
    }

    /** The same wire can read one hole off from frame to frame. */
    private static String columnOf(String hole) {
        return hole.replaceAll("[^0-9]", "");
    }

    private static String check(boolean done) {
        return done ? "☑ " : "☐ ";
    }

    private static String capitalize(String word) {
        return word.isEmpty() ? word : Character.toUpperCase(word.charAt(0)) + word.substring(1);
    }

    private void updateObservedResistor(ResistorDetectionResult resistor) {
        latestResistorDetection = resistor;
        boardTrackingOverlay.setResistorDetection(resistor.detected ? resistor : null);
        if (!resistor.detected) return;
        if (announcedParts.add("resistor")) {
            sendAgentGuidance(1, "Resistor found");
        }
    }

    private void updateAssistantForTracking(BoardTrackingResult result) {
        // Tracking flickers between states at the sampling rate, so only announce a state once
        // it has held for a while, and leave a gap so one sentence is not cut off by the next.
        // A covered board (hands at work) still counts as tracked: don't ask to show it.
        BoardTrackingResult.State state = result.state == BoardTrackingResult.State.DETECTED
                || result.poseHeld ? BoardTrackingResult.State.TRACKING : result.state;
        long now = SystemClock.elapsedRealtime();
        if (state != pendingTrackingState) {
            pendingTrackingState = state;
            pendingTrackingSinceMs = now;
        }
        if (state == narratedTrackingState
                || now - pendingTrackingSinceMs < trackingSettleMs(state)
                || now - lastTrackingAnnouncementMs < MIN_TRACKING_ANNOUNCEMENT_GAP_MS) {
            return;
        }
        narratedTrackingState = state;
        lastTrackingAnnouncementMs = now;

        if (state == BoardTrackingResult.State.TRACKING) {
            assistantMessage.setText("B·BOT · I can see your board! Connections stay "
                    + "UNKNOWN until I spot where the wires go.");
            String message = "I can see your breadboard! Start wherever you like.";
            if (agent == null) {
                narrator.speak("board-tracked", message);
                sendAgentGuidance(2, message);
            }
        } else if (state == BoardTrackingResult.State.LOW_CONFIDENCE) {
            assistantMessage.setText("B·BOT · Try to keep the whole board in view and hold still.");
            sendAgentGuidance(1, "Hold the board steady");
        } else {
            assistantMessage.setText("B·BOT · Oops, I lost the board. Can you bring it back into view?");
            sendAgentGuidance(3, "Breadboard not visible");
        }
    }

    private static long trackingSettleMs(BoardTrackingResult.State state) {
        switch (state) {
            case TRACKING: return 1000L;
            case LOW_CONFIDENCE: return 2500L;
            default: return 3000L;
        }
    }

    /** @param source "typed", "phone_mic" or "glasses" */
    private void answerCircuitQuestion(String source) {
        String question = assistantInput.getText().toString().trim();
        if (question.isEmpty()) return;
        AssemblyAgent currentAgent = agent;
        if (currentAgent != null) {
            assistantMessage.setText("B·BOT · Let me look at your board…");
            assistantInput.setText("");
            long now = SystemClock.elapsedRealtime();
            // Answering the bot's question is not a request; asking about the problem is.
            String answering = pendingQuestion.answers(question, now);
            if (answering == null) {
                hintLevel = hintLadder.askedForHelp(now, com.goeum.bonusglass.partb.scaffolding.LevelGate.helpStep(enforce));
                reportedHintLevel = hintLevel;   // the answer gives this level's help
                noteLevel(hintLevel, hintLadder.problem(), "asked");
            }
            slog("utterance", "text", question, "source", source,
                    "counted", answering != null ? "answer" : "help_request", "answering", answering,
                    "level", hintLevel);
            narrator.interrupt();
            currentAgent.ask(question, answering);
            return;
        }
        BoardTrackingResult tracking = latestTrackingResult;
        if (tracking == null || !tracking.hasReliablePose()) {
            String answer = "I can't check the circuit yet, I don't have a good view of the board.";
            assistantMessage.setText("B·BOT · " + answer);
            narrator.speak("answer-" + System.nanoTime(), answer, true);
        } else {
            String answer = "I can see the board, but I haven't spotted any of the "
                    + activeCircuit.requiredConnectionCount + " connections yet. "
                    + "I'd rather not guess until I see where the wires go.";
            assistantMessage.setText("B·BOT · " + answer);
            narrator.speak("answer-" + System.nanoTime(), answer, true);
        }
        assistantInput.setText("");
    }

    /**
     * Debug aid: `adb shell touch /sdcard/Android/data/com.goeum.bonusglass/files/dump_frame`
     * saves the next analyzed frame (as the tracker sees it) to tracking_frame.png next to it.
     */
    private void dumpTrackingFrameIfRequested(Bitmap sample, BoardTrackingResult result) {
        java.io.File dir = getExternalFilesDir(null);
        if (dir == null) return;
        java.io.File request = new java.io.File(dir, "dump_frame");
        if (!request.exists() || !request.delete()) return;
        resistorDetector.dumpNextDetection(dir);
        jumperDetector.dumpNextDetection(dir);
        powerDetector.dumpNextDetection(dir);
        try (java.io.FileOutputStream out =
                     new java.io.FileOutputStream(new java.io.File(dir, "tracking_frame.png"))) {
            sample.compress(Bitmap.CompressFormat.PNG, 100, out);
            Log.i("BoardTracker", "Dumped frame " + sample.getWidth() + "x" + sample.getHeight()
                    + " | " + result.state + " " + result.detail
                    + " | grid=" + java.util.Arrays.toString(result.boardCorners)
                    + " | outline=" + java.util.Arrays.toString(result.outlineCorners));
            dumpTrackerGeometry(dir, sample, result);
        } catch (java.io.IOException error) {
            Log.w("BoardTracker", "Frame dump failed", error);
        }
    }

    /** Saves what the grid fit receives, so a failing frame can become a unit-test fixture. */
    private void dumpTrackerGeometry(java.io.File dir, Bitmap sample, BoardTrackingResult result)
            throws java.io.IOException {
        String json = "{\"width\":" + sample.getWidth() + ",\"height\":" + sample.getHeight()
                + ",\"rotation\":" + videoRotation + ",\"turnedAround\":" + boardTurnedAround
                + ",\"state\":\"" + result.state + "\""
                + ",\"boardCorners\":" + java.util.Arrays.toString(result.boardCorners)
                + ",\"holes\":" + java.util.Arrays.toString(result.holeCenters) + "}";
        try (java.io.FileOutputStream out =
                     new java.io.FileOutputStream(new java.io.File(dir, "tracking_geometry.json"))) {
            out.write(json.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
    }

    /** Runs on the tracking thread: remembers board centers (sensor units) and draws the outline in the glasses. */
    private void updateGlassesOverlay(BoardTrackingResult result) {
        long now = SystemClock.elapsedRealtime();
        synchronized (recentBoardCenters) {
            if (result.hasReliablePose()) {
                float cx = 0, cy = 0;
                for (int i = 0; i < 4; i++) {
                    cx += result.boardCorners[i * 2] / 4f;
                    cy += result.boardCorners[i * 2 + 1] / 4f;
                }
                // On the sensor, so a zoom change in between does not matter.
                double[] w = cameraWindowNow;
                recentBoardCenters.addLast(new float[]{now, (float) (w[0] - w[2] / 2 + cx * w[2]),
                        (float) (w[1] - w[2] / 2 + cy * w[2])});
            }
            while (!recentBoardCenters.isEmpty()
                    && now - recentBoardCenters.peekFirst()[0] > CALIBRATION_SAMPLE_WINDOW_MS) {
                recentBoardCenters.removeFirst();
            }
        }
        GlassesDisplayClient display = glassesDisplay;
        // Drawn in one eye by default: two outlines at a fixed display distance double up.
        DisplayCalibration left = overlayEye.equals("right") ? null : eyeCalibrations[0];
        DisplayCalibration right = overlayEye.equals("left") ? null : eyeCalibrations[1];
        if (display == null || (left == null && right == null) || calibrationEye >= 0) return;
        if (result.hasDisplayPose()) {
            float[] outline = result.outlineOrBoard();
            float[] hint = hintFrameCorners;
            display.showBoard(left == null ? null : left.mapAll(outline), right == null ? null : right.mapAll(outline),
                    hint == null || left == null ? null : left.mapAll(hint),
                    hint == null || right == null ? null : right.mapAll(hint));
            boardOverlayShown = true;
        } else if (boardOverlayShown) {
            display.clearBoard();
            boardOverlayShown = false;
        }
    }

    private void loadCalibration() {
        android.content.SharedPreferences prefs =
                getSharedPreferences(CALIBRATION_PREFS, MODE_PRIVATE);
        for (int eye = 0; eye < 2; eye++) {
            sensorCalibrations[eye] = DisplayCalibration.parse(prefs.getString(EYES[eye], null));
            nudges[eye][0] = prefs.getFloat(EYES[eye] + "_dx", 0);
            nudges[eye][1] = prefs.getFloat(EYES[eye] + "_dy", 0);
        }
        overlayEye = prefs.getString("overlay_eye", "right");
        useCameraWindow(cameraWindowNow);
    }

    /** The glasses now send this window: re-express the alignment for its frames. */
    private void useCameraWindow(double[] window) {
        cameraWindowNow = window.clone();
        for (int eye = 0; eye < 2; eye++) {
            DisplayCalibration sensor = sensorCalibrations[eye];
            eyeCalibrations[eye] = sensor == null ? null
                    : sensor.shifted(nudges[eye][0], nudges[eye][1]).forWindow(window);
        }
    }

    private void saveCalibration() {
        android.content.SharedPreferences.Editor editor = getSharedPreferences(CALIBRATION_PREFS, MODE_PRIVATE).edit();
        for (int eye = 0; eye < 2; eye++) {
            if (sensorCalibrations[eye] != null) editor.putString(EYES[eye], sensorCalibrations[eye].serialize());
            editor.putFloat(EYES[eye] + "_dx", (float) nudges[eye][0]).putFloat(EYES[eye] + "_dy", (float) nudges[eye][1]);
        }
        editor.apply();
    }

    /** full: the 2 x 5 point alignment; otherwise a one-tap nudge once an alignment exists. */
    private void startCalibration(boolean full) {
        if (glassesDisplay == null || latestTrackingResult == null) {
            assistantMessage.setText("B·BOT · Connect the glasses video first, then I can help.");
            return;
        }
        boolean nudge = !full && (overlayEye.equals("left") || sensorCalibrations[1] != null)
                && (overlayEye.equals("right") || sensorCalibrations[0] != null);
        // Only the eye(s) the outline is drawn in.
        calibrationEye = nudge ? NUDGE : overlayEye.equals("right") ? 1 : 0;
        calibrationTarget = 0;
        calibrationCamera.clear();
        calibrationDisplay.clear();
        glassesDisplay.clearBoard();
        glassesDisplay.setSeeThrough(true);
        calibrationPanel.setVisibility(View.VISIBLE);
        calibrationPanel.post(() -> {
            View root = ((android.view.ViewGroup) findViewById(android.R.id.content)).getChildAt(0);
            if (root instanceof android.widget.ScrollView) {
                ((android.widget.ScrollView) root).smoothScrollTo(0, calibrationPanel.getBottom());
            }
        });
        if (nudge) {
            glassesDisplay.showCross(overlayEye, .5f, .5f);
            calibrationInstruction.setText(String.format(Locale.US, "Quick check · Looking with %s, put the "
                    + "yellow cross on the middle of the board and press OK. (Hold Align for a full alignment.)",
                    overlayEye.equals("both") ? "both eyes" : "your " + overlayEye + " eye"));
            narrator.speak("nudge-start", "Put the yellow cross on the middle of the board, then press OK.", true);
            return;
        }
        narrator.speak("calibration-start", "Let's line up the glasses with your board. "
                + "Close one eye as shown, put the yellow cross on the middle of the board, "
                + "then press OK on the phone.", true);
        showCalibrationTarget();
    }

    private void showCalibrationTarget() {
        float[] target = DisplayCalibration.targets().get(calibrationTarget);
        String eye = EYE_NAMES[calibrationEye];
        glassesDisplay.showCross(eye, target[0], target[1]);
        calibrationInstruction.setText(String.format(Locale.US,
                "%s eye (%d/%d) · Close your %s eye. Keep the board still and move your head "
                        + "until the yellow cross sits on the middle of the breadboard, then press OK.",
                eye.toUpperCase(Locale.US), calibrationTarget + 1, DisplayCalibration.targets().size(),
                calibrationEye == 0 ? "right" : "left"));
    }

    /** Either volume key presses OK while aligning, so the wearer need not find the button. */
    @Override public boolean onKeyDown(int keyCode, android.view.KeyEvent event) {
        boolean volume = keyCode == android.view.KeyEvent.KEYCODE_VOLUME_UP
                || keyCode == android.view.KeyEvent.KEYCODE_VOLUME_DOWN;
        if (volume && calibrationEye >= 0) {
            View ok = findViewById(R.id.calibrationOkButton);
            if (ok.isEnabled() && event.getRepeatCount() == 0) ok.performClick();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    /** Uses the board centers analyzed since sinceMs. */
    private void confirmCalibrationPoint(long sinceMs) {
        if (calibrationEye < 0) return;
        float sumX = 0, sumY = 0;
        int count = 0;
        synchronized (recentBoardCenters) {
            for (float[] center : recentBoardCenters) {
                if (center[0] < sinceMs) continue;
                sumX += center[1];
                sumY += center[2];
                count++;
            }
        }
        if (count < 2) {
            calibrationInstruction.setText("I couldn't see the board (or the video lagged). Keep it in view, "
                + "hold still, and press OK again.");
            return;
        }
        if (calibrationEye == NUDGE) {
            double[][] next = new double[2][2];
            for (int eye = 0; eye < 2; eye++) {
                if (sensorCalibrations[eye] == null) continue;
                float[] seen = sensorCalibrations[eye].map(sumX / count, sumY / count);
                next[eye][0] = .5 - seen[0];
                next[eye][1] = .5 - seen[1];
                if (!overlayEye.equals(EYE_NAMES[1 - eye]) && Math.hypot(next[eye][0], next[eye][1]) > MAX_NUDGE) {
                    // Too far off to patch: go straight on to the full alignment.
                    narrator.speak("nudge-full", "That's quite far off, so let's do the full alignment.", true);
                    calibrationEye = overlayEye.equals("right") ? 1 : 0;
                    calibrationTarget = 0;
                    calibrationCamera.clear();
                    calibrationDisplay.clear();
                    showCalibrationTarget();
                    return;
                }
            }
            for (int eye = 0; eye < 2; eye++) nudges[eye] = next[eye];
            Log.i("GlassesCalibration", String.format(Locale.US, "nudge left %.3f,%.3f right %.3f,%.3f",
                    nudges[0][0], nudges[0][1], nudges[1][0], nudges[1][1]));
            saveCalibration();
            useCameraWindow(cameraWindowNow);
            finishCalibration(true);
            return;
        }
        calibrationCamera.add(new float[]{sumX / count, sumY / count});
        calibrationDisplay.add(DisplayCalibration.targets().get(calibrationTarget));
        calibrationTarget++;
        if (calibrationTarget < DisplayCalibration.targets().size()) {
            showCalibrationTarget();
            return;
        }

        DisplayCalibration fitted = DisplayCalibration.fit(calibrationCamera, calibrationDisplay,
                CAMERA_ASPECT, EYE_DISPLAY_ASPECT);
        if (fitted == null) {
            calibrationInstruction.setText("Those points did not fit. Let's redo this eye.");
            calibrationTarget = 0;
            calibrationCamera.clear();
            calibrationDisplay.clear();
            showCalibrationTarget();
            return;
        }
        double error = fitted.rmsError(calibrationCamera, calibrationDisplay);
        Log.i("GlassesCalibration", String.format(Locale.US, "%s eye rms=%.3f pairs=%s -> %s",
                EYE_NAMES[calibrationEye], error, pointsText(calibrationCamera),
                pointsText(calibrationDisplay)));
        sensorCalibrations[calibrationEye] = fitted;
        nudges[calibrationEye][0] = nudges[calibrationEye][1] = 0;
        saveCalibration();
        useCameraWindow(cameraWindowNow);
        calibrationEye++;
        calibrationTarget = 0;
        calibrationCamera.clear();
        calibrationDisplay.clear();
        if (calibrationEye < EYES.length && overlayEye.equals("both")) {
            narrator.speak("calibration-next-eye", "Now the other eye.", true);
            showCalibrationTarget();
        } else {
            finishCalibration(true);
        }
    }

    private static String pointsText(List<float[]> points) {
        StringBuilder text = new StringBuilder();
        for (float[] p : points) text.append(String.format(Locale.US, "(%.3f,%.3f)", p[0], p[1]));
        return text.toString();
    }

    private void finishCalibration(boolean completed) {
        calibrationEye = -1;
        startAutoZoom();
        calibrationPanel.setVisibility(View.GONE);
        GlassesDisplayClient display = glassesDisplay;
        if (display != null) display.hideCross();
        if (completed) {
            assistantMessage.setText("B·BOT · Nice, the glasses are aligned! The green outline "
                    + "should sit right on your board now.");
            narrator.speak("calibration-done", "Nice! The green outline should sit right on your board now.", true);
        } else {
            loadCalibration();
            assistantMessage.setText("B·BOT · Okay, I stopped the alignment.");
        }
    }

    /**
     * Points the camera's digital zoom at exactly what the wearer sees through the glasses
     * display: the display's corners, mapped back into the camera with the eye alignment,
     * give the camera window to keep. The alignment is then re-expressed for the new window,
     * so it stays valid without redoing it. Needs both eyes aligned first.
     */
    private void fitCameraToGlassesScreen() {
        String url = snapshotUrl;
        if (sensorCalibrations[0] == null || sensorCalibrations[1] == null || url == null) {
            assistantMessage.setText("B·BOT · Connect the glasses and tap Align first.");
            return;
        }
        String base = url.substring(0, url.lastIndexOf('/'));
        assistantMessage.setText("B·BOT · Fitting the camera to the glasses screen, one sec…");
        new Thread(() -> {
            try {
                stopAutoZoom();
                // Display corners and center of both eyes, in sensor coordinates.
                double minX = 1, minY = 1, maxX = 0, maxY = 0;
                for (int eye = 0; eye < 2; eye++) {
                    DisplayCalibration sensor = sensorCalibrations[eye].shifted(nudges[eye][0], nudges[eye][1]);
                    for (float[] corner : new float[][]{{0, 0}, {1, 0}, {1, 1}, {0, 1}}) {
                        float[] point = sensor.cameraPoint(corner[0], corner[1]);
                        double sx = point[0], sy = point[1];
                        minX = Math.min(minX, sx); maxX = Math.max(maxX, sx);
                        minY = Math.min(minY, sy); maxY = Math.max(maxY, sy);
                    }
                }
                // Keep a margin around the glasses screen: if the alignment is a little off,
                // a board the wearer sees inside the screen is still inside the camera.
                double newZoom = Math.max(1, Math.min(6,
                        1 / (Math.max(maxX - minX, maxY - minY) * FIT_MARGIN)));
                double travel = (1 - 1 / newZoom) / 2;
                double newDown = travel <= 0 ? 0 : clamp(((minX + maxX) / 2 - .5) / travel);
                double newRight = travel <= 0 ? 0 : clamp(-((minY + maxY) / 2 - .5) / travel);
                httpGet(String.format(Locale.US, "%s/camera?zoom=%.3f&down=%.3f&right=%.3f",
                        base, newZoom, newDown, newRight));

                useCameraWindow(cameraWindow(newZoom, newDown, newRight));
                String message = String.format(Locale.US, "Camera fitted to the glasses screen "
                        + "(zoom %.1f). Look at the board inside the glasses screen.", newZoom);
                Log.i("FitCamera", message + String.format(Locale.US, " down=%.2f right=%.2f",
                        newDown, newRight));
                runOnUiThread(() -> {
                    assistantMessage.setText("B·BOT · " + message);
                    narrator.speak("fit-camera-" + System.nanoTime(), "Done, the camera now matches the glasses screen.", true);
                });
                startAutoZoom();
            } catch (Exception error) {
                Log.w("FitCamera", "Could not fit the camera", error);
                runOnUiThread(() -> assistantMessage.setText(
                        "B·BOT · Hmm, I couldn't reach the glasses to change the camera."));
            }
        }, "fit-camera").start();
    }

    /** Largest side of the board outline as a share of the frame, 0 when not seen. */
    private static double boardFill(BoardTrackingResult tracking) {
        float[] c = tracking == null || !tracking.hasReliablePose() ? null : tracking.outlineOrBoard();
        if (c == null) return 0;
        float minX = 1, minY = 1, maxX = 0, maxY = 0;
        for (int i = 0; i + 1 < c.length; i += 2) {
            minX = Math.min(minX, c[i]); maxX = Math.max(maxX, c[i]);
            minY = Math.min(minY, c[i + 1]); maxY = Math.max(maxY, c[i + 1]);
        }
        return Math.max(maxX - minX, maxY - minY);
    }

    /**
     * Reads the glasses' camera window (the alignment follows it) and starts following the board
     * when auto zoom is on. Replays do not answer /camera and keep the whole-sensor window.
     */
    private void startAutoZoom() {
        String url = snapshotUrl;
        if (url == null || calibrationEye >= 0 || autoZoom != null) return;
        String base = url.substring(0, url.lastIndexOf('/'));
        int session = connectionId;
        new Thread(() -> {
            try {
                android.content.SharedPreferences prefs = getSharedPreferences(BOARD_PREFS, MODE_PRIVATE);
                // A session that ended zoomed in left the wearer's view here.
                String saved = prefs.getString("zoom_base", null);
                if (saved != null) httpGet(base + "/camera?" + saved.trim().replace(' ', '&'));
                String reply = httpGet(base + "/camera");
                if (!reply.contains("zoom=") || session != connectionId) return;
                java.util.Map<String, Double> now = parseCameraSettings(reply);
                double[] window = cameraWindow(now.get("zoom"), now.get("down"), now.get("right"));
                useCameraWindow(window);
                cameraControlUrl = base;
                if (!autoZoomOn) return;
                prefs.edit().putString("zoom_base", reply.trim()).apply();
                autoZoom = new AutoZoom(window);
                Log.i("AutoZoom", "following the board from " + reply.trim());
            } catch (Exception error) {
                Log.i("AutoZoom", "no camera control: " + error.getMessage());
            }
        }, "auto-zoom").start();
    }

    /** Puts the wearer's view back. Blocks on the network: not on the UI thread. */
    private void stopAutoZoom() {
        AutoZoom zoom = autoZoom;
        autoZoom = null;
        if (zoom == null) return;
        useCameraWindow(zoom.base());
        try {
            if (!zoom.atBase()) httpGet(cameraControlUrl + "/camera?" + cameraQuery(zoom.base()));
            getSharedPreferences(BOARD_PREFS, MODE_PRIVATE).edit().remove("zoom_base").apply();
            Log.i("AutoZoom", "back to the wearer's view");
        } catch (Exception error) {
            Log.w("AutoZoom", "could not restore the camera window", error);
        }
    }

    /** Runs on the tracking thread with every analyzed frame. */
    private void followBoard(AutoZoom zoom, BoardTrackingResult result) {
        if (zoom == null || calibrationEye >= 0) return;
        float[] board = result.hasReliablePose() ? result.outlineOrBoard() : null;
        double[] next = zoom.update(board, SystemClock.elapsedRealtime());
        if (next == null) return;
        useCameraWindow(next);
        // Frame positions from the old window no longer apply.
        boardTracker.reset();
        latestLattice = null;
        activityMeter.reset();
        String query = cameraQuery(next);
        Log.i("AutoZoom", String.format(Locale.US, "%s (board %s)", query,
                board == null ? "lost" : "seen"));
        String url = cameraControlUrl;
        new Thread(() -> {
            try {
                httpGet(url + "/camera?" + query);
            } catch (Exception error) {
                Log.w("AutoZoom", "could not set the camera window", error);
            }
        }, "auto-zoom").start();
    }

    /** The glasses' zoom/down/right for a window, the inverse of {@link #cameraWindow}. */
    private String cameraQuery(double[] window) {
        double travel = (1 - window[2]) / 2;
        double a = travel <= 0 ? 0 : clamp((window[0] - .5) / travel);
        double b = travel <= 0 ? 0 : clamp((window[1] - .5) / travel);
        double down = videoRotation == 90 ? a : b, right = videoRotation == 90 ? -b : a;
        return String.format(Locale.US, "zoom=%.3f&down=%.3f&right=%.3f", 1 / window[2], down, right);
    }

    /** Camera window {centerX, centerY, size} on the sensor, mirroring the glasses app's math. */
    private double[] cameraWindow(double zoom, double down, double side) {
        double travel = (1 - 1 / Math.max(1, zoom)) / 2;
        // Video rotation 90: the wearer's down runs along sensor +x, right along sensor -y.
        double centerX = videoRotation == 90 ? .5 + down * travel : .5 + side * travel;
        double centerY = videoRotation == 90 ? .5 - side * travel : .5 + down * travel;
        return new double[]{centerX, centerY, 1 / Math.max(1, zoom)};
    }

    private static double clamp(double value) {
        return Math.max(-1, Math.min(1, value));
    }

    private static java.util.Map<String, Double> parseCameraSettings(String text) {
        java.util.Map<String, Double> values = new java.util.HashMap<>();
        for (String part : text.trim().split("\\s+")) {
            String[] pair = part.split("=");
            if (pair.length == 2) values.put(pair[0], Double.parseDouble(pair[1]));
        }
        for (String key : new String[]{"zoom", "down", "right"}) values.putIfAbsent(key, key.equals("zoom") ? 1.0 : 0.0);
        return values;
    }

    private static String httpGet(String address) throws java.io.IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(address).openConnection();
        try {
            connection.setConnectTimeout(2000);
            connection.setReadTimeout(4000);
            try (java.io.InputStream in = connection.getInputStream()) {
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                byte[] buffer = new byte[1024];
                int read;
                while ((read = in.read(buffer)) > 0) out.write(buffer, 0, read);
                return out.toString("UTF-8");
            }
        } finally {
            connection.disconnect();
        }
    }

    private void applyAssistantServer() {
        String url = assistantServer.getText().toString().trim();
        if (url.isEmpty()) url = BuildConfig.AGENT_SERVER_URL;
        String code = assistantCode.getText().toString().trim();
        getPreferences(0).edit().putString("assistant_server", url).putString("assistant_code", code).apply();
        if (agent != null) agent.setServer(url, code);
        if (narrator != null) narrator.setRemote(url, code);
    }

    private void scheduleReconnect(int session) {
        mainHandler.postDelayed(() -> {
            if (userDisconnected || connectionId != session) return;
            Log.i("Stream", "Reconnecting after the stream stopped");
            connect();
        }, RECONNECT_DELAY_MS);
    }

    private void createAgent(CircuitDefinition circuit) {
        agent = new AssemblyAgent(BuildConfig.AGENT_SERVER_URL, circuit, new AssemblyAgent.Host() {
            @Override public BoardSnapshot scanBoard(String trigger) {
                return requestAgentScan();
            }
            @Override public BoardSnapshot sharpen(BoardSnapshot snapshot) {
                String url = snapshotUrl;
                if (url == null) return snapshot;
                BoardTrackingResult tracking = latestTrackingResult;
                float[] videoCorners = tracking != null && tracking.hasReliablePose()
                        ? tracking.outlineOrBoard() : null;
                com.goeum.bonusglass.partb.vision.HighResBoardCapture.Result still =
                        com.goeum.bonusglass.partb.vision.HighResBoardCapture.capture(
                                url, videoCorners, AGENT_STILL_WIDTH, AGENT_STILL_HEIGHT);
                return still == null ? snapshot : snapshot.withStillImage(still.jpeg);
            }
            @Override public void showOnGlasses(int level, String message) {
                sendAgentGuidance(level, message);
            }
            @Override public void onProgress(AssemblyAgent.Progress progress) {
                runOnUiThread(() -> showAgentProgress(progress));
            }
            @Override public void onLook(String seen, String kind, List<String> holes, List<String> alsoSeen,
                                         List<String> checked) {
                aiAlsoSeen = new ArrayList<>(alsoSeen);
                if (!checked.isEmpty()) Log.i("AiLook", "ticked " + checked);
                aiChecked.addAll(checked);
                double[] box = com.goeum.bonusglass.partb.board.HoleArea.box(holes, .8);
                aiSeen = seen == null || seen.isEmpty() ? null : seen;
                aiLookKind = kind;
                if (box != null && kind != null) {
                    aiBox = box;
                    aiBoxKind = kind;
                    aiBoxAction = null;   // a new look is logged again
                    aiBoxUntilMs = SystemClock.elapsedRealtime() + AI_BOX_MS;
                } else if (kind == null) {
                    aiBoxUntilMs = 0;   // nothing to point at any more
                }
                Log.i("AiLook", (kind == null ? "look" : kind) + " | " + seen + " | " + holes);
                if (aiSeen != null) runOnUiThread(() -> assistantMessage.setText("AI sees · " + aiSeen));
            }
            @Override public void onReply(String text, boolean answer) {
                String seen = aiSeen;   // only the look that came with this reply
                aiSeen = null;
                String kind = aiLookKind;
                aiLookKind = null;
                long now = SystemClock.elapsedRealtime();
                boolean handsOn = lastHandsActiveMs >= 0 && now - lastHandsActiveMs < HANDS_RECENT_MS;
                if (!answer && "show_me".equals(kind) && handsOn) {
                    // Asking to see something while the learner is busy wiring is a nuisance.
                    Log.i("AiLook", "show_me not spoken: hands on the board | " + text);
                    return;
                }
                String questionNote = com.goeum.bonusglass.ui.QuestionCue.glassesNote(text);
                if (questionNote != null) sendAgentGuidance(1, questionNote);
                runOnUiThread(() -> {
                    assistantMessage.setText(com.goeum.bonusglass.ui.QuestionCue.phoneLine(text)
                            + (seen == null ? "" : "\nAI sees · " + seen));
                    String key = "agent-" + System.nanoTime();
                    noteQuestion(key, text);
                    if (answer) narrator.speakAnswer(key, text);
                    else narrator.speak(key, text, true);
                });
            }
            @Override public void onError(String message) {
                slog("model_error", "text", message);
                runOnUiThread(() -> assistantMessage.setText("B·BOT · " + message));
            }
            @Override public void onTurn(String kind, String trigger, org.json.JSONObject reply) {
                org.json.JSONObject look = reply.optJSONObject("look");
                org.json.JSONArray holes = look == null ? null : look.optJSONArray("holes");
                List<String> holeList = new ArrayList<>();
                for (int i = 0; holes != null && i < holes.length(); i++) holeList.add(holes.optString(i));
                AssemblyAgent a = agent;
                slog("model_turn", "kind", kind, "trigger", trigger,
                        "speak", reply.isNull("speak") ? null : reply.optString("speak", null),
                        "look_kind", look == null || look.isNull("kind") ? null : look.optString("kind", null),
                        "holes", holeList, "filtered", reply.isNull("filtered") ? null : reply.optString("filtered", null),
                        "server_session", a == null ? null : a.serverSession());
            }
            @Override public void addHelpState(org.json.JSONObject turn) throws org.json.JSONException {
                // The server keeps the reply within this level; the line is what it says instead.
                int level = hintLevel;
                turn.put("help", new org.json.JSONObject().put("level", level)
                        .put("problem", hintProblem == null ? org.json.JSONObject.NULL : hintProblem)
                        .put("line", level >= 1 && level <= 3 ? levelLine(level) : org.json.JSONObject.NULL)
                        .put("enforce", enforce));
            }
            @Override public void onBusyChanged(boolean busy) { }
        });
    }

    /** Called on the agent thread; waits for the tracking loop to capture the next frame. */
    private BoardSnapshot requestAgentScan() {
        CompletableFuture<BoardSnapshot> scan = new CompletableFuture<>();
        CompletableFuture<BoardSnapshot> previous = pendingScan.getAndSet(scan);
        if (previous != null) previous.complete(BoardSnapshot.unavailable("agent_request",
                "superseded by a newer scan"));
        try {
            return scan.get(AGENT_SCAN_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (Exception error) {
            pendingScan.compareAndSet(scan, null);
            return BoardSnapshot.unavailable("agent_request",
                    "no video frame arrived; the glasses stream may be disconnected");
        }
    }

    /** Runs on the tracking thread for every sample, while the sample bitmap is still valid. */
    private void handleScanTriggers(Bitmap sample, BoardTrackingResult result) {
        long now = SystemClock.elapsedRealtime();
        float activity = activityMeter.update(sample, result);
        String trigger = scanTriggers.onSample(result.hasReliablePose(), activity, now);
        float floor = scanTriggers.noiseFloor();
        // Hands count as working only on sustained activity: a single busy sample is usually a
        // head movement, not hands on the board.
        if (activity >= 0 && activity > floor * 2.5f && activity > floor + 6f) {
            if (++busySamples >= BUSY_SAMPLES_FOR_WORK) lastHandsActiveMs = now;
        } else if (activity >= 0) {
            busySamples = 0;
        }
        // More help is due: let the assistant say it now rather than at the next check.
        int level = hintLevel;
        AssemblyAgent agentNow = agent;
        if (level < reportedHintLevel) {
            // The problem behind the hint changed or went away: the hint no longer fits.
            if (reportedHintLevel >= 1) sayChangeSeen();
            reportedHintLevel = level;
        } else if (level > reportedHintLevel) {
            if (level <= com.goeum.bonusglass.partb.scaffolding.HintLadder.LAST_FIXED_LEVEL) {
                speakFixedHint(level);
                reportedHintLevel = level;
                // The fixed hints are used up while building alone: offer the step-by-step guide.
                if (level == com.goeum.bonusglass.partb.scaffolding.HintLadder.LAST_FIXED_LEVEL
                        && buildGuide != null) runOnUiThread(buildGuide::offerGuide);
            } else if (agentNow != null && agentNow.canObserve()) {
                trigger = "hint_level";
                reportedHintLevel = level;
            }
        }
        // A screen that turns on or goes dark is worth a look of its own: going dark after
        // wiring is the clearest sign of a swapped SDA/SCL pair or missing power.
        OledScreenDetector.State raw = screenState();
        if (raw == OledScreenDetector.State.LIT) litSamples++;
        else if (raw == OledScreenDetector.State.DARK) litSamples = 0;
        OledScreenDetector.State oled = raw == OledScreenDetector.State.LIT && litSamples < LIT_SAMPLES_TO_TRUST
                ? OledScreenDetector.State.NOT_SEEN : raw;
        if (oled != OledScreenDetector.State.NOT_SEEN) {
            screenNow = oled;
            screenLitSeen = oled == OledScreenDetector.State.LIT;
        }
        // Without power a dark screen is what a screen should be.
        boolean unpoweredDark = oled == OledScreenDetector.State.DARK && !arduinoReporting;
        if (oled != OledScreenDetector.State.NOT_SEEN && !unpoweredDark
                && oled != reportedOled) {
            // A screen that is dark when first seen counts too: with swapped wires it never
            // lights at all. Another trigger this sample already carries the screen state.
            reportedOled = oled;
            if (trigger == null) {
                trigger = oled == com.goeum.bonusglass.partb.vision.OledScreenDetector.State.LIT
                        ? "screen_lit" : "screen_dark";
            }
        }
        if (agentNow != null) agentNow.noteBoardState(boardChangeKey(), now);
        boolean handsOn = lastHandsActiveMs >= 0 && now - lastHandsActiveMs < HANDS_RECENT_MS;
        boolean allWorking = buttonCheck.done() && arduinoDisplayProven;
        // Jumper counts only: hole names wobble with no change on the board.
        String coarseBoard = jumperMemory.all().size() + "|" + buttonMemory.all().size() + "|" + reportedOled;
        if (agentNow != null && stallWatch.update(coarseBoard, handsOn,
                result.hasReliablePose() && hintProblem == null && !allWorking, now)) {
            sayOfferOfHelp();
        }
        // Asked for only once the hands have left the board: mid-wiring it would be a nuisance.
        boolean handsAway = lastHandsActiveMs < 0 || now - lastHandsActiveMs >= HANDS_RECENT_MS;
        buttonCheckReady = handsAway && buttonMemory.all().size() >= 2
                && reportedOled == com.goeum.bonusglass.partb.vision.OledScreenDetector.State.LIT;
        if (agentNow != null && buttonCheckThread == null
                && "arduino-dino-game".equals(activeCircuit.id)) {
            buttonCheckThread = new Thread(() -> runButtonCheck(agentNow), "button-check");
            buttonCheckThread.start();
        }
        if (activity >= 0) {
            Log.d("BoardActivity", String.format(Locale.US, "activity=%.1f floor=%.1f",
                    activity, scanTriggers.noiseFloor()));
        }
        CompletableFuture<BoardSnapshot> requested = pendingScan.getAndSet(null);
        if (trigger == null && requested == null) return;

        BoardSnapshot snapshot = captureSnapshot(trigger != null ? trigger : "agent_request",
                sample, result);
        if (requested != null) {
            scanTriggers.noteScan(now);
            requested.complete(snapshot);
        }
        if (trigger == null) return;
        Log.i("ScanTrigger", trigger);
        AssemblyAgent currentAgent = agent;
        if (currentAgent != null) currentAgent.observe(snapshot, now);
    }

    /**
     * Follows the Arduino for the whole game circuit session. Whether it reports at all says
     * whether it has power, which decides if a dark screen means anything. With the screen
     * working, the buttons are what is left that the camera cannot judge: their signal wires
     * leave the board. Presses are read from the Arduino, so this uses no model call.
     */
    private void runButtonCheck(AssemblyAgent source) {
        long lastPress = -1;
        boolean started = false;
        try {
            // Reading goes on after the check: the Arduino keeps settling whether the screen works.
            while (agent == source) {
                try {
                    org.json.JSONObject feed = source.arduinoFeed();
                    arduinoReporting = feed.optBoolean("available", false);
                    arduinoDisplayAnswers = feed.optBoolean("display_answers", false);
                    // Unplugging for a moment should not undo what was already shown to work.
                    if (arduinoReporting) arduinoDisplayProven = arduinoDisplayAnswers;
                    org.json.JSONArray presses = feed.optJSONArray("presses");
                    int count = presses == null ? 0 : presses.length();
                    if (arduinoReporting && buttonCheckReady && !started) {
                        started = true;
                        // Presses from before the request say nothing about this check.
                        if (count > 0) lastPress = presses.getJSONObject(count - 1).getLong("id");
                        sayButtonCheck(buttonCheck.start());
                    } else if (started && !buttonCheck.done()) {
                        for (int i = 0; i < count; i++) {
                            org.json.JSONObject press = presses.getJSONObject(i);
                            if (press.getLong("id") <= lastPress) continue;
                            lastPress = press.getLong("id");
                            Log.i("Scaffolding", "button check: press on " + press.getString("pin"));
                            slog("button_press", "pin", press.getString("pin"));
                            sayButtonCheck(buttonCheck.onPress(press.getString("pin")));
                        }
                    }
                } catch (IOException | org.json.JSONException error) {
                    arduinoReporting = false;   // no news is not a wiring problem
                }
                Thread.sleep(500);
            }
        } catch (InterruptedException stop) {
            Thread.currentThread().interrupt();
        } finally {
            arduinoReporting = false;
        }
    }

    private void sayButtonCheck(String line) {
        if (line == null) return;
        Log.i("Scaffolding", "button check: " + line);
        slog("button_check", "text", line);
        sendAgentGuidance(1, line);
        runOnUiThread(() -> {
            assistantMessage.setText("B·BOT · " + line);
            narrator.speak("button-check-" + System.nanoTime(), line, true);
        });
    }

    private void sayOfferOfHelp() {
        String line = "Need a hand?";
        Log.i("Scaffolding", "offer of help after a long pause");
        slog("offer", "text", line);
        sendAgentGuidance(1, com.goeum.bonusglass.ui.QuestionCue.glassesNote(line));
        runOnUiThread(() -> {
            assistantMessage.setText(com.goeum.bonusglass.ui.QuestionCue.phoneLine(line));
            String key = "offer-" + System.nanoTime();
            noteQuestion(key, line);
            narrator.speak(key, line, true);
        });
    }

    private void sayChangeSeen() {
        String line = "Oh, something changed. Let me take a look.";
        Log.i("Scaffolding", "hint dropped: the board changed");
        slog("hint_dropped", "text", line, "from_level", reportedHintLevel);
        pendingQuestion.clear();   // the hint's question no longer fits
        sendAgentGuidance(0, "Looking again");
        runOnUiThread(() -> {
            narrator.interrupt();
            assistantMessage.setText("B·BOT · " + line);
            narrator.speak("change-" + System.nanoTime(), line, true);
        });
    }

    /** The fixed sentence for a help level 1-3, or null. */
    private String levelLine(int level) {
        // Power wires ticked only with the assistant's eyes are the first suspect; no new look.
        String recheck = com.goeum.bonusglass.partb.scaffolding.HintLadder.powerRecheck(hintProblem, level,
                aiChecked.contains("plus5v") || aiChecked.contains("gnd"));
        return recheck != null ? recheck
                : com.goeum.bonusglass.partb.scaffolding.HintLadder.spoken(hintProblem, level, hintBox != null);
    }

    /** Help levels 1 to 3 are fixed sentences, so they cost no model call. */
    private void speakFixedHint(int level) {
        boolean hasBox = hintBox != null;
        String recheck = com.goeum.bonusglass.partb.scaffolding.HintLadder.powerRecheck(hintProblem, level,
                aiChecked.contains("plus5v") || aiChecked.contains("gnd"));
        String line = levelLine(level);
        if (line == null) return;
        Log.i("Scaffolding", "fixed hint at level " + level + ": " + line);
        slog("hint_line", "level", level, "problem", hintProblem, "text", line, "box", hasBox);
        String questionNote = com.goeum.bonusglass.ui.QuestionCue.glassesNote(line);
        sendAgentGuidance(level, questionNote != null ? questionNote : recheck != null
                ? com.goeum.bonusglass.partb.scaffolding.HintLadder.POWER_RECHECK_NOTE
                : com.goeum.bonusglass.partb.scaffolding.HintLadder.glassesNote(level, hasBox));
        runOnUiThread(() -> {
            assistantMessage.setText(com.goeum.bonusglass.ui.QuestionCue.phoneLine(line));
            String key = "hint-" + System.nanoTime();
            noteQuestion(key, line);
            narrator.speak(key, line, true);
        });
    }

    /** What the circuit looks like now, leaving out what varies with no change on the board. */
    private String boardChangeKey() {
        List<String> jumpers = new ArrayList<>();
        for (JumperWireDetector.Jumper j : jumperMemory.all()) {
            jumpers.add(j.color + " " + j.holeA + "-" + j.holeB);
        }
        java.util.Collections.sort(jumpers);
        ResistorDetectionResult resistor = resistorMemory.current();
        return jumpers + "|" + (resistor == null ? "" : resistor.terminalA + "-" + resistor.terminalB)
                + "|" + (ledMemory.current() != null) + "|" + buttonMemory.all().size()
                + "|" + PowerLeadDetector.summary(positiveLead(), groundLead())
                + "|" + reportedOled + "|" + emptyBoardCaptured;
    }

    /** What has been detected, in a corner of the phone video and the glasses view. */
    private void updateDetectedList(List<JumperWireDetector.Jumper> jumpers, boolean led,
                                    boolean button, boolean supply, boolean ground) {
        List<String> parts = new ArrayList<>();
        if (resistorMemory.current() != null) parts.add("Resistor");
        if (led) parts.add("LED");
        int buttons = Math.max(buttonMemory.all().size(), button ? 1 : 0);
        if (buttons > 0) parts.add(buttons == 1 ? "Button" : buttons + " buttons");
        if (screenNow != null && circuitHasOled) {
            parts.add(screenNow == OledScreenDetector.State.LIT ? "Screen on" : "Screen off");
        }
        if (supply) parts.add("+5V wire");
        if (ground) parts.add("GND wire");
        List<String> wires = new ArrayList<>();
        for (JumperWireDetector.Jumper j : jumpers) {
            wires.add(capitalize(j.color) + " " + j.holeA + "-" + j.holeB);
        }
        wires = com.goeum.bonusglass.partb.DetectedPartsList.withoutRailTwins(wires);
        List<String> phoneParts = new ArrayList<>(parts);
        List<String> byAi = aiAlsoSeen;
        for (String item : byAi) phoneParts.add("AI: " + item);
        if (!byAi.isEmpty()) parts.add("AI saw " + byAi.size() + " more");
        String list = com.goeum.bonusglass.partb.DetectedPartsList.text(phoneParts, wires);
        if (!list.equals(shownPartsList)) {
            shownPartsList = list;
            detectedPartsList.setText(list);
            detectedPartsList.setVisibility(list.isEmpty() ? View.GONE : View.VISIBLE);
        }
        GlassesDisplayClient display = glassesDisplay;
        String glasses = com.goeum.bonusglass.partb.DetectedPartsList.glassesText(parts, wires.size());
        if (display != null && !glasses.equals(sentGlassesPartsList)) {
            sentGlassesPartsList = glasses;
            display.showParts(glasses);
        }
    }

    private void updateBoardOrientationLabel() {
        boardOrientationButton.setText(boardTurnedAround ? "Labels B" : "Labels A");
    }

    private static float[] landmarks(BreadboardLattice lattice) {
        if (lattice == null) return null;
        float[] points = new float[LANDMARK_HOLES.length * 2];
        for (int i = 0; i < LANDMARK_HOLES.length; i++) {
            float[] p = lattice.framePoint(LANDMARK_HOLES[i]);
            points[i * 2] = p[0];
            points[i * 2 + 1] = p[1];
        }
        return points;
    }

    private BoardSnapshot captureSnapshot(String trigger, Bitmap sample,
                                          BoardTrackingResult result) {
        boolean tracked = result.hasReliablePose();
        List<String> jumperText = new ArrayList<>();
        for (JumperWireDetector.Jumper j : jumperMemory.all()) {
            jumperText.add(j.color + " " + j.holeA + "-" + j.holeB);
        }
        ResistorDetectionResult resistor = resistorMemory.current();
        String partsReport = PartsReport.describe(jumperText,
                resistor == null ? null : new String[]{resistor.terminalA, resistor.terminalB},
                ledMemory.current() != null, buttonMemory.current() != null,
                PowerLeadDetector.summary(positiveLead(), groundLead()),
                extraPartsReport());
        byte[] jpeg = tracked
                ? BoardActivityMeter.rectifiedJpeg(sample, result.outlineOrBoard(),
                AGENT_IMAGE_WIDTH, AGENT_IMAGE_HEIGHT)
                : BoardActivityMeter.frameJpeg(sample, 1024);
        return new BoardSnapshot(trigger, tracked, result.confidence, emptyBoardCaptured,
                partsReport, jpeg, tracked);
    }

    /** The camera misjudges a lit screen now and then; the Arduino's own reply settles it. */
    private com.goeum.bonusglass.partb.vision.OledScreenDetector.State screenState() {
        com.goeum.bonusglass.partb.vision.OledScreenDetector.State seen = latestOled;
        return seen == com.goeum.bonusglass.partb.vision.OledScreenDetector.State.DARK && arduinoReporting && arduinoDisplayAnswers
                ? com.goeum.bonusglass.partb.vision.OledScreenDetector.State.LIT : seen;
    }

    /** Parts only some circuits have, worded for the model; empty when there are none. */
    private String extraPartsReport() {
        List<String> lines = new ArrayList<>();
        if (circuitHasOled) {
            switch (screenState()) {
                case LIT: lines.add("OLED screen: lit"); break;
                case DARK: lines.add("OLED screen: module seen, screen dark (not lit; if the "
                        + "Arduino is powered, the SDA/SCL or power wiring is likely wrong)"); break;
                default: lines.add("OLED screen: not seen");
            }
        }
        String progress = connectionProgress;
        if (progress != null) lines.add(progress);
        long nowMs = SystemClock.elapsedRealtime();
        lines.add(lastHandsActiveMs >= 0 && nowMs - lastHandsActiveMs < HANDS_RECENT_MS
                ? "learner's hands: on the board, working" : "learner's hands: off the board");
        List<String> byAi = aiAlsoSeen;
        if (!byAi.isEmpty()) lines.add("you saw earlier (the camera pipeline missed them): " + String.join(", ", byAi));
        if (!aiChecked.isEmpty()) lines.add("checklist items you ticked by eye, not seen by the camera, so the first to doubt if the display stays dark: " + String.join(", ", aiChecked));
        if (hintProblem != null) {
            StringBuilder hint = new StringBuilder("help level ").append(hintLevel)
                    .append(" of 4 for problem '").append(hintProblem).append('\'');
            double[] box = hintBox;
            if (box != null && hintLevel >= 2) {
                hint.append(String.format(Locale.US,
                        "; a yellow box is shown on the board around columns %d-%d, %s",
                        Math.max(1, (int) Math.round(box[0])), (int) Math.round(box[2]),
                        describeRows(box[1], box[3])));
            }
            lines.add(hint.toString());
        }
        int buttons = buttonMemory.all().size();
        if (activeCircuit != null && "arduino-dino-game".equals(activeCircuit.id)) {
            lines.add("push buttons seen: " + buttons + " of 2 (leg holes approximate)");
        }
        return String.join("; ", lines);
    }

    private void showAgentProgress(AssemblyAgent.Progress progress) {
        // On the game circuit the panel shows the Arduino's proof, and the assistant's judgment
        // only as "seen by AI" next to it; the panel itself is drawn with the tracking results.
        if ("arduino-dino-game".equals(activeCircuit.id)) {
            aiSeenNets = new java.util.HashSet<>(progress.completed);
            aiWrongNets = new java.util.HashSet<>(progress.incorrect);
            return;
        }
        int total = activeCircuit.referenceNets.size();
        int done = progress.completed.size();
        coverageSummary.setText(String.format(Locale.US,
                "Progress · %d / %d connections done · %d incorrect",
                done, total, progress.incorrect.size()));
        StringBuilder graph = new StringBuilder("Current circuit (assistant's view)\n");
        for (com.goeum.bonusglass.partb.circuit.CircuitDefinition.ReferenceNet net : activeCircuit.referenceNets) {
            String mark = progress.incorrect.contains(net.id) ? "✕"
                    : progress.completed.contains(net.id) ? "●" : "○";
            String state = progress.incorrect.contains(net.id) ? "INCORRECT"
                    : progress.completed.contains(net.id) ? "DONE" : "NOT YET";
            graph.append(mark).append(' ').append(net.label).append(" · ").append(state).append('\n');
        }
        if (!progress.nextStep.isEmpty()) graph.append("Next: ").append(progress.nextStep);
        circuitGraphSummary.setText(graph.toString().trim());
    }

    private void configureSpeechRecognition() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            assistantMicButton.setEnabled(false);
            assistantMicButton.setText("No mic");
            return;
        }
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this);
        speechIntent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        speechIntent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        speechIntent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.US.toLanguageTag());
        speechIntent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false);
        speechRecognizer.setRecognitionListener(new RecognitionListener() {
            @Override public void onReadyForSpeech(Bundle params) {
                assistantMicButton.setText("Listening");
                if (listeningForAnswer) {
                    assistantMessage.setText(lineBeforeListening + "\n🎤 Listening for your answer…");
                } else {
                    assistantMessage.setText("B·BOT · I'm listening…");
                }
            }
            @Override public void onResults(Bundle results) {
                assistantMicButton.setText("Mic");
                ArrayList<String> matches = results.getStringArrayList(
                        SpeechRecognizer.RESULTS_RECOGNITION);
                boolean asked = matches != null && !matches.isEmpty();
                if (asked && listeningForAnswer) {
                    float[] scores = results.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES);
                    double confidence = scores != null && scores.length > 0 ? scores[0] : -1;
                    asked = com.goeum.bonusglass.ui.AnswerFilter.accept(matches.get(0), confidence, false);
                    Log.i("Conversation", (asked ? "heard " : "ignored ") + "\"" + matches.get(0)
                            + "\" (" + confidence + ")");
                    if (!asked) assistantMessage.setText(lineBeforeListening);
                }
                listeningForAnswer = false;
                endVoiceQuestion(asked);
                if (asked) {
                    assistantInput.setText(matches.get(0));
                    answerCircuitQuestion("phone_mic");
                }
            }
            @Override public void onError(int error) {
                boolean forAnswer = listeningForAnswer;
                listeningForAnswer = false;
                endVoiceQuestion(false);
                assistantMicButton.setText("Mic");
                if (forAnswer && (error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                        || error == SpeechRecognizer.ERROR_NO_MATCH)) {
                    Log.i("Conversation", "no answer (" + error + ")");
                    assistantMessage.setText(lineBeforeListening);
                    return;
                }
                assistantMessage.setText("B·BOT · I could not understand that. Please try again.");
            }
            @Override public void onBeginningOfSpeech() { speechBegan = true; }
            @Override public void onRmsChanged(float rmsdB) { }
            @Override public void onBufferReceived(byte[] buffer) { }
            @Override public void onEndOfSpeech() { }
            @Override public void onPartialResults(Bundle partialResults) { }
            @Override public void onEvent(int eventType, Bundle params) { }
        });
    }

    private void startVoiceQuestion() {
        if (speechRecognizer == null) return;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 41);
            return;
        }
        if (voiceListening) {          // a second tap means "I'm done talking"
            speechRecognizer.stopListening();
            return;
        }
        voiceListening = true;
        narrator.startListening();     // stops anything playing so the mic doesn't hear it
        AssemblyAgent currentAgent = agent;
        if (currentAgent != null) currentAgent.setLearnerSpeaking(true);
        speechRecognizer.startListening(speechIntent);
    }

    private void noteQuestion(String key, String line) {
        String q = com.goeum.bonusglass.ui.QuestionCue.question(line);
        awaitingAnswerKey = q != null ? key : null;
        pendingQuestion.asked(q, SystemClock.elapsedRealtime());
        if (q != null) slog("question", "text", q, "pending", pendingQuestion.pending());
    }

    private void slog(String type, Object... fields) {
        com.goeum.bonusglass.partb.session.SessionLog log = sessionLog;
        if (log != null) log.event(type, fields);
    }

    /** Logs a new problem or help level; cause null means the ladder's own update. */
    private void noteLevel(int level, String problem, String cause) {
        synchronized (levelLock) {
            boolean same = java.util.Objects.equals(problem, loggedProblem);
            if (!same) slog("problem", "problem", problem, "was", loggedProblem);
            if (level != loggedLevel) {
                slog("level", "level", level, "from", loggedLevel, "problem", problem, "cause",
                        cause != null ? cause : problem == null ? "solved" : same ? "time" : "problem_changed");
            }
            loggedProblem = problem;
            loggedLevel = level;
        }
    }

    private void startSessionLog(CircuitDefinition circuit) {
        String extra = getIntent().getStringExtra(
                com.goeum.bonusglass.partb.session.AssemblySessionConfig.EXTRA_CONDITION);
        if (extra != null && !extra.trim().isEmpty()) condition = extra.trim();
        enforce = com.goeum.bonusglass.partb.scaffolding.LevelGate.enforced(condition);
        Bundle extras = getIntent().getExtras();
        aiBoxes = com.goeum.bonusglass.partb.session.AssemblySessionConfig.flag(extras == null ? null
                : extras.get(com.goeum.bonusglass.partb.session.AssemblySessionConfig.EXTRA_AI_BOX));
        aiEvents = com.goeum.bonusglass.partb.session.AssemblySessionConfig.flag(extras == null ? null
                : extras.get(com.goeum.bonusglass.partb.session.AssemblySessionConfig.EXTRA_AI_EVENTS));
        if (agent != null) agent.setEvents(aiEvents);
        java.io.File dir = getExternalFilesDir("sessions");
        if (dir == null) return;
        String id = new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new java.util.Date())
                + "-" + Integer.toHexString(0x1000 + new java.util.Random().nextInt(0xf000));
        sessionLog = new com.goeum.bonusglass.partb.session.SessionLog(new java.io.File(dir,
                id + "_" + circuit.id + "_" + condition.replaceAll("[^A-Za-z0-9_-]", "")
                + "_box-" + (aiBoxes ? "on" : "off") + "_events-" + (aiEvents ? "on" : "off") + ".jsonl"));
        slog("session_start", "session_id", id, "circuit", circuit.id, "condition", condition, "enforce", enforce,
                "ai_box", aiBoxes, "ai_events", aiEvents,
                "app_version", BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")",
                "demo_timing", isDemoOn());
        Log.i("SessionLog", sessionLog.file().getAbsolutePath());
    }

    private void listenForAnswer() {
        if (voiceListening || narrator.isMuted()) return;
        if (!answersAuto()) {
            com.goeum.bonusglass.agent.GlassesVoice voice = glassesVoice;
            if (voice != null && voice.reachable()) {
                assistantMessage.setText(assistantMessage.getText() + "\nTap the glasses to answer.");
            }
            return;
        }
        com.goeum.bonusglass.agent.GlassesVoice voice = glassesVoice;
        AssemblyAgent currentAgent = agent;
        if (voice != null && voice.reachable() && currentAgent != null) {
            Log.i("Conversation", "listening for an answer on the glasses");
            narrator.startListening();
            currentAgent.setLearnerSpeaking(true);
            new Thread(() -> {
                byte[] wav = voice.listen();
                runOnUiThread(() -> {
                    narrator.stopListening(false);
                    currentAgent.setLearnerSpeaking(false);
                });
                if (wav == null) {
                    Log.i("Conversation", "no answer");
                    return;
                }
                handleHeard(currentAgent, wav, false);
            }, "answer-glasses").start();
            return;
        }
        if (speechRecognizer == null
                || checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        listeningForAnswer = true;
        speechBegan = false;
        lineBeforeListening = assistantMessage.getText();
        Log.i("Conversation", "listening for an answer on the phone");
        startVoiceQuestion();
        assistantMessage.postDelayed(() -> {
            if (listeningForAnswer && !speechBegan && speechRecognizer != null) {
                Log.i("Conversation", "no answer started within " + ANSWER_ONSET_MS + " ms");
                speechRecognizer.cancel();
                listeningForAnswer = false;
                endVoiceQuestion(false);
                assistantMicButton.setText("Mic");
                assistantMessage.setText(lineBeforeListening);
            }
        }, ANSWER_ONSET_MS);
    }

    private boolean answersAuto() {
        return getSharedPreferences(ANSWER_PREFS, MODE_PRIVATE).getBoolean(ANSWER_AUTO, false);
    }

    private void updateAnswerModeLabel() {
        answerModeButton.setText(answersAuto() ? "Auto" : "Tap");
    }

    private void startTapToTalkLoop(com.goeum.bonusglass.agent.GlassesVoice voice, int session) {
        new Thread(() -> {
            int failures = 0;
            while (connectionId == session && glassesVoice == voice) {
                long asked = SystemClock.elapsedRealtime();
                byte[] wav = voice.awaitTap();
                AssemblyAgent currentAgent = agent;
                boolean heard = wav != null && currentAgent != null && handleHeard(currentAgent, wav, true);
                // The real glasses hold the request open; a quick empty or failed answer means no
                // glasses (a replay, an old app) or no laptop, so wait before asking again.
                boolean quick = SystemClock.elapsedRealtime() - asked < 1000;
                if (heard || !quick) {
                    failures = 0;
                    continue;
                }
                try {
                    Thread.sleep(Math.min(30_000L, 2_000L << Math.min(4, failures++)));
                } catch (InterruptedException e) {
                    return;
                }
            }
        }, "tap-to-talk").start();
    }

    /** Background thread: WAV → laptop speech-to-text → filter → assistant. @return false if not transcribed */
    private boolean handleHeard(AssemblyAgent currentAgent, byte[] wav, boolean deliberate) {
        AssemblyAgent.Heard heard = currentAgent.transcribe(wav);
        if (heard == null) return false;
        boolean accepted = com.goeum.bonusglass.ui.AnswerFilter.accept(heard.text, heard.confidence, deliberate);
        Log.i("Conversation", (accepted ? "heard " : "ignored ") + "\"" + heard.text + "\" ("
                + heard.confidence + (deliberate ? ", tapped)" : ")"));
        if (!accepted) return true;
        runOnUiThread(() -> {
            assistantInput.setText(heard.text);
            answerCircuitQuestion("glasses");
        });
        return true;
    }

    private void endVoiceQuestion(boolean asked) {
        voiceListening = false;
        narrator.stopListening(asked);
        AssemblyAgent currentAgent = agent;
        if (currentAgent != null) currentAgent.setLearnerSpeaking(false);
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                                      int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == 41 && grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            startVoiceQuestion();
        }
    }

    private void sendAgentGuidance(int level, String message) {
        glassesLine = message;
        if (bbot != null) bbot.say(level, message);   // the phone video shows what the glasses show
        GlassesDisplayClient display = glassesDisplay;
        if (display != null) display.showGuidance(level, message);
    }

    private boolean isDemoOn() {
        return getSharedPreferences(DEMO_PREFS, MODE_PRIVATE).getBoolean(DEMO_ON, false);
    }

    /** In front of an audience the whole ladder has to fit in under a minute. */
    private void applyDemoTiming() {
        boolean on = isDemoOn();
        hintLadder.setTiming(on ? DEMO_FIRST_HINT_MS : com.goeum.bonusglass.partb.scaffolding.HintLadder.FIRST_STEP_MS,
                on ? DEMO_NEXT_HINT_MS : com.goeum.bonusglass.partb.scaffolding.HintLadder.STEP_MS);
        stallWatch.setStallMs(on ? DEMO_STALL_MS : com.goeum.bonusglass.partb.scaffolding.StallWatch.STALL_MS);
        demoModeButton.setText("Demo");
        demoModeButton.setAlpha(on ? 1f : .5f);
        slog("timing", "demo", on);
    }

    private void updateVoiceMuteLabel() {
        boolean muted = narrator.isMuted();
        voiceMuteButton.setText(muted ? "Muted" : "Sound");
        ((com.google.android.material.button.MaterialButton) voiceMuteButton).setIconResource(muted
                ? android.R.drawable.ic_lock_silent_mode : android.R.drawable.ic_lock_silent_mode_off);
    }

    private void startDashboard() {
        try {
            dashboardServer = new ResearchDashboardServer();
            dashboardServer.start();
            showDashboardAddress();
            updateDashboard();
        } catch (Exception error) {
            dashboardAddress.setText("Graph off · 8090 busy");
            Log.w("ResearchDashboard", "Unable to start dashboard", error);
        }
    }

    /** The phone's address changes with the network (school Wi-Fi, hotspot): keep the link current. */
    private void showDashboardAddress() {
        ResearchDashboardServer server = dashboardServer;
        if (server == null || isFinishing()) return;
        String text = "Graph " + server.address();
        if (!text.contentEquals(dashboardAddress.getText())) dashboardAddress.setText(text);
        dashboardAddress.postDelayed(this::showDashboardAddress, 5_000);
    }

    private void updateDashboard() {
        ResearchDashboardServer server = dashboardServer;
        CircuitDefinition circuit = activeCircuit;
        if (server == null || circuit == null) return;
        try {
            JSONObject root = new JSONObject();
            root.put("circuit", circuit.name);
            BoardTrackingResult tracking = latestTrackingResult;
            root.put("trackingState", tracking == null ? "WAITING" : tracking.state.name());
            root.put("confidence", tracking == null ? 0 : tracking.confidence);
            root.put("holes", tracking == null || tracking.holeCenters == null
                    ? 0 : tracking.holeCenters.length / 2);
            root.put("processingMs", tracking == null ? 0 : tracking.processingTimeMs);
            root.put("cvEnabled", visionAnalysisEnabled);
            root.put("gridFitted", latestLattice != null);
            AutoZoom zoom = autoZoom;
            root.put("autoZoom", zoom != null);
            root.put("zoom", zoom == null ? 0 : 1 / zoom.window()[2]);
            root.put("boardFill", boardFill(tracking));
            root.put("fps", latestStreamFps);
            StreamMetrics.Snapshot stream = streamMetrics.snapshot();
            root.put("receivedFps", stream.receivedFps);
            root.put("payloadMbps", stream.payloadMbps);
            root.put("arrivalJitterMs", stream.arrivalJitterMs);
            root.put("stalls", stream.stalls);
            root.put("stallDurationMs", stream.stallDurationMs);
            root.put("decoderDrops", stream.decoderDrops);
            root.put("senderDrops", stream.senderDrops);   // drops at the source: glasses sender or replay server
            root.put("streamSource", streamSource);
            root.put("receivedFrames", stream.receivedFrames);
            root.put("assistant", assistantMessage == null ? "Waiting for session state."
                    : assistantMessage.getText().toString().replaceFirst("^Assistant( asks)? · ", ""));
            root.put("glasses", glassesLine);
            root.put("buildMode", buildGuide == null ? "none" : buildGuide.mode());

            JSONArray nodes = new JSONArray();
            for (ComponentDefinition component : circuit.components) {
                for (TerminalDefinition terminal : component.terminals) {
                    JSONObject node = new JSONObject();
                    node.put("id", component.id + "." + terminal.id);
                    node.put("label", terminal.label);
                    node.put("componentId", component.id);
                    node.put("component", component.label);
                    nodes.put(node);
                }
            }
            root.put("nodes", nodes);

            JSONArray edges = new JSONArray();
            JSONArray nets = new JSONArray();
            java.util.Map<String, String> states = netStates;
            int done = 0;
            for (ReferenceNet net : circuit.referenceNets) {
                String detail = states.containsKey(net.id) ? states.get(net.id) : "UNKNOWN";
                String state = detail.startsWith("DONE") ? "CORRECT"
                        : detail.startsWith("LOOKS WRONG") ? "INCORRECT"
                        : detail.equals("SEEN BY AI") ? "SEEN" : "UNKNOWN";
                if (state.equals("CORRECT") || state.equals("SEEN")) done++;
                JSONObject netJson = new JSONObject();
                netJson.put("id", net.id);
                netJson.put("label", net.label);
                netJson.put("state", state);
                netJson.put("detail", detail);
                nets.put(netJson);
                TerminalRef first = null;
                for (TerminalRef terminal : net.terminals) {
                    if (first == null) {
                        first = terminal;
                    } else {
                        JSONObject edge = new JSONObject();
                        edge.put("source", first.toString());
                        edge.put("target", terminal.toString());
                        edge.put("label", net.label);
                        edge.put("state", state);
                        edge.put("kind", "required");
                        edges.put(edge);
                    }
                }
            }
            root.put("nets", nets);
            root.put("edges", edges);
            root.put("coverage", circuit.referenceNets.isEmpty() ? 0
                    : done / (double) circuit.referenceNets.size());
            server.update(root.toString());
        } catch (Exception error) {
            Log.w("ResearchDashboard", "Unable to serialize dashboard state", error);
        }
    }

    @Override protected void onDestroy() {
        if (speechRecognizer != null) {
            speechRecognizer.destroy();
            speechRecognizer = null;
        }
        emptyBoardCaptured = false;
        resistorDetector.reset();
        AssemblyAgent currentAgent = agent;
        agent = null;
        if (currentAgent != null) currentAgent.shutdown();
        narrator.shutdown();
        com.goeum.bonusglass.partb.session.SessionLog log = sessionLog;
        if (log != null) {
            slog("session_end");
            log.shutdown();
        }
        if (dashboardServer != null) {
            dashboardServer.close();
            dashboardServer = null;
        }
        super.onDestroy();
    }

    private void configureVideoTransform(int videoWidth, int videoHeight, int rotation) {
        videoTexture.post(() -> {
            int viewWidth = videoTexture.getWidth();
            int viewHeight = videoTexture.getHeight();
            if (viewWidth == 0 || viewHeight == 0) return;

            boolean sideways = rotation == 90 || rotation == 270;
            float rotatedWidth = sideways ? videoHeight : videoWidth;
            float rotatedHeight = sideways ? videoWidth : videoHeight;
            // Grow the video box to the video's own shape (the glasses video is portrait), so
            // the whole frame shows at full width instead of a cropped band.
            int fullHeight = Math.round(viewWidth * rotatedHeight / rotatedWidth);
            View box = (View) videoTexture.getParent();
            if (Math.abs(box.getHeight() - fullHeight) > 2) {
                android.view.ViewGroup.LayoutParams params = box.getLayoutParams();
                params.height = fullHeight;
                box.setLayoutParams(params);
                box.post(() -> configureVideoTransform(videoWidth, videoHeight, rotation));
                return;
            }
            float targetScale = Math.max(viewWidth / rotatedWidth, viewHeight / rotatedHeight);
            float correctionX = targetScale * videoWidth / viewWidth;
            float correctionY = targetScale * videoHeight / viewHeight;
            float centerX = viewWidth / 2f;
            float centerY = viewHeight / 2f;

            Matrix transform = new Matrix();
            transform.setScale(correctionX, correctionY, centerX, centerY);
            transform.postRotate(rotation, centerX, centerY);
            videoTexture.setTransform(transform);
            boardTrackingOverlay.setVideoTransform(transform);
            bbot.setVideoTransform(transform);

            Log.i("VideoTransform", "video=" + videoWidth + "x" + videoHeight
                    + " view=" + viewWidth + "x" + viewHeight
                    + " rotation=" + rotation
                    + " correction=" + correctionX + "," + correctionY);
        });
    }
}
