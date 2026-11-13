package com.goeum.bonusglass.partb;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** The short list of what has been detected, for a corner of the phone and glasses screens. */
public final class DetectedPartsList {
    public static final int MAX_LINES = 7;

    private DetectedPartsList() { }

    /**
     * Parts come first because they are few; the newest wires fill what is left.
     * @return one line per entry joined by newlines, empty when nothing has been detected
     */
    public static String text(List<String> parts, List<String> wires) {
        List<String> lines = new ArrayList<>(parts);
        int room = Math.max(0, MAX_LINES - lines.size());
        if (wires.size() <= room) {
            lines.addAll(wires);
        } else if (room > 0) {
            int shown = room - 1;
            lines.addAll(wires.subList(wires.size() - shown, wires.size()));
            lines.add("+" + (wires.size() - shown) + " more wires");
        }
        return String.join("\n", lines);
    }

    /**
     * The two rails on a side are one pitch apart, so one raised wire can be read on both.
     * Entries that differ only in which of those rails they end in count as one wire.
     */
    public static List<String> withoutRailTwins(List<String> wires) {
        Set<String> seen = new HashSet<>();
        List<String> kept = new ArrayList<>();
        for (String wire : wires) {
            if (seen.add(wire.replaceAll("R([AJ])[12]:", "R$1:"))) kept.add(wire);
        }
        return kept;
    }

    /**
     * For the glasses: a wire count, because hole names are often one off and a learner has
     * no way to tell which ones to trust.
     */
    public static String glassesText(List<String> parts, int wireCount) {
        List<String> lines = new ArrayList<>(parts);
        if (wireCount > 0) lines.add("Wires: " + wireCount);
        return String.join("\n", lines);
    }
}
