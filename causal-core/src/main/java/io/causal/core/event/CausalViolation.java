package io.causal.core.event;

import io.causal.core.clock.VectorClock;

import java.time.Instant;
import java.util.Objects;

/**
 * Represents a detected causal consistency violation.
 *
 * <p>A violation occurs when:
 * <ul>
 *   <li>Event B claims to have been caused by Event A (i.e. B's clock > A's clock)</li>
 *   <li>But the wall-clock time of B precedes A, OR</li>
 *   <li>B's vector clock has no happened-before relationship to A's clock
 *       despite a parent/child link being declared</li>
 * </ul>
 *
 * @param violationId    unique violation identifier
 * @param traceId        the trace where the violation was detected
 * @param antecedentId   the event that should have happened first (the "cause")
 * @param consequentId   the event that should have happened second (the "effect")
 * @param antecedentClock vector clock of the antecedent event
 * @param consequentClock vector clock of the consequent event
 * @param antecedentService service that emitted the antecedent
 * @param consequentService service that emitted the consequent
 * @param detectedAt     when the violation was detected by the collector
 * @param description    human-readable explanation of the violation
 */
public record CausalViolation(
    String violationId,
    String traceId,
    String antecedentId,
    String consequentId,
    VectorClock antecedentClock,
    VectorClock consequentClock,
    String antecedentService,
    String consequentService,
    Instant detectedAt,
    String description
) {
    public CausalViolation {
        Objects.requireNonNull(violationId, "violationId");
        Objects.requireNonNull(traceId, "traceId");
        Objects.requireNonNull(antecedentId, "antecedentId");
        Objects.requireNonNull(consequentId, "consequentId");
        Objects.requireNonNull(detectedAt, "detectedAt");
    }

    /**
     * Returns a short summary suitable for logging.
     */
    public String summary() {
        return String.format(
            "VIOLATION[%s] trace=%s | %s(%s) should precede %s(%s) but causal order is broken",
            violationId, traceId,
            antecedentService, antecedentId,
            consequentService, consequentId
        );
    }
}
