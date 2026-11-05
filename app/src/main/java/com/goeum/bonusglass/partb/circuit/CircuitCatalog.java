package com.goeum.bonusglass.partb.circuit;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.LinkedHashSet;
import java.util.Set;

/** Single source of truth for circuits shown by the phone setup flow. */
public final class CircuitCatalog {
    private static final TerminalRef SOURCE_5V = TerminalRef.of("source", "5v");
    private static final TerminalRef SOURCE_GND = TerminalRef.of("source", "gnd");
    private static final TerminalRef RESISTOR_A = TerminalRef.of("resistor", "a");
    private static final TerminalRef RESISTOR_B = TerminalRef.of("resistor", "b");
    private static final TerminalRef LED_ANODE = TerminalRef.of("led", "anode");
    private static final TerminalRef LED_CATHODE = TerminalRef.of("led", "cathode");

    private static final ReferenceNet POWER = net("power", "Power",
            SOURCE_5V, RESISTOR_A);
    private static final ReferenceNet LED_DRIVE = net("led_drive", "Resistor to LED",
            RESISTOR_B, LED_ANODE);
    private static final ReferenceNet GROUND = net("ground", "Ground",
            LED_CATHODE, SOURCE_GND);

    private static final CircuitDefinition LED_MVP = new CircuitDefinition(
            "led-basic-mvp",
            "Basic LED Circuit",
            "A small circuit connecting power, a resistor, an LED, and ground. Assemble it in any order.",
            "Beginner · Initial MVP",
            "5–10 min",
            Arrays.asList("Small breadboard", "1 LED", "1 resistor",
                    "22 AWG solid-core wire", "Power supply or Arduino"),
            Arrays.asList(
                    new ComponentDefinition("source", "POWER_SOURCE", "Power source",
                            Arrays.asList(
                                    new TerminalDefinition("5v", "5V", TerminalDefinition.Polarity.POSITIVE),
                                    new TerminalDefinition("gnd", "GND", TerminalDefinition.Polarity.NEGATIVE))),
                    new ComponentDefinition("resistor", "RESISTOR", "Current-limiting resistor",
                            Arrays.asList(
                                    new TerminalDefinition("a", "Terminal A", TerminalDefinition.Polarity.NONE),
                                    new TerminalDefinition("b", "Terminal B", TerminalDefinition.Polarity.NONE))),
                    new ComponentDefinition("led", "LED", "LED",
                            Arrays.asList(
                                    new TerminalDefinition("anode", "Anode", TerminalDefinition.Polarity.POSITIVE),
                                    new TerminalDefinition("cathode", "Cathode", TerminalDefinition.Polarity.NEGATIVE)))),
            Arrays.asList(POWER, LED_DRIVE, GROUND),
            Arrays.asList(required(POWER), required(LED_DRIVE), required(GROUND)));

    // Push button between the supply and the resistor: 5V -> button -> resistor -> LED -> GND.
    private static final TerminalRef BUTTON_A = TerminalRef.of("button", "a");
    private static final TerminalRef BUTTON_B = TerminalRef.of("button", "b");
    private static final ReferenceNet BUTTON_POWER = net("power", "Power to button",
            SOURCE_5V, BUTTON_A);
    private static final ReferenceNet BUTTON_RESISTOR = net("button_resistor", "Button to resistor",
            BUTTON_B, RESISTOR_A);

    private static final CircuitDefinition LED_BUTTON = new CircuitDefinition(
            "led-button",
            "LED with Push Button",
            "Press the button to light the LED: power, a push button, a resistor, an LED, and ground. Assemble it in any order.",
            "Beginner",
            "10–15 min",
            Arrays.asList("Small breadboard", "1 red LED", "1 resistor", "1 push button (4 legs)",
                    "22 AWG solid-core wire", "Red and black supply wires"),
            Arrays.asList(
                    new ComponentDefinition("source", "POWER_SOURCE", "Power source",
                            Arrays.asList(
                                    new TerminalDefinition("5v", "5V", TerminalDefinition.Polarity.POSITIVE),
                                    new TerminalDefinition("gnd", "GND", TerminalDefinition.Polarity.NEGATIVE))),
                    new ComponentDefinition("button", "PUSH_BUTTON", "Push button",
                            Arrays.asList(
                                    new TerminalDefinition("a", "Side A legs", TerminalDefinition.Polarity.NONE),
                                    new TerminalDefinition("b", "Side B legs", TerminalDefinition.Polarity.NONE))),
                    new ComponentDefinition("resistor", "RESISTOR", "Current-limiting resistor",
                            Arrays.asList(
                                    new TerminalDefinition("a", "Terminal A", TerminalDefinition.Polarity.NONE),
                                    new TerminalDefinition("b", "Terminal B", TerminalDefinition.Polarity.NONE))),
                    new ComponentDefinition("led", "LED", "Red LED",
                            Arrays.asList(
                                    new TerminalDefinition("anode", "Anode (long leg)", TerminalDefinition.Polarity.POSITIVE),
                                    new TerminalDefinition("cathode", "Cathode (short leg)", TerminalDefinition.Polarity.NEGATIVE)))),
            Arrays.asList(BUTTON_POWER, BUTTON_RESISTOR, LED_DRIVE, GROUND),
            Arrays.asList(required(BUTTON_POWER), required(BUTTON_RESISTOR), required(LED_DRIVE),
                    required(GROUND)));

    private static final List<CircuitDefinition> CIRCUITS =
            Collections.unmodifiableList(Arrays.asList(LED_BUTTON, LED_MVP));

    private CircuitCatalog() {}

    private static ReferenceNet net(String id, String label, TerminalRef... terminals) {
        return new ReferenceNet(id, label,
                new LinkedHashSet<>(Arrays.asList(terminals)));
    }

    private static ElectricalConstraint required(ReferenceNet net) {
        return new ElectricalConstraint("required_" + net.id,
                net.label + " connection", ElectricalConstraint.Type.REQUIRED_SAME_NET,
                net.terminals);
    }

    public static List<CircuitDefinition> all() {
        return CIRCUITS;
    }

    public static CircuitDefinition find(String id) {
        for (CircuitDefinition circuit : CIRCUITS) {
            if (circuit.id.equals(id)) return circuit;
        }
        return null;
    }
}
