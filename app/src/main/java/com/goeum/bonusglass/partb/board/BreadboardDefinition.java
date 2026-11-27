package com.goeum.bonusglass.partb.board;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Locale;
import java.util.Set;

/** Maps physical holes to their factory-connected conductive groups. */
public final class BreadboardDefinition {
    public final String id;
    private final Map<HoleId, String> conductiveGroupByHole;

    private BreadboardDefinition(String id, Map<HoleId, String> groups) {
        this.id = id;
        conductiveGroupByHole = Collections.unmodifiableMap(new LinkedHashMap<>(groups));
    }

    public boolean contains(HoleId hole) {
        return conductiveGroupByHole.containsKey(hole);
    }

    public String conductiveGroupOf(HoleId hole) {
        return conductiveGroupByHole.get(hole);
    }

    public Set<HoleId> holes() {
        return conductiveGroupByHole.keySet();
    }

    public static Builder builder(String id) {
        return new Builder(id);
    }

    public static final class Builder {
        private final String id;
        private final Map<HoleId, String> groups = new LinkedHashMap<>();

        private Builder(String id) {
            if (id == null || id.trim().isEmpty())
                throw new IllegalArgumentException("board id required");

            this.id = id.trim();
        }

        public Builder addHole(String holeId, String conductiveGroupId) {
            HoleId hole = HoleId.of(holeId);

            if (conductiveGroupId == null || conductiveGroupId.trim().isEmpty()) {
                throw new IllegalArgumentException("conductive group required");
            }

            if (groups.put(hole, conductiveGroupId.trim()) != null) {
                throw new IllegalArgumentException("duplicate hole: " + hole);
            }

            return this;
        }

        public BreadboardDefinition build() {
            if (groups.isEmpty()) throw new IllegalStateException("board requires holes");

            return new BreadboardDefinition(id, groups);
        }
    }

    public static final class HoleId implements Comparable<HoleId> {
        public final String value;

        public HoleId(String value) {
            if (value == null || value.trim().isEmpty()) {
                throw new IllegalArgumentException("hole id must not be blank");
            }

            this.value = value.trim().toUpperCase(Locale.US);
        }

        public static HoleId of(String value) {
            return new HoleId(value);
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof HoleId && value.equals(((HoleId) other).value);
        }

        @Override
        public int hashCode() {
            return Objects.hash(value);
        }

        @Override
        public int compareTo(HoleId other) {
            return value.compareTo(other.value);
        }

        @Override
        public String toString() {
            return value;
        }
    }
}
