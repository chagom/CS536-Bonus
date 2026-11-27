package com.goeum.bonusglass.agent;

import java.util.List;

/** Detection results worded for the model. LED and button leg holes are unreliable, so left out. */
public final class PartsReport {
    private PartsReport() {}

    /**
     * @param jumpers "color holeA-holeB" per wire
     * @param resistorHoles the two lead holes, or null
     * @param supply the supply summary, or null
     */
    public static String describe(List<String> jumpers, String[] resistorHoles, boolean ledSeen,
                                  boolean buttonSeen, String supply) {
        return describe(jumpers, resistorHoles, ledSeen, buttonSeen, supply, "");
    }

    /** @param extra further "part: state" items for circuits with other parts, or empty */
    public static String describe(List<String> jumpers, String[] resistorHoles, boolean ledSeen,
                                  boolean buttonSeen, String supply, String extra) {
        StringBuilder text = new StringBuilder();
        text.append("jumper wires: ");

        if (jumpers.isEmpty()) {
            text.append("none detected");
        } else {
            text.append(String.join(", ", jumpers)).append(" (end holes may be one hole off)");
        }

        text.append("; resistor: ");
        text.append(resistorHoles == null ? "not detected, it may still be there"
                : "body seen, leads approximately " + resistorHoles[0] + " and " + resistorHoles[1]
                + " (may be one or two holes off)");

        text.append("; LED: ");
        text.append(ledSeen ? "red body seen, leg holes unknown" :
                "not detected, it may still be there");

        text.append("; push button: ");
        text.append(buttonSeen ? "body seen, leg holes unknown" :
                "not detected, it may still be there");

        text.append("; supply wires: ").append(supply == null ? "not checked" : supply);

        if (extra != null && !extra.isEmpty()) text.append("; ").append(extra);

        return text.toString();
    }
}
