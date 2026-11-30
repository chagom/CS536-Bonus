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
import com.goeum.bonusglass.partb.vision.FrameAnalyzer;
import com.goeum.bonusglass.partb.vision.JumperWireDetector;
import com.goeum.bonusglass.partb.vision.PartBodyDetector;
import com.goeum.bonusglass.partb.vision.PlanarBreadboardTracker;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.util.List;
import java.util.ArrayList;

import org.junit.Assert;
import org.opencv.android.OpenCVLoader;

/** Runs FrameAnalyzer on recorded frames; one JSON line per frame. */
@RunWith(AndroidJUnit4.class)
public class RecognitionBenchmark {
    private static final int BOARD_COLUMNS = FrameAnalyzer.BOARD_COLUMNS;
    private static final int TILE_W = 1280, TILE_H = 960;

    /** The tile where a fresh tracker finds the board best, or null. */
    private static int[] lastTile;

    private static Bitmap bestTile(Bitmap still) {
        Bitmap best = null;
        lastTile = null;
        float bestScore = 0;

        for (int y = 0; y + TILE_H <= still.getHeight(); y += TILE_H / 2) {
            for (int x = 0; x + TILE_W <= still.getWidth(); x += TILE_W / 2) {
                Bitmap tile = Bitmap.createBitmap(still, x, y, TILE_W, TILE_H);
                BoardTrackingResult r = new PlanarBreadboardTracker(
                        new BoardRegion(.18f, .24f, .58f, .58f)).analyze(tile);

                // Only a tile whose holes fit the breadboard's grid counts as the board.
                boolean grid =
                        r.hasReliablePose() && r.holeCenters != null && BreadboardLattice.fit(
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
        Assert.assertTrue("OpenCV did not load",
                OpenCVLoader.initLocal());

        Bundle args = InstrumentationRegistry.getArguments();
        String name = args.getString("recording");
        boolean turned = "true".equals(args.getString("turned"));

        // Stills: find the board in 1280 x 960 tiles, then analyze the best one.
        boolean tiles = "true".equals(args.getString("tiles"));

        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        File dir = new File(context.getFilesDir(), "bench/" + name);

        FrameAnalyzer analyzer = new FrameAnalyzer(30);
        BreadboardLattice previous = null;
        List<JumperWireDetector.Jumper> lastJumpers = new ArrayList<>();
        String lastRecording = null;

        File out = new File(dir, turned ? "results-turned.jsonl" : "results.jsonl");

        try (BufferedReader manifest = new BufferedReader(
                new FileReader(new File(dir, "manifest.jsonl")));
             FileWriter writer = new FileWriter(out)) {
            String line;

            while ((line = manifest.readLine()) != null) {
                JSONObject row = new JSONObject(line);
                boolean led = "led".equals(row.getString("circuit"));

                if (!row.getString("recording").equals(lastRecording)) {
                    analyzer.parts.setLedExpected(led);
                    lastRecording = row.getString("recording");
                }

                Bitmap frame = BitmapFactory.decodeFile(
                        new File(dir, row.getString("frame")).getPath());

                if (frame == null) continue;

                long started = System.nanoTime();

                if (tiles && frame.getWidth() > TILE_W) {
                    Bitmap best = bestTile(frame);
                    frame.recycle();

                    if (best == null) {
                        writer.write(
                                new JSONObject().put("frame", row.getString("frame")).put("step",
                                                row.getInt("step"))
                                        .put("state", "LOST").put("confidence", 0).put("grid",
                                                false)
                                        .put("ms", (System.nanoTime() - started) /
                                                1_000_000).toString() + "\n");
                        continue;
                    }

                    frame = best;
                    analyzer = new FrameAnalyzer(30);   // stills are unrelated frames
                    analyzer.parts.setLedExpected(led);
                    previous = null;
                }

                BoardTrackingResult result = analyzer.tracker.analyze(frame);
                JSONObject o = new JSONObject();

                o.put("frame", row.getString("frame"));
                o.put("step", row.getInt("step"));
                o.put("state", result.state.name());

                if (tiles && lastTile != null)
                    o.put("tile", new JSONArray().put(lastTile[0]).put(lastTile[1]));

                o.put("confidence", result.confidence);

                if (!result.hasReliablePose()) o.put("trackerDetail", result.detail);

                float[] outline = result.outlineOrBoard();

                if (outline != null) {
                    JSONArray box = new JSONArray();

                    for (float v : outline) box.put(Math.round(v * 1000) / 1000.0);

                    o.put("outline", box);
                }

                BreadboardLattice lattice = analyzer.fitGrid(result, row.getInt("rotation"), turned,
                        previous);
                o.put("grid", lattice != null);

                if (lattice != null) o.put("fit", BreadboardLattice.lastFitDetail);

                if (lattice == null && result.hasReliablePose())
                    o.put("gridFailure", BreadboardLattice.lastFailure);

                previous = lattice;

                if (result.hasReliablePose()) {
                    // -e dump <frame>: saves the wire detector's view and mask for that frame.
                    if (row.getString("frame").equals(args.getString("dump")))
                        analyzer.jumpers.dumpNextDetection(dir);

                    FrameAnalyzer.Reading reading = analyzer.read(frame, lattice, lastJumpers, led,
                            !led);
                    lastJumpers = reading.jumpers;

                    // The windows are hands-away holds, where the app remembers what it sees.
                    analyzer.buttonMemory.update(reading.parts.buttons, lattice != null);

                    if (reading.resistor.detected) {
                        o.put("resistor", new JSONArray().put(reading.resistor.terminalA).put(
                                reading.resistor.terminalB));
                    }

                    if (reading.power.positive != null)
                        o.put("redLead", reading.power.positive.railHole);

                    if (reading.power.ground != null)
                        o.put("blackLead", reading.power.ground.railHole);

                    JSONArray wires = new JSONArray();

                    for (JumperWireDetector.Jumper j : reading.jumpers)
                        wires.put(new JSONArray().put(j.color).put(j.holeA).put(j.holeB));

                    o.put("wires", wires);
                    o.put("wireDetail", analyzer.jumpers.lastDetail());

                    JSONArray mask = new JSONArray();

                    for (double[] m : analyzer.lastMask()) {
                        mask.put(new JSONArray().put(Math.round(m[0] * 10) / 10.0).put(
                                        Math.round(m[1] * 10) / 10.0)
                                .put(Math.round(m[4] * 10) / 10.0).put(
                                        Math.round(m[5] * 10) / 10.0));
                    }

                    o.put("mask", mask);
                    PartBodyDetector.Result parts = reading.parts;

                    if (parts.led != null)
                        o.put("led", new JSONArray().put(parts.led.holeA).put(parts.led.holeB));

                    JSONArray buttons = new JSONArray();

                    for (FootprintSelector.Button b : parts.buttons) {
                        buttons.put(new JSONArray().put(new JSONArray(b.sideA)).put(
                                new JSONArray(b.sideB)));
                    }

                    o.put("buttons", buttons);

                    if (reading.ledGlow != null)
                        o.put("ledGlow", new JSONArray().put(Math.round(reading.ledGlow.pixels))
                                .put(Math.round(reading.ledGlow.squarePitches * 100) / 100.0)).put(
                                "ledLit", reading.ledGlow.lit());

                    if (reading.oled != null)
                        o.put("oled", reading.oled.state.name()).put("oledDetail",
                                reading.oled.detail);
                }

                o.put("ms", (System.nanoTime() - started) / 1_000_000);
                writer.write(o.toString());
                writer.write('\n');
                frame.recycle();
            }
        }
    }
}
