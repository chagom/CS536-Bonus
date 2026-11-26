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
    private static final int TILE_W = 1280, TILE_H = 960;

    /** The tile where a fresh tracker finds the board most surely (a fitted grid first), or null. */
    private static int[] lastTile;

    private static Bitmap bestTile(Bitmap still) {
        Bitmap best = null;
        lastTile = null;
        float bestScore = 0;
        for (int y = 0; y + TILE_H <= still.getHeight(); y += TILE_H / 2) {
            for (int x = 0; x + TILE_W <= still.getWidth(); x += TILE_W / 2) {
                Bitmap tile = Bitmap.createBitmap(still, x, y, TILE_W, TILE_H);
                BoardTrackingResult r = new PlanarBreadboardTracker(new BoardRegion(.18f, .24f, .58f, .58f)).analyze(tile);
                // Keyboards and screens look like boards too; only a tile whose holes fit the
                // breadboard's rows and columns counts as the board.
                boolean grid = r.hasReliablePose() && r.holeCenters != null && BreadboardLattice.fit(
                        r.holeCenters, r.boardCorners, BOARD_COLUMNS, 90, false) != null;
                float score = r.hasReliablePose() ? r.confidence + (grid ? 10 : 0) : 0;
                if (score > bestScore) {
                    if (best != null) best.recycle();
                    best = tile;
                    bestScore = score;
                    lastTile = new int[]{x, y};
                } else {
                    tile.recycle();
                }
            }
        }
        return best;
    }

    @Test
    public void run() throws Exception {
        org.junit.Assert.assertTrue("OpenCV did not load", org.opencv.android.OpenCVLoader.initLocal());
        Bundle args = InstrumentationRegistry.getArguments();
        String name = args.getString("recording");
        boolean turned = "true".equals(args.getString("turned"));
        // Stills: look for the board in native-resolution 1280 x 960 tiles (the tracker shrinks
        // anything wider to 1280 px), then analyze the best tile.
        boolean tiles = "true".equals(args.getString("tiles"));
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
                if (tiles && frame.getWidth() > TILE_W) {
                    Bitmap best = bestTile(frame);
                    frame.recycle();
                    if (best == null) {
                        writer.write(new JSONObject().put("frame", row.getString("frame")).put("step", row.getInt("step"))
                                .put("state", "LOST").put("confidence", 0).put("grid", false)
                                .put("ms", (System.nanoTime() - started) / 1_000_000).toString() + "\n");
                        continue;
                    }
                    frame = best;
                    tracker = new PlanarBreadboardTracker(new BoardRegion(.18f, .24f, .58f, .58f));
                    previous = null;
                }
                BoardTrackingResult result = tracker.analyze(frame);
                JSONObject o = new JSONObject();
                o.put("frame", row.getString("frame"));
                o.put("step", row.getInt("step"));
                o.put("state", result.state.name());
                if (tiles && lastTile != null) o.put("tile", new JSONArray().put(lastTile[0]).put(lastTile[1]));
                o.put("confidence", result.confidence);
                if (!result.hasReliablePose()) o.put("trackerDetail", result.detail);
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
