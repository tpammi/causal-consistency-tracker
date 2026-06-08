package io.causal.core.event;

import io.causal.core.clock.VectorClock;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Immutable record representing a single causal event observed in the distributed system.
 *
 * <p>A CausalEvent is emitted by the Java agent whenever an instrumented service
 * sends or receives an HTTP call. It captures:
 * <ul>
 *   <li>The service that generated the event</li>
 *   <li>The vector clock at the moment of the event</li>
 *   <li>The wall-clock timestamp (for display purposes only, never for causal ordering)</li>
 *   <li>The trace ID linking a chain of causally related events</li>
 *   <li>Whether this is a SEND or RECEIVE event</li>
 * </ul>
 *
 * <p>Wall-clock timestamps MUST NOT be used for causal ordering decisions.
 * Only the {@link VectorClock} encodes true causal ordering.
 *
 * @param eventId       unique ID for this event
 * @param traceId       groups causally related events across services
 * @param serviceId     the service that generated this event
 * @param eventType     SEND or RECEIVE
 * @param endpoint      the HTTP endpoint involved (e.g. POST /orders)
 * @param vectorClock   the vector clock snapshot at event time
 * @param wallClockTime wall-clock time (display only)
 * @param parentEventId the eventId of the event that caused this one (nullable)
 * @param metadata      optional key-value pairs for additional context
 */
public record CausalEvent(
    String eventId,
    String traceId,
    String serviceId,
    EventType eventType,
    String endpoint,
    VectorClock vectorClock,
    Instant wallClockTime,
    String parentEventId,
    java.util.Map<String, String> metadata
) {

    public CausalEvent {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(traceId, "traceId");
        Objects.requireNonNull(serviceId, "serviceId");
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(endpoint, "endpoint");
        Objects.requireNonNull(vectorClock, "vectorClock");
        Objects.requireNonNull(wallClockTime, "wallClockTime");
        metadata = metadata != null ? java.util.Collections.unmodifiableMap(metadata) : java.util.Map.of();
    }

    /** Create a SEND event with a new eventId and current timestamp. */
    public static CausalEvent send(String traceId, String serviceId, String endpoint,
                                   VectorClock clock, String parentEventId) {
        return new CausalEvent(
            UUID.randomUUID().toString(), traceId, serviceId,
            EventType.SEND, endpoint, clock.copy(), Instant.now(), parentEventId, null
        );
    }

    /** Create a RECEIVE event with a new eventId and current timestamp. */
    public static CausalEvent receive(String traceId, String serviceId, String endpoint,
                                      VectorClock clock, String parentEventId) {
        return new CausalEvent(
            UUID.randomUUID().toString(), traceId, serviceId,
            EventType.RECEIVE, endpoint, clock.copy(), Instant.now(), parentEventId, null
        );
    }

    /** Returns true if this event has a known causal parent. */
    public boolean hasParent() {
        return parentEventId != null && !parentEventId.isBlank();
    }

    public enum EventType {
        SEND,
        RECEIVE
    }
}
