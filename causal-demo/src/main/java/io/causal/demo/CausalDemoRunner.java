package io.causal.demo;

import io.causal.core.clock.VectorClock;
import io.causal.core.event.CausalEvent;
import io.causal.core.graph.CausalGraph;
import io.causal.core.event.CausalViolation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Map;

/**
 * Standalone demo that simulates a 3-service distributed scenario:
 *
 * <pre>
 *   Order Service  →  Payment Service  →  Inventory Service
 * </pre>
 *
 * <p>In the "happy path", causal order is respected:
 * Order creates an order, Payment charges the card (after knowing about the order),
 * and Inventory deducts stock (after knowing about the payment).
 *
 * <p>In the "violation scenario", Inventory acts WITHOUT receiving the Order event,
 * creating a concurrent (causally unrelated) action that the tracker detects.
 *
 * <p>This demo uses the in-process {@link CausalGraph} directly (no HTTP).
 * For HTTP-based demo, see the causal-collector README.
 */
public class CausalDemoRunner {

    private static final Logger log = LoggerFactory.getLogger(CausalDemoRunner.class);

    public static void main(String[] args) {
        System.out.println("=".repeat(70));
        System.out.println("  Causal Consistency Tracker — Demo");
        System.out.println("=".repeat(70));

        System.out.println("\n▶ Scenario 1: Happy Path (no violations expected)");
        runHappyPath();

        System.out.println("\n▶ Scenario 2: Causal Violation (inventory acts without order context)");
        runViolationScenario();

        System.out.println("\n▶ Scenario 3: Concurrent Services (expected concurrent clocks)");
        runConcurrentScenario();
    }

    // ── Scenario 1: Happy Path ────────────────────────────────────────────────

    static void runHappyPath() {
        CausalGraph graph = new CausalGraph();

        // Step 1: Order Service creates an order
        // Clock: {order: 1}
        VectorClock orderClock = new VectorClock();
        orderClock.increment("order-svc");
        CausalEvent orderCreated = CausalEvent.send(
            "trace-happy-1", "order-svc", "POST /orders", orderClock, null);
        graph.addEvent(orderCreated);
        log.info("[Happy] order-svc CREATE_ORDER clock={}", orderClock);

        // Step 2: Payment Service receives order event, merges clock, increments own
        // Clock: merge({order:1}) + increment payment = {order:1, payment:1}
        VectorClock paymentClock = new VectorClock();
        paymentClock.merge(orderClock).increment("payment-svc");
        CausalEvent paymentCharged = CausalEvent.send(
            "trace-happy-1", "payment-svc", "POST /payments", paymentClock.copy(), orderCreated.eventId());
        graph.addEvent(paymentCharged);
        log.info("[Happy] payment-svc CHARGE_CARD clock={}", paymentClock);

        // Step 3: Inventory Service receives payment event, merges, increments
        // Clock: merge({order:1, payment:1}) + increment inventory = {order:1, payment:1, inventory:1}
        VectorClock inventoryClock = new VectorClock();
        inventoryClock.merge(paymentClock).increment("inventory-svc");
        CausalEvent inventoryDeducted = CausalEvent.send(
            "trace-happy-1", "inventory-svc", "POST /inventory/deduct", inventoryClock.copy(),
            paymentCharged.eventId());
        graph.addEvent(inventoryDeducted);
        log.info("[Happy] inventory-svc DEDUCT_STOCK clock={}", inventoryClock);

        // Print results
        List<CausalViolation> violations = graph.getViolations();
        System.out.printf("  ✅ Events ingested: %d | Violations detected: %d%n",
            graph.nodeCount(), violations.size());

        System.out.println("  📋 Causal order:");
        graph.topologicalOrder("trace-happy-1")
            .forEach(e -> System.out.printf("     %s → %s [%s]%n",
                e.serviceId(), e.endpoint(), e.vectorClock()));
    }

    // ── Scenario 2: Causal Violation ─────────────────────────────────────────

    static void runViolationScenario() {
        CausalGraph graph = new CausalGraph();

        // Order creates order
        VectorClock orderClock = new VectorClock();
        orderClock.increment("order-svc");
        CausalEvent orderCreated = CausalEvent.send(
            "trace-violation-1", "order-svc", "POST /orders", orderClock, null);
        graph.addEvent(orderCreated);
        log.info("[Violation] order-svc CREATE_ORDER clock={}", orderClock);

        // Inventory acts INDEPENDENTLY — never received the order event
        // Clock: {inventory:1} — no knowledge of order-svc
        VectorClock badInventoryClock = new VectorClock();
        badInventoryClock.increment("inventory-svc");
        CausalEvent badDeduct = CausalEvent.send(
            "trace-violation-1", "inventory-svc", "POST /inventory/deduct",
            badInventoryClock,
            orderCreated.eventId()); // Claims order caused it — but clock proves otherwise!
        List<CausalViolation> violations = graph.addEvent(badDeduct);
        log.info("[Violation] inventory-svc DEDUCT_STOCK clock={}", badInventoryClock);

        System.out.printf("  ⚡ Events ingested: %d | Violations detected: %d%n",
            graph.nodeCount(), violations.size());

        if (!violations.isEmpty()) {
            CausalViolation v = violations.get(0);
            System.out.println("  🔴 VIOLATION DETAILS:");
            System.out.println("     " + v.summary());
            System.out.println("     Description: " + v.description());
        }
    }

    // ── Scenario 3: Concurrent Services ─────────────────────────────────────

    static void runConcurrentScenario() {
        CausalGraph graph = new CausalGraph();

        // Two services act independently and concurrently (no causal link between them)
        VectorClock clockA = VectorClock.of(Map.of("svc-a", 1L));
        VectorClock clockB = VectorClock.of(Map.of("svc-b", 1L));

        CausalEvent eventA = CausalEvent.send("trace-concurrent-1", "svc-a",
            "GET /resource-a", clockA, null);
        CausalEvent eventB = CausalEvent.send("trace-concurrent-1", "svc-b",
            "GET /resource-b", clockB, null);

        // No parent declared between A and B — they're independent
        graph.addEvent(eventA);
        graph.addEvent(eventB);

        System.out.printf("  ℹ️  Events ingested: %d | Violations detected: %d%n",
            graph.nodeCount(), graph.violationCount());
        System.out.println("  ✅ Concurrent events with no declared parent = no violation (expected)");
        System.out.printf("  🔗 A concurrent with B? %b%n",
            clockA.isConcurrentWith(clockB));
    }
}
