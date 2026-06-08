package io.causal.core.graph;

import io.causal.core.clock.VectorClock;
import io.causal.core.event.CausalEvent;
import io.causal.core.event.CausalViolation;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("CausalGraph")
class CausalGraphTest {

    private CausalGraph graph;

    @BeforeEach
    void setUp() {
        graph = new CausalGraph();
    }

    @Test
    @DisplayName("adding a single event produces no violations")
    void singleEventNoViolation() {
        CausalEvent event = makeEvent("e1", "trace-1", "order-svc",
            VectorClock.of(Map.of("order-svc", 1L)), null);

        List<CausalViolation> violations = graph.addEvent(event);

        assertTrue(violations.isEmpty());
        assertEquals(1, graph.nodeCount());
    }

    @Test
    @DisplayName("valid parent → child causal chain produces no violation")
    void validCausalChain() {
        VectorClock parentClock = VectorClock.of(Map.of("order-svc", 1L));
        VectorClock childClock  = VectorClock.of(Map.of("order-svc", 1L, "payment-svc", 1L));

        CausalEvent parent = makeEvent("e1", "trace-1", "order-svc",   parentClock, null);
        CausalEvent child  = makeEvent("e2", "trace-1", "payment-svc", childClock,  "e1");

        graph.addEvent(parent);
        List<CausalViolation> violations = graph.addEvent(child);

        assertTrue(violations.isEmpty(), "Valid causal chain should produce no violations");
    }

    @Test
    @DisplayName("concurrent clocks with parent declaration raises violation")
    void concurrentClocksViolation() {
        // order-svc and inventory-svc acted independently (concurrent clocks)
        // but inventory claims order-svc was its parent — that's a violation
        VectorClock orderClock     = VectorClock.of(Map.of("order-svc",     2L, "inventory-svc", 0L));
        VectorClock inventoryClock = VectorClock.of(Map.of("order-svc",     0L, "inventory-svc", 1L));

        CausalEvent orderEvent     = makeEvent("e1", "trace-1", "order-svc",     orderClock,     null);
        CausalEvent inventoryEvent = makeEvent("e2", "trace-1", "inventory-svc", inventoryClock, "e1");

        graph.addEvent(orderEvent);
        List<CausalViolation> violations = graph.addEvent(inventoryEvent);

        assertEquals(1, violations.size(), "Should detect one causal violation");
        CausalViolation v = violations.get(0);
        assertEquals("order-svc",     v.antecedentService());
        assertEquals("inventory-svc", v.consequentService());
        assertEquals("trace-1",       v.traceId());
    }

    @Test
    @DisplayName("topological order reflects causal order not wall-clock order")
    void topologicalOrder() {
        VectorClock c1 = VectorClock.of(Map.of("svc-a", 1L));
        VectorClock c2 = VectorClock.of(Map.of("svc-a", 1L, "svc-b", 1L));
        VectorClock c3 = VectorClock.of(Map.of("svc-a", 1L, "svc-b", 1L, "svc-c", 1L));

        CausalEvent e1 = makeEvent("e1", "t1", "svc-a", c1, null);
        CausalEvent e2 = makeEvent("e2", "t1", "svc-b", c2, "e1");
        CausalEvent e3 = makeEvent("e3", "t1", "svc-c", c3, "e2");

        graph.addEvent(e1);
        graph.addEvent(e2);
        graph.addEvent(e3);

        List<CausalEvent> ordered = graph.topologicalOrder("t1");
        assertEquals(3, ordered.size());
        assertEquals("e1", ordered.get(0).eventId());
        assertEquals("e2", ordered.get(1).eventId());
        assertEquals("e3", ordered.get(2).eventId());
    }

    @Test
    @DisplayName("duplicate events are ignored")
    void duplicateEventsIgnored() {
        CausalEvent event = makeEvent("e1", "trace-1", "svc-a",
            VectorClock.of(Map.of("svc-a", 1L)), null);

        graph.addEvent(event);
        graph.addEvent(event); // duplicate

        assertEquals(1, graph.nodeCount());
    }

    @Test
    @DisplayName("no cycle in valid graph")
    void noCycleInValidGraph() {
        VectorClock c1 = VectorClock.of(Map.of("svc-a", 1L));
        VectorClock c2 = VectorClock.of(Map.of("svc-a", 1L, "svc-b", 1L));

        graph.addEvent(makeEvent("e1", "t1", "svc-a", c1, null));
        graph.addEvent(makeEvent("e2", "t1", "svc-b", c2, "e1"));

        assertFalse(graph.hasCycle());
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    private CausalEvent makeEvent(String id, String traceId, String serviceId,
                                   VectorClock clock, String parentId) {
        return new CausalEvent(
            id, traceId, serviceId,
            CausalEvent.EventType.SEND,
            "/test-endpoint",
            clock, java.time.Instant.now(),
            parentId, null
        );
    }
}
