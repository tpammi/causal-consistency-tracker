package io.causal.collector.api;

import io.causal.collector.service.CollectorService;
import io.causal.core.clock.VectorClock;
import io.causal.core.event.CausalEvent;
import io.causal.core.event.CausalViolation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * REST controller that receives {@link CausalEvent} payloads from instrumented services.
 *
 * <p>Endpoints:
 * <ul>
 *   <li>{@code POST /api/events}          — ingest a single event</li>
 *   <li>{@code POST /api/events/batch}    — ingest a batch of events</li>
 *   <li>{@code GET  /api/events/{id}}     — look up a specific event</li>
 *   <li>{@code GET  /api/traces/{traceId}/order} — get causal order for a trace</li>
 *   <li>{@code GET  /api/violations}      — list all violations</li>
 *   <li>{@code GET  /api/violations/{traceId}} — violations for a trace</li>
 *   <li>{@code GET  /api/stats}           — aggregate stats</li>
 * </ul>
 */
@RestController
@RequestMapping("/api")
public class EventIngestionController {

    private static final Logger log = LoggerFactory.getLogger(EventIngestionController.class);

    private final CollectorService collectorService;

    public EventIngestionController(CollectorService collectorService) {
        this.collectorService = collectorService;
    }

    /**
     * Ingest a single CausalEvent from an instrumented service.
     * Returns HTTP 200 with any detected violations (usually empty list).
     */
    @PostMapping("/events")
    public ResponseEntity<IngestResponse> ingestEvent(@RequestBody CausalEventDto dto) {
        try {
            CausalEvent event = dto.toDomain();
            List<CausalViolation> violations = collectorService.ingest(event);
            return ResponseEntity.ok(new IngestResponse(
                event.eventId(),
                violations.size(),
                violations.stream().map(ViolationDto::fromDomain).toList()
            ));
        } catch (Exception e) {
            log.error("Failed to ingest event: {}", e.getMessage(), e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).build();
        }
    }

    /**
     * Ingest a batch of events (more efficient for high-throughput scenarios).
     */
    @PostMapping("/events/batch")
    public ResponseEntity<BatchIngestResponse> ingestBatch(
            @RequestBody List<CausalEventDto> dtos) {
        int totalViolations = 0;
        for (CausalEventDto dto : dtos) {
            try {
                List<CausalViolation> v = collectorService.ingest(dto.toDomain());
                totalViolations += v.size();
            } catch (Exception e) {
                log.warn("Failed to ingest event in batch: {}", e.getMessage());
            }
        }
        return ResponseEntity.ok(new BatchIngestResponse(dtos.size(), totalViolations));
    }

    /**
     * Get all events for a trace in causal (topological) order.
     */
    @GetMapping("/traces/{traceId}/order")
    public ResponseEntity<List<CausalEventDto>> getCausalOrder(
            @PathVariable("traceId") String traceId) {
        List<CausalEvent> ordered = collectorService.getCausalOrder(traceId);
        return ResponseEntity.ok(ordered.stream().map(CausalEventDto::fromDomain).toList());
    }

    /**
     * List all detected violations.
     */
    @GetMapping("/violations")
    public ResponseEntity<List<ViolationDto>> getAllViolations() {
        return ResponseEntity.ok(
            collectorService.getAllViolations().stream()
                .map(ViolationDto::fromDomain)
                .toList()
        );
    }

    /**
     * List violations for a specific trace.
     */
    @GetMapping("/violations/{traceId}")
    public ResponseEntity<List<ViolationDto>> getViolationsForTrace(
            @PathVariable("traceId") String traceId) {
        return ResponseEntity.ok(
            collectorService.getViolationsForTrace(traceId).stream()
                .map(ViolationDto::fromDomain)
                .toList()
        );
    }

    /**
     * Aggregate stats: total events, violations, active traces.
     */
    @GetMapping("/stats")
    public ResponseEntity<Map<String, Object>> getStats() {
        return ResponseEntity.ok(Map.of(
            "totalEvents",     collectorService.getTotalEventCount(),
            "totalViolations", collectorService.getTotalViolationCount(),
            "activeTraces",    collectorService.getActiveTraces().size(),
            "traceIds",        collectorService.getActiveTraces()
        ));
    }

    // ── DTOs ──────────────────────────────────────────────────────────────────

    public record CausalEventDto(
        String eventId,
        String traceId,
        String serviceId,
        String eventType,
        String endpoint,
        Map<String, Long> vectorClock,
        Instant wallClockTime,
        String parentEventId
    ) {
        CausalEvent toDomain() {
            return new CausalEvent(
                eventId, traceId, serviceId,
                CausalEvent.EventType.valueOf(eventType),
                endpoint,
                VectorClock.of(vectorClock != null ? vectorClock : Map.of()),
                wallClockTime != null ? wallClockTime : Instant.now(),
                parentEventId,
                null
            );
        }

        static CausalEventDto fromDomain(CausalEvent e) {
            return new CausalEventDto(
                e.eventId(), e.traceId(), e.serviceId(),
                e.eventType().name(), e.endpoint(),
                e.vectorClock().snapshot(),
                e.wallClockTime(), e.parentEventId()
            );
        }
    }

    public record ViolationDto(
        String violationId,
        String traceId,
        String antecedentId,
        String consequentId,
        String antecedentService,
        String consequentService,
        Map<String, Long> antecedentClock,
        Map<String, Long> consequentClock,
        Instant detectedAt,
        String description
    ) {
        static ViolationDto fromDomain(CausalViolation v) {
            return new ViolationDto(
                v.violationId(), v.traceId(),
                v.antecedentId(), v.consequentId(),
                v.antecedentService(), v.consequentService(),
                v.antecedentClock().snapshot(),
                v.consequentClock().snapshot(),
                v.detectedAt(), v.description()
            );
        }
    }

    public record IngestResponse(String eventId, int violationsDetected,
                                  List<ViolationDto> violations) {}

    public record BatchIngestResponse(int eventsIngested, int violationsDetected) {}
}
