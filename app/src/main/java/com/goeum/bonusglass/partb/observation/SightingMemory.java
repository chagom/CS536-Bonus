package com.goeum.bonusglass.partb.observation;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Keeps parts through a covering hand: forgotten only after many unseen frames with a fitted grid.
 */
public final class SightingMemory<T> {
    public interface SamePart<T> {
        boolean same(T remembered, T seen);
    }

    private static final int RECENT = 15;

    private static final class Entry<T> {
        T value;
        int misses;
        final ArrayDeque<T> recent = new ArrayDeque<>();

        Entry(T value) {
            this.value = value;
        }
    }

    private final int missesToForget;
    private final SamePart<T> samePart;
    private Function<T, String> key;
    private final List<Entry<T>> entries = new ArrayList<>();

    /**
     * For a part that exists once on the board: a new sighting replaces the old one.
     */
    public SightingMemory(int missesToForget) {
        this(missesToForget, (remembered, seen) -> true);
    }

    public SightingMemory(int missesToForget, SamePart<T> samePart) {
        this.missesToForget = missesToForget;
        this.samePart = samePart;
    }

    /**
     * Reports each part's most common reading over its last sightings, not the latest one: the
     * grid sometimes lands a column off for a frame, moving every part with it.
     */
    public SightingMemory<T> byMostCommon(Function<T, String> key) {
        this.key = key;
        return this;
    }

    private T mostCommon(ArrayDeque<T> recent) {
        Map<String, Integer> counts = new HashMap<>();
        T best = null;
        int bestCount = 0;
        for (T t : recent) {   // oldest first, so a tie goes to the newer reading
            int c = counts.merge(key.apply(t), 1, Integer::sum);
            if (c >= bestCount) {
                bestCount = c;
                best = t;
            }
        }
        return best;
    }

    /**
     * @return the remembered part, or null
     */
    public synchronized T update(T seen, boolean boardVisible) {
        List<T> sightings = new ArrayList<>();
        if (seen != null) sightings.add(seen);
        update(sightings, boardVisible);
        return current();
    }

    /**
     * @return every remembered part, in the order they were first seen
     */
    public synchronized List<T> update(List<T> seen, boolean boardVisible) {
        List<Entry<T>> matched = new ArrayList<>();
        for (T sighting : seen) {
            Entry<T> entry = null;
            for (Iterator<Entry<T>> it = entries.iterator(); it.hasNext(); ) {
                Entry<T> candidate = it.next();
                if (matched.contains(candidate) || !samePart.same(candidate.value, sighting))
                    continue;
                if (entry == null) entry = candidate;
                else it.remove();   // two memories turned out to be one part
            }
            if (entry == null) {
                entry = new Entry<>(sighting);
                entries.add(entry);
            }
            entry.misses = 0;
            if (key == null) {
                entry.value = sighting;
            } else {
                entry.recent.addLast(sighting);
                if (entry.recent.size() > RECENT) entry.recent.removeFirst();
                entry.value = mostCommon(entry.recent);
            }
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

    /**
     * True when two hole names are at most one row and one column apart, e.g. E3 and D4.
     */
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
