# Attributions

This project includes source code and functionality built on the following open source libraries and tools.
All third-party components are used under their respective licenses.

- **ASM** — Bytecode manipulation and Java agent instrumentation.
  - `org.ow2.asm:asm`
  - `org.ow2.asm:asm-commons`
  - `org.ow2.asm:asm-util`
- **Spring Boot** — Application framework for the collector and dashboard.
- **Jackson** — JSON serialization and deserialization.
- **OkHttp** — HTTP client used by the demo and instrumentation targets.
- **SLF4J** — Logging API.
- **Logback** — Logging implementation.
- **JUnit Jupiter** — Unit testing framework.
- **Mockito** — Mocking support in tests.
- **Testcontainers** — Containerized integration testing.

## External concepts and algorithms

- **Vector clocks** — Used to track happened-before relationships in distributed systems.
- **Kahn's algorithm** — Used to perform topological sorting and detect causal violations.
