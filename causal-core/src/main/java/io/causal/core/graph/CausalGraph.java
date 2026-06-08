package io.causal.core.graph;

import io.causal.core.clock.CausalRelation;
import io.causal.core.event.CausalEvent;
import io.causal.core.event.CausalViolation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Thread-safe Directed Acyclic Graph (DAG) of causal events.
 *
 * <p>The graph models the happened-before (→) relationship between events.
 * An edge from A → B means "A causally precedes B". When a new event arrives,
 * the graph:
 * <ol>
 *   <li>Adds the event as a node</li>
 *   <li>Links it to its declared parent (if any)</li>
 *   <li>Checks the vector clock relationship between parent and child</li>
 *   <li>Raises a {@link CausalViolation} if the clock contradicts the declared order</li>
 *   <li>Runs a topological sort (Kahn's algorithm) to detect any cycles</li>
 * </ol>
 *
 * <p>This class is the core of the violation detector.
 */
public class CausalGraph {

    private static final Logger log = LoggerFactory.getLogger(CausalGraph.class);

    /** eventId → CausalEvent */
    private final ConcurrentHashMap<String, CausalEvent> nodes = new ConcurrentHashMap<>();

    /** eventId → set of eventIds that it causally precedes (outgoing edges: A → B) */
    private final ConcurrentHashMap<String, Set<String>> adjacency = new ConcurrentHashMap<>();

    /** Detected violations, in detection order */
    private final CopyOnWriteArrayList<CausalViolation> violations = new CopyOnWriteArrayList<>();

    /** traceId → list of eventIds in this trace */
    private final ConcurrentHashMap<String, List<String>> traceIndex = new ConcurrentHashMap<>();

    /**
     * Add a new event to the graph and perform causal validation.
     *
     * @param event the newly observed causal event
     * @return list of violations detected as a result of adding this event (usually empty)
     */
    public synchronized List<CausalViolation> addEvent(CausalEvent event) {
        Objects.requireNonNull(event, "event must not be null");

        if (nodes.containsKey(event.eventId())) {
            log.debug("Duplicate event received, ignoring: {}", event.eventId());
            return List.of();
        }

        // Register node
        nodes.put(event.eventId(), event);
        adjacency.putIfAbsent(event.eventId(), ConcurrentHashMap.newKeySet());
        traceIndex.computeIfAbsent(event.traceId(), _ -> new CopyOnWriteArrayList<>())
                  .add(event.eventId());

        List<CausalViolation> newViolations = new ArrayList<>();

        // If this event has a declared parent, validate the causal relationship
        if (event.hasParent()) {
            CausalEvent parent = nodes.get(event.parentEventId());
            if (parent != null) {
                // Add directed edge: parent → event
                adjacency.get(parent.eventId()).add(event.eventId());

                // Validate: parent's clock MUST happen-before (or equal) child's clock
                log.debug("DAG CHECK — parent: {} clock: {} | child: {} clock: {}", parent.serviceId(), parent.vectorClock(), event.serviceId(), event.vectorClock());
               CausalRelation relation = event.vectorClock().relationTo(parent.vectorClock());

                if (relation == CausalRelation.CONCURRENT || relation == CausalRelation.HAPPENED_AFTER) {
                    CausalViolation violation = buildViolation(parent, event, relation);
                    violations.add(violation);
                    newViolations.add(violation);
                    log.warn(violation.summary());
                }
            } else {
                // Parent not yet seen — out-of-order delivery, flag as potential violation
                log.debug("Parent event {} not yet received for child {}",
                    event.parentEventId(), event.eventId());
            }
        }

        // Check for cycles (indicates a bug in instrumentation or malformed data)
        if (hasCycle()) {
            log.error("Cycle detected in causal graph after adding event {}! " +
                      "This indicates malformed vector clock data.", event.eventId());
        }

        return Collections.unmodifiableList(newViolations);
    }

    /**
     * Run Kahn's topological sort algorithm to detect cycles in the DAG.
     *
     * @return true if a cycle is detected (should never happen in a valid causal graph)
     */
    public boolean hasCycle() {
        // Compute in-degree for all nodes
        Map<String, Integer> inDegree = new HashMap<>();
        for (String nodeId : nodes.keySet()) {
            inDegree.put(nodeId, 0);
        }
        for (Map.Entry<String, Set<String>> entry : adjacency.entrySet()) {
            for (String successor : entry.getValue()) {
                inDegree.merge(successor, 1, Integer::sum);
            }
        }

        // Enqueue all nodes with in-degree 0
        Queue<String> queue = new LinkedList<>();
        for (Map.Entry<String, Integer> entry : inDegree.entrySet()) {
            if (entry.getValue() == 0) queue.add(entry.getKey());
        }

        int processed = 0;
        while (!queue.isEmpty()) {
            String current = queue.poll();
            processed++;
            Set<String> successors = adjacency.getOrDefault(current, Set.of());
            for (String successor : successors) {
                int newDegree = inDegree.merge(successor, -1, Integer::sum);
                if (newDegree == 0) queue.add(successor);
            }
        }

        return processed != nodes.size(); // Cycle if we couldn't process all nodes
    }

    /**
     * Return the topological ordering of events for a specific trace,
     * representing the true causal order.
     *
     * @param traceId the trace to reconstruct
     * @return events in causal order (not wall-clock order)
     */
    public List<CausalEvent> topologicalOrder(String traceId) {
        List<String> traceEventIds = traceIndex.getOrDefault(traceId, List.of());
        Set<String> traceSet = new HashSet<>(traceEventIds);

        // Build local in-degree map restricted to this trace
        Map<String, Integer> inDegree = new HashMap<>();
        for (String id : traceEventIds) inDegree.put(id, 0);

        for (String id : traceEventIds) {
            for (String successor : adjacency.getOrDefault(id, Set.of())) {
                if (traceSet.contains(successor)) {
                    inDegree.merge(successor, 1, Integer::sum);
                }
            }
        }

        Queue<String> queue = new LinkedList<>();
        inDegree.entrySet().stream()
            .filter(e -> e.getValue() == 0)
            .map(Map.Entry::getKey)
            .forEach(queue::add);

        List<CausalEvent> ordered = new ArrayList<>();
        while (!queue.isEmpty()) {
            String current = queue.poll();
            CausalEvent event = nodes.get(current);
            if (event != null) ordered.add(event);

            for (String successor : adjacency.getOrDefault(current, Set.of())) {
                if (traceSet.contains(successor)) {
                    int newDegree = inDegree.merge(successor, -1, Integer::sum);
                    if (newDegree == 0) queue.add(successor);
                }
            }
        }

        return Collections.unmodifiableList(ordered);
    }

    public Optional<CausalEvent> findEvent(String eventId) {
        return Optional.ofNullable(nodes.get(eventId));
    }

    public List<CausalViolation> getViolations() {
        return Collections.unmodifiableList(violations);
    }

    public List<CausalViolation> getViolationsForTrace(String traceId) {
        return violations.stream()
            .filter(v -> v.traceId().equals(traceId))
            .toList();
    }

    public Collection<CausalEvent> getAllEvents() {
        return Collections.unmodifiableCollection(nodes.values());
    }

    public int nodeCount() {
        return nodes.size();
    }

    public int violationCount() {
        return violations.size();
    }

    public Set<String> getTraceIds() {
        return Collections.unmodifiableSet(traceIndex.keySet());
    }

    private CausalViolation buildViolation(CausalEvent antecedent, CausalEvent consequent,
                                            CausalRelation relation) {
        String description = switch (relation) {
            case CONCURRENT -> String.format(
                "Service '%s' (event %s) and service '%s' (event %s) are causally concurrent, " +
                "but '%s' declared '%s' as its parent. " +
                "This means '%s' acted without causal knowledge of '%s'.",
                antecedent.serviceId(), antecedent.eventId(),
                consequent.serviceId(), consequent.eventId(),
                consequent.serviceId(), antecedent.eventId(),
                consequent.serviceId(), antecedent.serviceId()
            );
            case HAPPENED_AFTER -> String.format(
                "Service '%s' (event %s) has a HIGHER vector clock than its declared " +
                "child '%s' (event %s). The parent's clock should always be lower. " +
                "This is a clock propagation bug in service '%s'.",
                antecedent.serviceId(), antecedent.eventId(),
                consequent.serviceId(), consequent.eventId(),
                consequent.serviceId()
            );
            default -> "Unexpected violation: " + relation;
        };

        return new CausalViolation(
            UUID.randomUUID().toString(),
            consequent.traceId(),
            antecedent.eventId(),
            consequent.eventId(),
            antecedent.vectorClock().copy(),
            consequent.vectorClock().copy(),
            antecedent.serviceId(),
            consequent.serviceId(),
            Instant.now(),
            description
        );
    }
}
