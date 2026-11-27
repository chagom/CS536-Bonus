package com.goeum.bonusglass.partb.scaffolding;

import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * The target circuit and how to build it: one connection at a time, or alone from the schematic.
 * Holes are never named. Pictures come from tools/draw_circuit_diagrams.py.
 */
public final class BuildGuide {
    public interface Voice {
        /** Says a line on the phone and shows the short version on the glasses. */
        void say(String spoken, String glasses);
    }

    public static final class Step {
        final String text, glasses;

        Step(String text, String glasses) {
            this.text = text;
            this.glasses = glasses;
        }
    }

    private static Step step(String text, String glasses) {
        return new Step(text, glasses);
    }

    // One connection per step, highlighted on the schematic; the learner picks the holes.
    private static final List<Step> RUNNER = Arrays.asList(
            step("First, pop the OLED and both buttons onto the breadboard. Anywhere's fine, just "
                    + "keep each button across the middle gap.",
                    "Place OLED and 2 buttons"),
            step("Now run a wire from the Arduino's 5V to the OLED's VDD pin. Holes A–E in a "
                    + "column are all joined, so any hole in that pin's column works.",
                    "5V to OLED VDD"),
            step("Next, Arduino GND to the OLED's GND. If you go through the − rail, the buttons "
                    + "can share it later.",
                    "GND to OLED GND"),
            step("Now SDA on the Arduino to SDA on the OLED.", "SDA to OLED SDA"),
            step("Then SCL on the Arduino to SCK on the OLED. Don't worry, SCK is just the OLED's "
                    + "name for SCL.",
                    "SCL to OLED SCK"),
            step("Buttons now! Arduino pin 2 goes to one side of the jump button.",
                    "Pin 2 to jump button"),
            step("And the jump button's other side goes to GND.", "Jump button to GND"),
            step("Same idea for the duck button: pin 12 to one side.", "Pin 12 to duck button"),
            step("And its other side to GND.", "Duck button to GND"),
            step("That's everything! Plug in the USB cable and the game should pop up on the OLED.",
                    "Plug in USB"));

    private static final List<Step> LED = Arrays.asList(
            step("First, put the button, the resistor and the LED on the breadboard. Anywhere's "
                    + "fine, just keep the button across the middle gap. Heads up: the LED's long "
                    + "leg is +.",
                    "Place button, resistor, LED"),
            step("Now connect +5 V to one side of the button. Holes A–E in a column are all "
                    + "joined, so any hole in a leg's column works.",
                    "+5V to button"),
            step("Then the button's other side goes to the resistor.", "Button to resistor"),
            step("Next, the resistor to the LED's long leg (+).", "Resistor to LED +"),
            step("Last one: the LED's short leg to GND.", "LED short leg to GND"),
            step("All done! Press the button and the LED should light up.", "Press the button"));

    private static final String QUESTION =
            "Want me to walk you through it, or wanna try it from the diagram first?";

    private final View panel;
    private final TextView title, text;
    private final ImageView image;
    private final Button left, right;

    private final Voice voice;
    private final List<Step> steps;
    private final String pictures, schematic;

    private int index = -1;          // -1: choosing, steps.size(): building alone
    private String mode = "choosing";
    private boolean offered;

    /** @return null when there is no guide for this circuit; the panel stays hidden. */
    public static BuildGuide create(String circuitId, View panel, TextView title, ImageView image,
                                    TextView text, Button left, Button right, Voice voice) {
        if ("arduino-dino-game".equals(circuitId)) {
            return new BuildGuide(RUNNER, "guide_runner_", "circuit_runner", panel, title, image,
                    text, left, right, voice);
        }

        if ("led-button".equals(circuitId)) {
            return new BuildGuide(LED, "guide_led_", "circuit_led_button", panel, title, image,
                    text, left, right, voice);
        }

        panel.setVisibility(View.GONE);
        return null;
    }

    private BuildGuide(List<Step> steps, String pictures, String schematic, View panel,
                       TextView title,
                       ImageView image, TextView text, Button left, Button right, Voice voice) {
        this.steps = Collections.unmodifiableList(steps);
        this.pictures = pictures;
        this.schematic = schematic;

        this.panel = panel;
        this.title = title;
        this.image = image;
        this.text = text;
        this.left = left;
        this.right = right;
        this.voice = voice;

        panel.setVisibility(View.VISIBLE);
        left.setOnClickListener(v -> onLeft());
        right.setOnClickListener(v -> onRight());
    }

    /** Shows the schematic and asks how the learner wants to build. */
    public void ask() {
        index = -1;
        mode = "choosing";
        show("Your circuit", schematic, QUESTION, "Guide me", "I'll try");
        voice.say(QUESTION, "Guide me, or try alone?");
    }

    /** "guided", "alone" or "choosing", for the dashboard and logs. */
    public String mode() {
        return mode;
    }

    /** Offers the guided build again, e.g. when hints have run out while building alone. */
    public void offerGuide() {
        if (!"alone".equals(mode) || offered) return;

        offered = true;
        voice.say("Want me to walk you through it step by step instead?", "Guide part by part?");
    }

    private void onLeft() {
        if (index < 0 || index >= steps.size()) {   // "Guide me" / "Guide me instead"
            mode = "guided";
            showStep(0);
        } else if (index > 0) {                      // Back
            showStep(index - 1);
        }
    }

    private void onRight() {
        if (index < 0) {                             // "I'll try"
            buildAlone();
        } else if (index < steps.size() - 1) {       // Next
            showStep(index + 1);
        } else {                                     // Done
            buildAlone();
        }
    }

    private void buildAlone() {
        boolean finishedGuide = "guided".equals(mode) && index == steps.size() - 1;
        index = steps.size();

        if (!finishedGuide) mode = "alone";

        show("Circuit diagram", schematic,
                finishedGuide ?
                        "That's the whole guide! I'll leave the diagram here so you can check."
                        :
                        "Go for it! If you get stuck, just ask me, or wait a bit and I'll drop a "
                        + "hint.",
                finishedGuide ? "Steps again" : "Guide me instead", null);

        if (!finishedGuide)
            voice.say("Okay, go for it! I'm right here if you get stuck.",
                    "Build from the diagram");
    }

    private void showStep(int i) {
        index = i;
        Step step = steps.get(i);
        boolean last = i == steps.size() - 1;

        show("Step " + (i + 1) + " / " + steps.size(),
                String.format(Locale.US, "%s%02d", pictures, i + 1),
                step.text, i > 0 ? "Back" : null, last ? "Done" : "Next");
        voice.say(spoken(step.text), "Step " + (i + 1) + ": " + step.glasses);
    }

    private void show(String heading, String picture, String body, String leftLabel,
                      String rightLabel) {
        title.setText(heading);
        int id = panel.getResources().getIdentifier(picture, "drawable",
                panel.getContext().getPackageName());
        image.setImageResource(id);
        text.setText(body);
        left.setVisibility(leftLabel == null ? View.INVISIBLE : View.VISIBLE);

        if (leftLabel != null) left.setText(leftLabel);

        right.setVisibility(rightLabel == null ? View.GONE : View.VISIBLE);

        if (rightLabel != null) right.setText(rightLabel);
    }

    /** Signs read aloud: "−" -> "minus", "A–E" -> "A to E". */
    static String spoken(String text) {
        return text.replace("−", "minus").replace("–", " to ").replace("+5 V", "plus 5 volts")
                .replace("(+)", "(plus)").replace(" is +.", " is plus.");
    }
}
