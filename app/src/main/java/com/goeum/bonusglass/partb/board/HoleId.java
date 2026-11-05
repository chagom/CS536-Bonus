package com.goeum.bonusglass.partb.board;

import java.util.Objects;

public final class HoleId implements Comparable<HoleId> {
    public final String value;

    public HoleId(String value) {
        if (value == null || value.trim().isEmpty()) {
            throw new IllegalArgumentException("hole id must not be blank");
        }
        this.value = value.trim().toUpperCase(java.util.Locale.US);
    }

    public static HoleId of(String value) { return new HoleId(value); }

    @Override public boolean equals(Object other) {
        return other instanceof HoleId && value.equals(((HoleId) other).value);
    }

    @Override public int hashCode() { return Objects.hash(value); }
    @Override public int compareTo(HoleId other) { return value.compareTo(other.value); }
    @Override public String toString() { return value; }
}
