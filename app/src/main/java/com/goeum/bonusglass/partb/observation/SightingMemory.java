package com.goeum.bonusglass.partb.observation;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Remembers parts between sightings, so a hand over the board does not empty the checklist.
 * A part is forgotten only after it stays unseen for many frames in which the board could be
 * examined; frames without a fitted hole grid say nothing about it. Pure Java for unit tests.
 */
public final class SightingMemory<T> {
    public interface SamePart<T> {
        boolean same(T remembered, T seen);
    }

    private static final class Entry<T> {
        T value;
        int misses;
        Entry(T value) { this.value = value; }
    }

    private final int missesToForget;
    private final SamePart<T> samePart;
    private final List<Entry<T>> entries = new ArrayList<>();

    /** For a part that exists once on the board: a new sighting replaces the old one. */
    public SightingMemory(int missesToForget) {
        this(missesToForget, (remembered, seen) -> true);
    }

    public SightingMemory(int missesToForget, SamePart<T> samePart) {
        this.missesToForget = missesToForget;
        this.samePart = samePart;
    }

    /** @return the remembered part, or null */
    public synchronized T update(T seen, boolean boardVisible) {
        List<T> sightings = new ArrayList<>();
        if (seen != null) sightings.add(seen);
        update(sightings, boardVisible);
        return current();
    }

    /** @return every remembered part, in the order they were first seen */
    public synchronized List<T> update(List<T> seen, boolean boardVisible) {
        List<Entry<T>> matched = new ArrayList<>();
        for (T sighting : seen) {
            Entry<T> entry = null;
            for (Iterator<Entry<T>> it = entries.iterator(); it.hasNext(); ) {
                Entry<T> candidate = it.next();
                if (matched.contains(candidate) || !samePart.same(candidate.value, sighting)) continue;
                if (entry == null) entry = candidate;
                else it.remove();   // two memories turned out to be one part
            }
            if (entry == null) {
                entry = new Entry<>(sighting);
                entries.add(entry);
            }
            entry.value = sighting;
            entry.misses = 0;
            matched.add(entry);
        }
        if (boardVisible) {
            for (Iterator<Entry<T>> it = entries.iterator(); it.hasNext(); ) {
                Entry<T> entry = it.next();
                if (!matched.contains(entry) && ++entry.misses >= missesToForget) it.remove();
            }
        }
        return all();
    }

    public synchronized T current() {
        return entries.isEmpty() ? null : entries.get(0).value;
    }

    public synchronized List<T> all() {
        List<T> values = new ArrayList<>();
        for (Entry<T> entry : entries) values.add(entry.value);
        return values;
    }

    public synchronized void reset() {
        entries.clear();
    }

    /** True when two hole names are at most one row and one column apart, e.g. E3 and D4. */
    public static boolean holesAdjacent(String a, String b) {
        if (a.equals(b)) return true;
        if (!isTerminalHole(a) || !isTerminalHole(b)) return false;
        return Math.abs(a.charAt(0) - b.charAt(0)) <= 1
                && Math.abs(Integer.parseInt(a.substring(1)) - Integer.parseInt(b.substring(1))) <= 1;
    }

    private static boolean isTerminalHole(String hole) {
        return hole.matches("[A-J][0-9]+");
    }
}
