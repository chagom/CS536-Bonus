package com.goeum.bonusglass.partb.vision;

import android.graphics.Bitmap;
import android.os.SystemClock;

import com.goeum.bonusglass.partb.board.BreadboardLattice;
import com.goeum.bonusglass.partb.board.FootprintSelector;
import com.goeum.bonusglass.partb.model.BoardTrackingResult;
import com.goeum.bonusglass.partb.model.BoardTrackingResult.BoardRegion;
import com.goeum.bonusglass.partb.model.ResistorDetectionResult;
import com.goeum.bonusglass.partb.observation.SightingMemory;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Per-frame recognition, shared by the app and the benchmark: pose and grid, then the parts. */
public final class FrameAnalyzer {
    public static final int BOARD_COLUMNS = 30;

    public final PlanarBreadboardTracker tracker = new PlanarBreadboardTracker(
            new BoardRegion(.18f, .24f, .58f, .58f));
    public final ResistorLeadDetector resistor = new ResistorLeadDetector();
    public final PowerLeadDetector power = new PowerLeadDetector();
    public final JumperWireDetector jumpers = new JumperWireDetector();
    public final PartBodyDetector parts = new PartBodyDetector();
    public final OledScreenDetector oled = new OledScreenDetector();

    /** Buttons seen over recent frames: their bodies are kept out of the wire search. */
    public final SightingMemory<FootprintSelector.Button> buttonMemory;

    private volatile PartBodyDetector.Result lastParts;   // seen, maybe not yet remembered
    private volatile double[] oledBox;
    private volatile float[] boardOutline;   // of the last fitGrid frame, for when the grid fails
    private volatile List<double[]> lastMask = new ArrayList<>();

    /** The wire search mask used on the last frame, in lattice units (debugging, benchmark). */
    public List<double[]> lastMask() {
        return lastMask;
    }

    public FrameAnalyzer(int forgetAfterUnseenFrames) {
        buttonMemory = new SightingMemory<>(forgetAfterUnseenFrames, FrameAnalyzer::sameButton)
                .byMostCommon(b -> b.sideA[0] + "-" + b.sideB[0]);
    }

    /** The same button can read one column or row off from frame to frame. */
    public static boolean sameButton(FootprintSelector.Button a, FootprintSelector.Button b) {
        return SightingMemory.holesAdjacent(a.sideA[0], b.sideA[0])
                || SightingMemory.holesAdjacent(a.sideA[0], b.sideB[0]);
    }

    /** Forgets the last parts seen (the parts memories are the caller's to reset). */
    public void forgetLastParts() {
        lastParts = null;
    }

    /** What the parts step read in one frame, with how long each detector took. */
    public static final class Reading {
        public final ResistorDetectionResult resistor;
        public final PowerLeadDetector.Result power;
        public final List<JumperWireDetector.Jumper> jumpers;
        public final PartBodyDetector.Result parts;
        public final OledScreenDetector.Result oled;   // null when the circuit has no OLED

        /** null when the circuit has no LED or the board was not found */
        public final LedGlowDetector.Glow ledGlow;
        public final long resistorMs, powerMs, jumperMs, partsMs;

        Reading(ResistorDetectionResult resistor, PowerLeadDetector.Result power,
                List<JumperWireDetector.Jumper> jumpers, PartBodyDetector.Result parts,
                OledScreenDetector.Result oled, LedGlowDetector.Glow ledGlow, long[] ms) {
            this.resistor = resistor;
            this.power = power;
            this.jumpers = jumpers;
            this.parts = parts;
            this.oled = oled;
            this.ledGlow = ledGlow;

            resistorMs = ms[0];
            powerMs = ms[1];
            jumperMs = ms[2];
            partsMs = ms[3];
        }
    }

    /** The hole grid for a tracked frame, or null when the pose is unsure or the fit fails. */
    public BreadboardLattice fitGrid(BoardTrackingResult result, int rotation, boolean turnedAround,
                                     BreadboardLattice previous) {
        boardOutline = result.hasReliablePose() ? result.outlineOrBoard() : null;
        return result.hasReliablePose() && result.holeCenters != null
                ? BreadboardLattice.fit(result.holeCenters, result.boardCorners, BOARD_COLUMNS,
                rotation, turnedAround, previous) : null;
    }

