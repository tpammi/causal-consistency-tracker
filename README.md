# Causal Consistency Tracker

> Zero-touch causal consistency tracking for distributed Java microservices.
> Detects happened-before violations using vector clocks injected via ASM bytecode instrumentation.

[![Java](https://img.shields.io/badge/Java-21-orange)](https://openjdk.org/projects/jdk/21/)
[![Maven](https://img.shields.io/badge/Build-Maven-blue)](https://maven.apache.org/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.3-brightgreen)](https://spring.io/projects/spring-boot)

> **Disclaimer:** This project is a research / proof-of-concept implementation. It is not intended for production deployment without additional engineering, security review, and operational hardening.

---

## The Problem

In distributed microservice architectures, services communicate asynchronously.
The fundamental contract of causality — **if event A caused event B, then A must be observed before B** — is routinely violated in logs, traces, and monitoring systems.

Existing observability tools (Jaeger, Zipkin, Datadog APM) track wall-clock time, but they **cannot detect causality violations** across service boundaries.

## The Solution

This library:
1. **Java Agent (ASM)** — Transparently injects `X-Vector-Clock` headers into all outgoing HTTP calls. Zero application code changes required.
2. **Causal Collector** — Receives events, builds the happened-before DAG, and raises violations using Kahn's topological sort.
3. **Timeline API** — REST endpoints expose the true causal order and violation details.

---

## Modules

| Module | Description |
|--------|-------------|
| `causal-core` | Pure Java: VectorClock, CausalEvent, CausalGraph, ViolationDetector. No Spring. |
| `causal-agent` | Java agent + ASM bytecode transformer. Attach with `-javaagent`. |
| `causal-collector` | Spring Boot 3 collector service. Runs on port 8081. |
| `causal-dashboard` | REST + HTML timeline dashboard. |
| `causal-demo` | 3-service sandbox demonstrating a live violation. |

---

## Quick Start

### 1. Build

```bash
mvn clean package -DskipTests
```

### 2. Run the Demo (in-process, no HTTP)

```bash
cd causal-demo
mvn exec:java -Dexec.mainClass=io.causal.demo.CausalDemoRunner
```

### 3. Run the Collector

```bash
cd causal-collector
mvn spring-boot:run
# Collector starts on http://localhost:8081
```

### 4. Attach the Agent to Your Service

```bash
java -javaagent:causal-agent/target/causal-agent-0.1.0-SNAPSHOT.jar=\
  collectorUrl=http://localhost:8081,serviceId=order-svc \
  -jar your-service.jar
```

---

## How It Works

### Vector Clocks

Each service maintains a per-thread vector clock — a map of `serviceId → logicalTimestamp`.

```
Order-Svc sends request:
  Increments own clock:  {order: 1}
  Injects header:        X-Vector-Clock: {"order-svc":1}

Payment-Svc receives it:
  Merges incoming clock: {order: 1} → {order: 1, payment: 0}
  Increments own clock:  {order: 1, payment: 1}
  Sends to Inventory:    X-Vector-Clock: {"order-svc":1,"payment-svc":1}

Inventory-Svc acts WITHOUT receiving Order or Payment:
  Own clock:             {inventory: 1}
  Claims Order caused it → VIOLATION DETECTED ⚡
```

### Violation Detection

The Collector runs **Kahn's topological sort** over the causal DAG. A violation is raised when:
- Event B declares Event A as its parent
- But B's vector clock has no happened-before relationship to A's clock

### ASM Instrumentation

The Java agent intercepts these call sites at class-load time (zero reflection at runtime):

| Class | Method | Action |
|-------|--------|--------|
| `okhttp3.RealCall` | `execute()`, `enqueue()` | Inject clock header |
| `RestTemplate` | `doExecute()` | Inject clock header |
| `WebClient` | `exchange()` | Inject clock header |

---

## REST API

| Endpoint | Description |
|----------|-------------|
| `POST /api/events` | Ingest a single CausalEvent |
| `POST /api/events/batch` | Ingest a batch |
| `GET /api/traces/{traceId}/order` | Get causal order for a trace |
| `GET /api/violations` | List all violations |
| `GET /api/violations/{traceId}` | Violations for a trace |
| `GET /api/stats` | Aggregate stats |

---

## Configuration

Agent arguments (comma-separated after the JAR path):

| Key | Default | Description |
|-----|---------|-------------|
| `collectorUrl` | `http://localhost:8081` | Collector URL |
| `serviceId` | `hostname-pid` | Unique service name |
| `enabled` | `true` | Toggle instrumentation |
| `debug` | `false` | Verbose ASM logging |

---

## Architecture

```
Services (instrumented)
    │  X-Vector-Clock header on every HTTP call
    ▼
Causal Collector (Spring Boot)
    ├── CausalGraph (in-memory DAG)
    ├── ViolationDetector (Kahn's algorithm)
    └── PostgreSQL / H2 (persistence)
         │
         ▼
Dashboard API → HTML Timeline
```

---

## Running Tests

```bash
mvn test                    # unit tests only
mvn test -Pintegration      # includes Testcontainers PostgreSQL tests
```

---

## Requirements

- Java 21+
- Maven 3.9+
- Docker (for Testcontainers integration tests)
- PostgreSQL 15+ (optional; H2 used by default)

## Attributions

This project uses several open source libraries and tools. See [ATTRIBUTIONS.md](./ATTRIBUTIONS.md) for a full list of third-party components and references.
