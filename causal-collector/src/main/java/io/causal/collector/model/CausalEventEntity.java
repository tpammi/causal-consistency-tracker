package io.causal.collector.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * JPA entity representing a persisted {@link io.causal.core.event.CausalEvent}.
 *
 * <p>The vector clock is stored as a JSON string. We avoid a separate
 * JSONB column type to stay portable between H2 (dev) and PostgreSQL (prod).
 *
 * <p>Indexed on traceId for fast per-trace queries.
 */
@Entity
@Table(
    name = "causal_events",
    indexes = {
        @Index(name = "idx_causal_events_trace_id", columnList = "trace_id"),
        @Index(name = "idx_causal_events_service_id", columnList = "service_id"),
        @Index(name = "idx_causal_events_wall_clock_time", columnList = "wall_clock_time")
    }
)
public class CausalEventEntity {

    @Id
    @Column(name = "event_id", nullable = false, length = 36)
    private String eventId;

    @Column(name = "trace_id", nullable = false, length = 128)
    private String traceId;

    @Column(name = "service_id", nullable = false, length = 128)
    private String serviceId;

    @Enumerated(EnumType.STRING)
    @Column(name = "event_type", nullable = false, length = 16)
    private EventTypeDb eventType;

    @Column(name = "endpoint", nullable = false, length = 512)
    private String endpoint;

    @Column(name = "vector_clock_json", nullable = false, columnDefinition = "TEXT")
    private String vectorClockJson;

    @Column(name = "wall_clock_time", nullable = false)
    private Instant wallClockTime;

    @Column(name = "parent_event_id", length = 36)
    private String parentEventId;

    @Column(name = "received_at", nullable = false)
    private Instant receivedAt;

    protected CausalEventEntity() {}

    public CausalEventEntity(String eventId, String traceId, String serviceId,
                              EventTypeDb eventType, String endpoint,
                              String vectorClockJson, Instant wallClockTime,
                              String parentEventId) {
        this.eventId = eventId;
        this.traceId = traceId;
        this.serviceId = serviceId;
        this.eventType = eventType;
        this.endpoint = endpoint;
        this.vectorClockJson = vectorClockJson;
        this.wallClockTime = wallClockTime;
        this.parentEventId = parentEventId;
        this.receivedAt = Instant.now();
    }

    public String getEventId() { return eventId; }
    public String getTraceId() { return traceId; }
    public String getServiceId() { return serviceId; }
    public EventTypeDb getEventType() { return eventType; }
    public String getEndpoint() { return endpoint; }
    public String getVectorClockJson() { return vectorClockJson; }
    public Instant getWallClockTime() { return wallClockTime; }
    public String getParentEventId() { return parentEventId; }
    public Instant getReceivedAt() { return receivedAt; }

    public enum EventTypeDb { SEND, RECEIVE }
}