    /**
     * Reads the parts on a frame with a reliable pose.
     * @param previousJumpers last frame's wires
     */
    public Reading read(Bitmap frame, BreadboardLattice lattice,
                        List<JumperWireDetector.Jumper> previousJumpers,
                        boolean hasResistor, boolean hasOled) {
        long[] ms = new long[4];
        long start = SystemClock.elapsedRealtime();
        Set<String> jumperEnds = new HashSet<>();

        for (JumperWireDetector.Jumper j : previousJumpers) {
            jumperEnds.add(j.holeA);
            jumperEnds.add(j.holeB);
        }

        ResistorDetectionResult resistorResult = hasResistor
                ? resistor.detect(frame, lattice, jumperEnds)
                : ResistorDetectionResult.none("circuit has no resistor");
        ms[0] = SystemClock.elapsedRealtime() - start;
        start += ms[0];

        PowerLeadDetector.Result powerResult = power.detect(frame, lattice);
        ms[1] = SystemClock.elapsedRealtime() - start;
        start += ms[1];

        ResistorDetectionResult known = resistorResult.detected ? resistorResult : null;
        lastMask = partAreas(lattice, hasOled);
        jumpers.setExcludedAreas(lastMask);

        List<JumperWireDetector.Jumper> wires = jumpers.detect(frame, lattice,
                known == null ? null : known.imageEndpoints);
        ms[2] = SystemClock.elapsedRealtime() - start;
        start += ms[2];

        // Holes used by the resistor or a wire cannot be LED or button legs.
        Set<String> taken = new HashSet<>(jumperEnds);

        for (JumperWireDetector.Jumper j : wires) {
            taken.add(j.holeA);
            taken.add(j.holeB);
        }

        if (known != null) {
            taken.add(known.terminalA);
            taken.add(known.terminalB);
        }

        PartBodyDetector.Result partsResult = parts.detect(frame, lattice, taken);
        OledScreenDetector.Result oledResult =
                hasOled ? oled.detect(frame, lattice, boardOutline) : null;
        float[] outline = boardOutline;
        LedGlowDetector.Glow glow =
                parts.ledExpected() && outline != null ? LedGlowDetector.glow(frame, outline) :
                        null;

        lastParts = partsResult;

        if (oledResult != null && oledResult.glassBox != null) oledBox = oledResult.glassBox;

        ms[3] = SystemClock.elapsedRealtime() - start;
        return new Reading(resistorResult, powerResult, wires, partsResult, oledResult, glow, ms);
    }

    /** Part bodies that would read as wires (buttons, the OLED), in lattice units. */
    private List<double[]> partAreas(BreadboardLattice lattice, boolean hasOled) {
        List<double[]> areas = new ArrayList<>();

        if (lattice == null)
            return areas;   // the wire detector skips frames without a grid

        // Remembered buttons, not just this frame's: a button missed for a frame still has a body.
        List<FootprintSelector.Button> buttons = new ArrayList<>(buttonMemory.all());
        PartBodyDetector.Result seen = lastParts;   // not yet remembered, already a body

        if (seen != null) buttons.addAll(seen.buttons);

        for (FootprintSelector.Button b : buttons) {
            double minC = 1e9, maxC = -1e9, minR = 1e9, maxR = -1e9;

            for (String[] side : new String[][]{b.sideA, b.sideB}) {
                for (String hole : side) {
                    float[] f = lattice.framePoint(hole);
                    double[] p = lattice.latticePoint(f[0], f[1]);

                    minC = Math.min(minC, p[0]);
                    maxC = Math.max(maxC, p[0]);
                    minR = Math.min(minR, p[1]);
                    maxR = Math.max(maxR, p[1]);
                }
            }

            // A 12 mm button's tall cap leans out up to 4 pitches; a small one is 2.5 wide.
            double half = maxR - minR >= 4.5 ? 4.0 : 1.4;
            double c = (minC + maxC) / 2, r = (minR + maxR) / 2;
            double hc = Math.max(half, (maxC - minC) / 2 + .3);
            double hr = Math.max(half, (maxR - minR) / 2 + .3);
            areas.add(new double[]{c - hc, r - hr, c + hc, r - hr, c + hc, r + hr, c - hc, r + hr});
        }

        double[] glass = oledBox;

        if (hasOled && glass != null) {
            // The module's blue board and pin header reach past the glass.
            double m = 1.5;
            areas.add(new double[]{glass[0] - m, glass[1] - m, glass[2] + m, glass[1] - m,
                    glass[2] + m, glass[3] + m, glass[0] - m, glass[3] + m});
        }

        return areas;
    }
}
