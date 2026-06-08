package io.causal.collector.service;

import io.causal.collector.model.CausalEventEntity;
import io.causal.collector.model.CausalViolationEntity;
import io.causal.collector.repository.CausalEventRepository;
import io.causal.collector.repository.CausalViolationRepository;
import io.causal.core.clock.VectorClock;
import io.causal.core.event.CausalEvent;
import io.causal.core.event.CausalViolation;
import io.causal.core.graph.CausalGraph;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Core application service that:
 * <ol>
 *   <li>Accepts incoming {@link CausalEvent} payloads from instrumented services</li>
 *   <li>Persists them to the database via JPA repositories</li>
 *   <li>Feeds them into the in-memory {@link CausalGraph} for violation detection</li>
 *   <li>Persists any detected {@link CausalViolation}s</li>
 * </ol>
 *
 * <p>The in-memory {@link CausalGraph} is the source of truth for real-time
 * violation detection. The database is the persistent audit log.
 *
 * <p><b>Design note:</b> In v1.0 the graph is a single in-memory instance.
 * A future version would shard by traceId and evict completed traces to bound memory.
 */
@Service
public class CollectorService {

    private static final Logger log = LoggerFactory.getLogger(CollectorService.class);

    private final CausalGraph graph = new CausalGraph();
    private final CausalEventRepository eventRepository;
    private final CausalViolationRepository violationRepository;

    public CollectorService(CausalEventRepository eventRepository,
                            CausalViolationRepository violationRepository) {
        this.eventRepository = eventRepository;
        this.violationRepository = violationRepository;
    }

    /**
     * Ingest a causal event. Persists to DB and runs violation detection.
     *
     * @param event the event received from an instrumented service
     * @return list of violations detected (empty for normal events)
     */
    @Transactional
    public List<CausalViolation> ingest(CausalEvent event) {
        log.debug("Ingesting event: service={} trace={} clock={}",
            event.serviceId(), event.traceId(), event.vectorClock());

        // Persist event
        eventRepository.save(toEntity(event));

        // Feed into live graph and detect violations
        List<CausalViolation> violations = graph.addEvent(event);

        // Persist any violations
        for (CausalViolation v : violations) {
            log.warn("Causal violation detected: {}", v.summary());
            violationRepository.save(toEntity(v));
        }

        return violations;
    }

    /**
     * Reconstruct the causal order of events for a trace.
     * Returns events in topological (causal) order, not wall-clock order.
     */
    public List<CausalEvent> getCausalOrder(String traceId) {
        return graph.topologicalOrder(traceId);
    }

    /**
     * Return all violations, ordered by detection time (newest first).
     */
    public List<CausalViolation> getAllViolations() {
        return graph.getViolations();
    }

    /**
     * Return violations for a specific trace.
     */
    public List<CausalViolation> getViolationsForTrace(String traceId) {
        return graph.getViolationsForTrace(traceId);
    }

    public int getTotalEventCount() {
        return graph.nodeCount();
    }

    public int getTotalViolationCount() {
        return graph.violationCount();
    }

    public java.util.Set<String> getActiveTraces() {
        return graph.getTraceIds();
    }

    // ── Mapping helpers ───────────────────────────────────────────────────────

    private CausalEventEntity toEntity(CausalEvent event) {
        return new CausalEventEntity(
            event.eventId(),
            event.traceId(),
            event.serviceId(),
            event.eventType() == CausalEvent.EventType.SEND
                ? CausalEventEntity.EventTypeDb.SEND
                : CausalEventEntity.EventTypeDb.RECEIVE,
            event.endpoint(),
            event.vectorClock().toJson(),
            event.wallClockTime(),
            event.parentEventId()
        );
    }

    private CausalViolationEntity toEntity(CausalViolation v) {
        return new CausalViolationEntity(
            v.violationId(),
            v.traceId(),
            v.antecedentId(),
            v.consequentId(),
            v.antecedentService(),
            v.consequentService(),
            v.antecedentClock().toJson(),
            v.consequentClock().toJson(),
            v.detectedAt(),
            v.description()
        );
    }
}
