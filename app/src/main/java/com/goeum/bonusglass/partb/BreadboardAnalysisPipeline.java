package com.goeum.bonusglass.partb;

import android.graphics.Bitmap;

import com.goeum.bonusglass.partb.model.BoardObservation;
import com.goeum.bonusglass.partb.model.CircuitState;
import com.goeum.bonusglass.partb.model.GuidanceDecision;
import com.goeum.bonusglass.partb.scaffolding.ScaffoldingEngine;
import com.goeum.bonusglass.partb.scaffolding.SkeletonScaffoldingEngine;
import com.goeum.bonusglass.partb.scaffolding.TaskGraphScaffoldingEngine;
import com.goeum.bonusglass.partb.taskgraph.TaskGraph;
import com.goeum.bonusglass.partb.transport.GuidanceTransport;
import com.goeum.bonusglass.partb.transport.NoOpGuidanceTransport;
import com.goeum.bonusglass.partb.vision.BoardDetector;
import com.goeum.bonusglass.partb.vision.CircuitStateRecognizer;
import com.goeum.bonusglass.partb.vision.UnconfiguredVision;
import com.goeum.bonusglass.partb.vision.HeuristicBoardDetector;
import com.goeum.bonusglass.partb.vision.ColorGridCircuitRecognizer;

/**
 * One-hertz Part B entry point. It confirms a state only after two identical,
 * unobstructed observations and never uses raw frame differencing.
 */
public final class BreadboardAnalysisPipeline {
    public static final class Result {
        public final BoardObservation board;
        public final GuidanceDecision guidance;
        public final String summary;

        Result(BoardObservation board, GuidanceDecision guidance, String summary) {
            this.board = board;
            this.guidance = guidance;
            this.summary = summary;
        }
    }

    private final BoardDetector boardDetector;
    private final CircuitStateRecognizer recognizer;
    private final ScaffoldingEngine scaffolding;
    private final GuidanceTransport transport;
    private CircuitState stableState = CircuitState.empty();
    private CircuitState candidateState;
    private int candidateCount;

    public BreadboardAnalysisPipeline(BoardDetector boardDetector,
                                      CircuitStateRecognizer recognizer,
                                      ScaffoldingEngine scaffolding,
                                      GuidanceTransport transport) {
        this.boardDetector = boardDetector;
        this.recognizer = recognizer;
        this.scaffolding = scaffolding;
        this.transport = transport;
    }

    public static BreadboardAnalysisPipeline createSkeleton() {
        UnconfiguredVision vision = new UnconfiguredVision();
        return new BreadboardAnalysisPipeline(vision, vision,
                new SkeletonScaffoldingEngine(), new NoOpGuidanceTransport());
    }

    public static BreadboardAnalysisPipeline createMvp(GuidanceTransport transport) {
        return new BreadboardAnalysisPipeline(new HeuristicBoardDetector(),
                new ColorGridCircuitRecognizer(),
                new TaskGraphScaffoldingEngine(TaskGraph.coloredLedDemo()), transport);
    }

    public synchronized Result analyze(Bitmap frame, long frameId, long timestampNs) {
        BoardObservation board = boardDetector.detect(frame);
        if (board.status != BoardObservation.Status.VISIBLE) {
            candidateState = null;
            candidateCount = 0;
            GuidanceDecision none = GuidanceDecision.none(frameId, timestampNs,
                    board.status.name().toLowerCase());
            return new Result(board, none, "Part B: " + board.status.name());
        }

        CircuitState observed = recognizer.recognize(frame, board);
        if (observed.equals(candidateState)) candidateCount++;
        else {
            candidateState = observed;
            candidateCount = 1;
        }

        if (candidateCount < 2) {
            GuidanceDecision none = GuidanceDecision.none(frameId, timestampNs,
                    "waiting for stable observation");
            return new Result(board, none, "Part B: confirming state 1/2");
        }

        GuidanceDecision decision = scaffolding.decide(frameId, timestampNs,
                stableState, candidateState);
        stableState = candidateState;
        transport.send(decision);
        return new Result(board, decision, "Part B: stable, level " + decision.level);
    }
}
