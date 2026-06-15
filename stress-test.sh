#!/bin/bash
 
echo "======================================================"
echo "  Causal Consistency Tracker — Realistic Stress Test"
echo "======================================================"
 
# Check collector is up
echo ""
echo "▶ Checking collector..."
STATUS=$(curl -s -o /dev/null -w "%{http_code}" http://localhost:8081/api/stats)
if [ "$STATUS" != "200" ]; then
  echo "❌ Collector is not running! Start it first:"
  echo "   cd ~/causal-consistency-tracker/causal-collector"
  echo "   mvn spring-boot:run -DskipTests -Dspring-boot.run.jvmArguments=\"--enable-preview\""
  exit 1
fi
echo "✅ Collector is up"
 
# Reset stats by restarting? No — just track what we send
echo ""
echo "▶ Running 7 realistic stress scenarios..."
echo ""
 
python3 << 'EOF'
import json
import random
import uuid
import requests
from datetime import datetime, timezone, timedelta
from copy import deepcopy
 
BASE_URL = "http://localhost:8081"
HEADERS  = {"Content-Type": "application/json"}
 
def new_id():
    return str(uuid.uuid4())
 
def now(offset_ms=0):
    t = datetime.now(timezone.utc) + timedelta(milliseconds=offset_ms)
    return t.strftime("%Y-%m-%dT%H:%M:%S.000Z")
 
def post_event(event):
    r = requests.post(f"{BASE_URL}/api/events", headers=HEADERS, json=event)
    return r.json()
 
def post_batch(events):
    r = requests.post(f"{BASE_URL}/api/events/batch", headers=HEADERS, json=events)
    try:
        data = r.json()
    except ValueError:
        data = r.text
    print("POST /api/events/batch response:")
    print(json.dumps(data, indent=2))
    return data
 
def get_stats():
    return requests.get(f"{BASE_URL}/api/stats").json()
 
def get_violations():
    return requests.get(f"{BASE_URL}/api/violations").json()
 
results = {}
 
# ─────────────────────────────────────────────────────────────
# Scenario 1: Growing clock chain — 5 services, 200 events
# Clocks grow realistically with each hop
# ─────────────────────────────────────────────────────────────
print("▶ Scenario 1: Growing clock chain (5 services, 200 hops)...")
 
services = ["order-svc", "payment-svc", "inventory-svc", "shipping-svc", "notification-svc"]
events   = []
clock    = {s: 0 for s in services}
parent   = None
trace_id = f"trace-chain-{new_id()}"
expected_violations = 0
 
for i in range(200):
    svc = services[i % len(services)]
    clock[svc] += 1
    eid = new_id()
    events.append({
        "eventId":       eid,
        "traceId":       trace_id,
        "serviceId":     svc,
        "eventType":     "SEND",
        "endpoint":      f"POST /{svc}/action-{i}",
        "vectorClock":   deepcopy(clock),
        "wallClockTime": now(i * 10),
        "parentEventId": parent
    })
    parent = eid
 
resp = post_batch(events)
v = resp.get("violationsDetected", 0)
results["scenario_1_growing_chain"] = {
    "events_sent":          200,
    "violations_detected":  v,
    "expected_violations":  0,
    "passed":               v == 0
}
print(f"   Events: 200 | Violations: {v} | Expected: 0 | {'✅ PASS' if v == 0 else '❌ FAIL'}")
 
# ─────────────────────────────────────────────────────────────
# Scenario 2: Random violations injected at unknown positions
# 100 valid chains + 50 violations randomly mixed
# ─────────────────────────────────────────────────────────────
print("▶ Scenario 2: Random violations injected (100 valid + 50 violations)...")
 
events             = []
injected_violations = 0
 
for i in range(100):
    trace  = f"trace-random-{new_id()}"
    clock1 = {"order-svc": random.randint(1, 10)}
    eid1   = new_id()
    events.append({
        "eventId":       eid1,
        "traceId":       trace,
        "serviceId":     "order-svc",
        "eventType":     "SEND",
        "endpoint":      "POST /orders",
        "vectorClock":   deepcopy(clock1),
        "wallClockTime": now(),
        "parentEventId": None
    })

    print(f"len(events): {len(events)}")
 
    # Randomly decide: valid child or violation
    if random.random() < 0.33:  # ~33% chance of violation
        # Violation: child has no knowledge of parent
        child_clock = {"inventory-svc": random.randint(1, 5)}
        injected_violations += 1
    else:
        # Valid: child merges parent clock and increments own
        child_clock = deepcopy(clock1)
        child_clock["payment-svc"] = random.randint(1, 5)
 
    events.append({
        "eventId":       new_id(),
        "traceId":       trace,
        "serviceId":     "payment-svc",
        "eventType":     "SEND",
        "endpoint":      "POST /payments",
        "vectorClock":   child_clock,
        "wallClockTime": now(100),
        "parentEventId": eid1
    })

print(f"len(events): {len(events)}")
resp = post_batch(events)
print(json.dumps(resp, indent=2))
v    = resp.get("violationsDetected", 0)
results["scenario_2_random_violations"] = {
    "events_sent":          len(events),
    "injected_violations":  injected_violations,
    "violations_detected":  v,
    "passed":               v == injected_violations
}
print(f"   Events: {len(events)} | Injected: {injected_violations} | Detected: {v} | {'✅ PASS' if v == injected_violations else '❌ FAIL'}")
 
# ─────────────────────────────────────────────────────────────
# Scenario 3: Duplicate events — idempotency check
# Same eventId sent 3 times — should only count once
# ─────────────────────────────────────────────────────────────
print("▶ Scenario 3: Duplicate events (idempotency)...")
 
trace   = f"trace-dup-{new_id()}"
eid     = new_id()
event   = {
    "eventId":       eid,
    "traceId":       trace,
    "serviceId":     "order-svc",
    "eventType":     "SEND",
    "endpoint":      "POST /orders",
    "vectorClock":   {"order-svc": 1},
    "wallClockTime": now(),
    "parentEventId": None
}
 
# Send same event 3 times
for _ in range(3):
    post_event(event)
 
stats_before = get_stats()
# Count events for this trace
trace_events = requests.get(f"{BASE_URL}/api/traces/{trace}/order").json()
count = len(trace_events)
 
results["scenario_3_idempotency"] = {
    "sent_times":   3,
    "stored_count": count,
    "passed":       count == 1
}
print(f"   Sent: 3x same event | Stored: {count} | Expected: 1 | {'✅ PASS' if count == 1 else '❌ FAIL'}")
 
# ─────────────────────────────────────────────────────────────
# Scenario 4: Out of order delivery
# Child arrives BEFORE parent — collector should handle gracefully
# ─────────────────────────────────────────────────────────────
print("▶ Scenario 4: Out of order delivery (child before parent)...")
 
trace  = f"trace-ood-{new_id()}"
parent_id = new_id()
child_id  = new_id()
 
# Send CHILD first
child_event = {
    "eventId":       child_id,
    "traceId":       trace,
    "serviceId":     "payment-svc",
    "eventType":     "SEND",
    "endpoint":      "POST /payments",
    "vectorClock":   {"order-svc": 1, "payment-svc": 1},
    "wallClockTime": now(100),
    "parentEventId": parent_id  # parent not yet in graph
}
post_event(child_event)
 
# Send PARENT second
parent_event = {
    "eventId":       parent_id,
    "traceId":       trace,
    "serviceId":     "order-svc",
    "eventType":     "SEND",
    "endpoint":      "POST /orders",
    "vectorClock":   {"order-svc": 1},
    "wallClockTime": now(),
    "parentEventId": None
}
post_event(parent_event)
 
# Check no false violation raised for valid out-of-order
trace_violations = requests.get(f"{BASE_URL}/api/violations/{trace}").json()
v = len(trace_violations)
results["scenario_4_out_of_order"] = {
    "description":         "child arrived before parent",
    "false_violations":    v,
    "passed":              v == 0
}
print(f"   Out-of-order delivery | False violations: {v} | Expected: 0 | {'✅ PASS' if v == 0 else '❌ FAIL'}")
 
# ─────────────────────────────────────────────────────────────
# Scenario 5: Deep causal chain — 50 services in sequence
# Tests DAG topological sort at depth
# ─────────────────────────────────────────────────────────────
print("▶ Scenario 5: Deep causal chain (50 services in sequence)...")
 
trace   = f"trace-deep-{new_id()}"
events  = []
clock   = {}
parent  = None
 
for i in range(50):
    svc = f"svc-{i:02d}"
    clock[svc] = 1
    eid = new_id()
    events.append({
        "eventId":       eid,
        "traceId":       trace,
        "serviceId":     svc,
        "eventType":     "SEND",
        "endpoint":      f"POST /{svc}/process",
        "vectorClock":   deepcopy(clock),
        "wallClockTime": now(i * 5),
        "parentEventId": parent
    })
    parent = eid
 
post_batch(events)
 
# Verify causal order has all 50 events
ordered = requests.get(f"{BASE_URL}/api/traces/{trace}/order").json()
count   = len(ordered)
results["scenario_5_deep_chain"] = {
    "services":     50,
    "events_sent":  50,
    "causal_order_count": count,
    "passed":       count == 50
}
print(f"   50 services in sequence | Causal order reconstructed: {count}/50 | {'✅ PASS' if count == 50 else '❌ FAIL'}")
 
# ─────────────────────────────────────────────────────────────
# Scenario 6: Parallel branches — fan out from one parent
# Order triggers payment AND notification simultaneously
# ─────────────────────────────────────────────────────────────
print("▶ Scenario 6: Parallel branches (fan out)...")
 
trace     = f"trace-fanout-{new_id()}"
root_id   = new_id()
root_clock = {"order-svc": 1}
 
root_event = {
    "eventId":       root_id,
    "traceId":       trace,
    "serviceId":     "order-svc",
    "eventType":     "SEND",
    "endpoint":      "POST /orders",
    "vectorClock":   root_clock,
    "wallClockTime": now(),
    "parentEventId": None
}
 
# Two children both triggered by root simultaneously
child1_clock = {"order-svc": 1, "payment-svc": 1}
child2_clock = {"order-svc": 1, "notification-svc": 1}
 
child1 = {
    "eventId":       new_id(),
    "traceId":       trace,
    "serviceId":     "payment-svc",
    "eventType":     "SEND",
    "endpoint":      "POST /payments",
    "vectorClock":   child1_clock,
    "wallClockTime": now(50),
    "parentEventId": root_id
}
child2 = {
    "eventId":       new_id(),
    "traceId":       trace,
    "serviceId":     "notification-svc",
    "eventType":     "SEND",
    "endpoint":      "POST /notifications",
    "vectorClock":   child2_clock,
    "wallClockTime": now(50),
    "parentEventId": root_id
}
 
post_batch([root_event, child1, child2])
trace_violations = requests.get(f"{BASE_URL}/api/violations/{trace}").json()
v = len(trace_violations)
results["scenario_6_parallel_branches"] = {
    "description":  "one parent, two parallel children",
    "violations":   v,
    "passed":       v == 0
}
print(f"   Fan out: 1 parent → 2 parallel children | Violations: {v} | Expected: 0 | {'✅ PASS' if v == 0 else '❌ FAIL'}")
 
# ─────────────────────────────────────────────────────────────
# Scenario 7: High concurrency — 50 parallel requests
# ─────────────────────────────────────────────────────────────
print("▶ Scenario 7: High concurrency (50 parallel requests)...")
 
import threading
import time
 
concurrency_results = []
lock = threading.Lock()
 
def send_concurrent(thread_id):
    trace  = f"trace-concurrent-{new_id()}"
    eid    = new_id()
    clock  = {f"svc-{thread_id}": 1}
    event  = {
        "eventId":       eid,
        "traceId":       trace,
        "serviceId":     f"svc-{thread_id}",
        "eventType":     "SEND",
        "endpoint":      f"POST /svc-{thread_id}/action",
        "vectorClock":   clock,
        "wallClockTime": now(),
        "parentEventId": None
    }
    try:
        r = requests.post(f"{BASE_URL}/api/events", headers=HEADERS, json=event, timeout=5)
        with lock:
            concurrency_results.append(r.status_code == 200)
    except Exception as e:
        with lock:
            concurrency_results.append(False)
 
start   = time.time()
threads = [threading.Thread(target=send_concurrent, args=(i,)) for i in range(50)]
for t in threads: t.start()
for t in threads: t.join()
elapsed = time.time() - start
 
success = sum(concurrency_results)
results["scenario_7_concurrency"] = {
    "threads":      50,
    "successful":   success,
    "elapsed_ms":   round(elapsed * 1000),
    "passed":       success == 50
}
print(f"   50 parallel requests | Success: {success}/50 | Time: {round(elapsed*1000)}ms | {'✅ PASS' if success == 50 else '❌ FAIL'}")
 
# ─────────────────────────────────────────────────────────────
# Final Summary
# ─────────────────────────────────────────────────────────────
print("")
print("======================================================")
print("  Final Stats from Collector")
print("======================================================")
stats = get_stats()
print(f"  Total events    : {stats.get('totalEvents', 0)}")
print(f"  Total violations: {stats.get('totalViolations', 0)}")
print(f"  Active traces   : {stats.get('activeTraces', 0)}")
 
print("")
print("======================================================")
print("  Stress Test Results")
print("======================================================")
passed = 0
failed = 0
for name, result in results.items():
    status = "✅ PASS" if result["passed"] else "❌ FAIL"
    if result["passed"]:
        passed += 1
    else:
        failed += 1
    print(f"  {status} — {name.replace('_', ' ').title()}")
 
print("")
print(f"  Passed: {passed}/7 | Failed: {failed}/7")
if failed == 0:
    print("  🎉 ALL STRESS TESTS PASSED")
else:
    print("  ⚠️  SOME TESTS FAILED — check output above")
print("======================================================")
EOF
