package io.causal.collector.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * JPA entity for a persisted {@link io.causal.core.event.CausalViolation}.
 */
@Entity
@Table(
    name = "causal_violations",
    indexes = {
        @Index(name = "idx_causal_violations_trace_id", columnList = "trace_id"),
        @Index(name = "idx_causal_violations_detected_at", columnList = "detected_at")
    }
)
public class CausalViolationEntity {

    @Id
    @Column(name = "violation_id", nullable = false, length = 36)
    private String violationId;

    @Column(name = "trace_id", nullable = false, length = 128)
    private String traceId;

    @Column(name = "antecedent_id", nullable = false, length = 36)
    private String antecedentId;

    @Column(name = "consequent_id", nullable = false, length = 36)
    private String consequentId;

    @Column(name = "antecedent_service", nullable = false, length = 128)
    private String antecedentService;

    @Column(name = "consequent_service", nullable = false, length = 128)
    private String consequentService;

    @Column(name = "antecedent_clock_json", nullable = false, columnDefinition = "TEXT")
    private String antecedentClockJson;

    @Column(name = "consequent_clock_json", nullable = false, columnDefinition = "TEXT")
    private String consequentClockJson;

    @Column(name = "detected_at", nullable = false)
    private Instant detectedAt;

    @Column(name = "description", columnDefinition = "TEXT")
    private String description;

    protected CausalViolationEntity() {}

    public CausalViolationEntity(String violationId, String traceId,
                                  String antecedentId, String consequentId,
                                  String antecedentService, String consequentService,
                                  String antecedentClockJson, String consequentClockJson,
                                  Instant detectedAt, String description) {
        this.violationId = violationId;
        this.traceId = traceId;
        this.antecedentId = antecedentId;
        this.consequentId = consequentId;
        this.antecedentService = antecedentService;
        this.consequentService = consequentService;
        this.antecedentClockJson = antecedentClockJson;
        this.consequentClockJson = consequentClockJson;
        this.detectedAt = detectedAt;
        this.description = description;
    }

    public String getViolationId() { return violationId; }
    public String getTraceId() { return traceId; }
    public String getAntecedentId() { return antecedentId; }
    public String getConsequentId() { return consequentId; }
    public String getAntecedentService() { return antecedentService; }
    public String getConsequentService() { return consequentService; }
    public String getAntecedentClockJson() { return antecedentClockJson; }
    public String getConsequentClockJson() { return consequentClockJson; }
    public Instant getDetectedAt() { return detectedAt; }
    public String getDescription() { return description; }
}
