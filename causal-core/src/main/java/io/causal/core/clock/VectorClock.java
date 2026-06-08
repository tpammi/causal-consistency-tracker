package io.causal.core.clock;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Thread-safe Vector Clock implementation for tracking causal ordering
 * across distributed processes.
 *
 * <p>A vector clock is a map of processId → logicalTimestamp. It allows
 * determining the happened-before (→) relationship between events:
 * <ul>
 *   <li>A → B if A's clock is strictly less than B's clock for all processes</li>
 *   <li>A and B are concurrent if neither A → B nor B → A</li>
 * </ul>
 *
 * <p>This implementation uses Java 21 records for immutable snapshots and
 * ConcurrentHashMap for thread safety during in-place mutations.
 *
 * @see CausalRelation
 */
public final class VectorClock {

    /** HTTP header name used to propagate the vector clock across service boundaries. */
    public static final String HEADER_NAME = "X-Vector-Clock";

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final ConcurrentHashMap<String, Long> clock;

    public VectorClock() {
        this.clock = new ConcurrentHashMap<>();
    }

    private VectorClock(Map<String, Long> initial) {
        this.clock = new ConcurrentHashMap<>(initial);
    }

    /**
     * Increment the logical timestamp for this process.
     *
     * @param processId the unique identifier of the calling process/service
     * @return this clock (for chaining)
     */
    public VectorClock increment(String processId) {
        Objects.requireNonNull(processId, "processId must not be null");
        clock.merge(processId, 1L, Long::sum);
        return this;
    }

    /**
     * Merge another vector clock into this one, taking the max of each component.
     * This models the "receive event" rule: on receiving a message, merge the
     * sender's clock and then increment own component.
     *
     * @param other the clock received from a remote process
     * @return this clock (for chaining)
     */
    public VectorClock merge(VectorClock other) {
        Objects.requireNonNull(other, "other clock must not be null");
        other.clock.forEach((pid, ts) ->
            clock.merge(pid, ts, Math::max)
        );
        return this;
    }

    /**
     * Determine the causal relationship between this clock and another.
     *
     * @param other the clock to compare against
     * @return the {@link CausalRelation} between this clock and other
     */
    public CausalRelation relationTo(VectorClock other) {
        Objects.requireNonNull(other, "other clock must not be null");

        Set<String> allKeys = new java.util.HashSet<>(clock.keySet());
        allKeys.addAll(other.clock.keySet());

        boolean thisLessOrEqual = true;
        boolean otherLessOrEqual = true;

        for (String key : allKeys) {
            long thisVal = clock.getOrDefault(key, 0L);
            long otherVal = other.clock.getOrDefault(key, 0L);
            if (thisVal > otherVal) otherLessOrEqual = false;
            if (otherVal > thisVal) thisLessOrEqual = false;
        }

        if (thisLessOrEqual && otherLessOrEqual) return CausalRelation.EQUAL;
        if (thisLessOrEqual) return CausalRelation.HAPPENED_BEFORE;   // this → other
        if (otherLessOrEqual) return CausalRelation.HAPPENED_AFTER;   // other → this
        return CausalRelation.CONCURRENT;
    }

    /**
     * Returns true if this event happened before the other (this → other).
     */
    public boolean happenedBefore(VectorClock other) {
        return relationTo(other) == CausalRelation.HAPPENED_BEFORE;
    }

    /**
     * Returns true if the two events are causally concurrent (neither caused the other).
     */
    public boolean isConcurrentWith(VectorClock other) {
        return relationTo(other) == CausalRelation.CONCURRENT;
    }

    /**
     * Get the logical timestamp for a specific process.
     */
    public long getTimestamp(String processId) {
        return clock.getOrDefault(processId, 0L);
    }

    /**
     * Return an immutable snapshot of the current clock state.
     */
    public Map<String, Long> snapshot() {
        return Collections.unmodifiableMap(new HashMap<>(clock));
    }

    /**
     * Serialize to a compact JSON string suitable for HTTP header transport.
     * Example: {"order-service":2,"payment-service":1}
     */
    public String toJson() {
        try {
            return MAPPER.writeValueAsString(clock);
        } catch (Exception e) {
            throw new VectorClockSerializationException("Failed to serialize vector clock", e);
        }
    }

    /**
     * Deserialize a vector clock from a JSON string.
     */
    public static VectorClock fromJson(String json) {
        Objects.requireNonNull(json, "json must not be null");
        try {
            Map<String, Long> parsed = MAPPER.readValue(json, new TypeReference<>() {});
            return new VectorClock(parsed);
        } catch (Exception e) {
            throw new VectorClockSerializationException("Failed to deserialize vector clock: " + json, e);
        }
    }

    /**
     * Create a new VectorClock pre-seeded with the given entries.
     */
    public static VectorClock of(Map<String, Long> entries) {
        return new VectorClock(entries);
    }

    /**
     * Create a deep copy of this clock.
     */
    public VectorClock copy() {
        return new VectorClock(new HashMap<>(clock));
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof VectorClock other)) return false;
        return clock.equals(other.clock);
    }

    @Override
    public int hashCode() {
        return clock.hashCode();
    }

    @Override
    public String toString() {
        return "VectorClock" + clock;
    }
}
