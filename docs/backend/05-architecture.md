# 05 — Architecture

- **Architectural Style:** Java 21 + Spring Boot Modular Monolith (`tulpar-platform/backend-java`) + Python 3.12+ FastAPI Stateless Pricing & Traffic Companion (`tulpar-platform/ml-simulator-python`).
- **Why Modular Monolith + Narrow FastAPI Boundary:** Preserves single-database ACID guarantees across dispatch locking, active-trip uniqueness, and financial ledger writes, while isolating OSRM/TomTom/ML pricing heuristics behind `POST http://ml-simulator-python:8000/internal/v1/pricing/calculate`.
- **No Redis, No Kafka:** Single-host MVP scale (`500` drivers / `100` active trips) is served cleanly by PostgreSQL 16 + PostGIS 3.4, Caffeine + Bucket4j in-memory caches, Spring `ApplicationEventPublisher`, and Spring's built-in STOMP broker (`ADR-002`).
- **13 Modules (`kg.tulpar.<module>`):** `common`, `identity`, `notification`, `geo`, `organization`, `driver`, `pricing`, `trip`, `payment`, `rating`, `sharing`, `analytics`, `admin`.
- **Layering Inside Each Module:**
  - `api/` — thin REST/STOMP controllers, `@Valid` DTO records, OpenAPI annotations; never accesses repositories or business math.
  - `application/` — `@Transactional` use cases, authorization ownership checks, idempotency, event publication, DTO mapping.
  - `domain/` — entities, value objects, State Pattern, Strategy interfaces, domain exceptions; zero Spring Web imports.
  - `infrastructure/` — JPA/JDBC repositories, external HTTP clients (`FastAPI`, `TomTom`, `OSRM`), gateway adapters.
- **Enforcement:** Automated `ArchUnit` tests (`ModuleArchitectureTest`) block cross-module repository imports, controller-to-repository calls, and web dependencies in `domain/`.
