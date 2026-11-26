package com.goeum.bonusglass;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Bundle;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.goeum.bonusglass.partb.board.BreadboardLattice;
import com.goeum.bonusglass.partb.board.FootprintSelector;
import com.goeum.bonusglass.partb.model.BoardTrackingResult;
import com.goeum.bonusglass.partb.model.BoardTrackingResult.BoardRegion;
import com.goeum.bonusglass.partb.model.ResistorDetectionResult;
import com.goeum.bonusglass.partb.vision.JumperWireDetector;
import com.goeum.bonusglass.partb.vision.OledScreenDetector;
import com.goeum.bonusglass.partb.vision.PartBodyDetector;
import com.goeum.bonusglass.partb.vision.PlanarBreadboardTracker;
import com.goeum.bonusglass.partb.vision.PowerLeadDetector;
import com.goeum.bonusglass.partb.vision.ResistorLeadDetector;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Runs the app's per-frame recognition chain (tracker, grid, resistor, power leads, wires, parts,
 * OLED) on frames pulled from recordings by tools/benchmark/make_frames.py, without the live
 * stream, and writes one JSON line per frame. Same order and inputs as MainActivity's analysis,
 * minus the sighting memories and the wire mask around remembered parts.
 *
 *   tools/benchmark/run.sh copies the frames into the app's files/bench/<name> (run-as), then runs:
 *   adb shell am instrument -w -e class com.goeum.bonusglass.RecognitionBenchmark
 *       -e recording <name> [-e turned true] com.goeum.bonusglass.test/androidx.test.runner.AndroidJUnitRunner
 * Output: files/bench/<name>/results[-turned].jsonl
 */
@RunWith(AndroidJUnit4.class)
public class RecognitionBenchmark {
    private static final int BOARD_COLUMNS = 30;

    @Test
    public void run() throws Exception {
        org.junit.Assert.assertTrue("OpenCV did not load", org.opencv.android.OpenCVLoader.initLocal());
        Bundle args = InstrumentationRegistry.getArguments();
        String name = args.getString("recording");
        boolean turned = "true".equals(args.getString("turned"));
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        File dir = new File(context.getFilesDir(), "bench/" + name);

        PlanarBreadboardTracker tracker = new PlanarBreadboardTracker(new BoardRegion(.18f, .24f, .58f, .58f));
        ResistorLeadDetector resistorDetector = new ResistorLeadDetector();
        PowerLeadDetector powerDetector = new PowerLeadDetector();
        JumperWireDetector jumperDetector = new JumperWireDetector();
        PartBodyDetector partDetector = new PartBodyDetector();
        OledScreenDetector oledDetector = new OledScreenDetector();
        BreadboardLattice previous = null;
        List<JumperWireDetector.Jumper> lastJumpers = new java.util.ArrayList<>();
        String lastRecording = null;

        File out = new File(dir, turned ? "results-turned.jsonl" : "results.jsonl");
        try (BufferedReader manifest = new BufferedReader(new FileReader(new File(dir, "manifest.jsonl")));
             FileWriter writer = new FileWriter(out)) {
            String line;
            while ((line = manifest.readLine()) != null) {
                JSONObject row = new JSONObject(line);
                boolean led = "led".equals(row.getString("circuit"));
                if (!row.getString("recording").equals(lastRecording)) {
                    partDetector.setLedExpected(led);
                    lastRecording = row.getString("recording");
                }
                Bitmap frame = BitmapFactory.decodeFile(new File(dir, row.getString("frame")).getPath());
                if (frame == null) continue;
                long started = System.nanoTime();
                BoardTrackingResult result = tracker.analyze(frame);
                JSONObject o = new JSONObject();
                o.put("frame", row.getString("frame"));
                o.put("step", row.getInt("step"));
                o.put("state", result.state.name());
                o.put("confidence", result.confidence);
                BreadboardLattice lattice = result.hasReliablePose() && result.holeCenters != null
                        ? BreadboardLattice.fit(result.holeCenters, result.boardCorners, BOARD_COLUMNS,
                        row.getInt("rotation"), turned, previous) : null;
                o.put("grid", lattice != null);
                if (lattice != null) o.put("fit", BreadboardLattice.lastFitDetail);
                if (lattice == null && result.hasReliablePose()) o.put("gridFailure", BreadboardLattice.lastFailure);
                previous = lattice;
                if (result.hasReliablePose()) {
                    Set<String> jumperEnds = new HashSet<>();
                    for (JumperWireDetector.Jumper j : lastJumpers) { jumperEnds.add(j.holeA); jumperEnds.add(j.holeB); }
                    ResistorDetectionResult resistor = led ? resistorDetector.detect(frame, lattice, jumperEnds)
                            : ResistorDetectionResult.none("no resistor");
                    if (resistor.detected) o.put("resistor", new JSONArray().put(resistor.terminalA).put(resistor.terminalB));
                    PowerLeadDetector.Result power = powerDetector.detect(frame, lattice);
                    if (power.positive != null) o.put("redLead", power.positive.railHole);
                    if (power.ground != null) o.put("blackLead", power.ground.railHole);
                    List<JumperWireDetector.Jumper> jumpers = jumperDetector.detect(frame, lattice,
                            resistor.detected ? resistor.imageEndpoints : null);
                    lastJumpers = jumpers;
                    JSONArray wires = new JSONArray();
                    Set<String> taken = new HashSet<>(jumperEnds);
                    for (JumperWireDetector.Jumper j : jumpers) {
                        wires.put(new JSONArray().put(j.color).put(j.holeA).put(j.holeB));
                        taken.add(j.holeA);
                        taken.add(j.holeB);
                    }
                    o.put("wires", wires);
                    if (resistor.detected) { taken.add(resistor.terminalA); taken.add(resistor.terminalB); }
                    PartBodyDetector.Result parts = partDetector.detect(frame, lattice, taken);
                    if (parts.led != null) o.put("led", new JSONArray().put(parts.led.holeA).put(parts.led.holeB));
                    JSONArray buttons = new JSONArray();
                    for (FootprintSelector.Button b : parts.buttons) {
                        buttons.put(new JSONArray().put(new JSONArray(b.sideA)).put(new JSONArray(b.sideB)));
                    }
                    o.put("buttons", buttons);
                    if (!led) o.put("oled", oledDetector.detect(frame, lattice).state.name());
                }
                o.put("ms", (System.nanoTime() - started) / 1_000_000);
                writer.write(o.toString());
                writer.write('\n');
                frame.recycle();
            }
        }
    }
}
