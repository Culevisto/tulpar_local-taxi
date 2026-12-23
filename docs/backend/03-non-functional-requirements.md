# 03 — Non-Functional Requirements

- **Performance [ASSUMPTION]:** REST p95 `< 200ms` (standard CRUD), `< 500ms` (pricing quote incl. FastAPI/OSRM), STOMP telemetry broadcast p95 `< 300ms`.
- **Scalability [CONFIRMED]:** Sustain `500` online drivers publishing GPS every `3s` (~167 telemetry msgs/sec), `100` concurrent active trips, and `20` order creations/min on a single 4 vCPU / 8 GB RAM Docker host.
- **Availability & Degradation [ASSUMPTION]:** `99.5%` target uptime; Resilience4j circuit breaker + Strategy fallback (`TomTom -> HistoricalProfile -> Synthetic`) for traffic/routing; zero unhandled 500s on external API failures.
- **Data Integrity [CONFIRMED]:** PostgreSQL ACID transactions for dispatch assignment, state transitions, and financial ledger; partial unique indexes (`ux_trips_active_commuter`, `ux_trips_active_driver`, `ux_offers_pending_driver`); integer minor units (`BIGINT` tyiyn) only; Flyway-only DDL (`ddl-auto=validate`).
- **Security [CONFIRMED]:** Dual Spring Security chains (`tulpar-client` vs `tulpar-crm` audiences & CORS), HMAC-SHA256 hashed OTPs, SHA-256 hashed refresh/share tokens, Argon2id/BCrypt staff passwords, Bucket4j rate limiting, RFC 7807 errors with zero stack traces, secrets via environment variables only.
- **Observability [CONFIRMED]:** Structured JSON logs (`logstash-logback-encoder`) with `traceId`/`requestId` and sensitive field redaction, Actuator health/liveness/readiness probes, Micrometer Prometheus metrics (`/actuator/prometheus`).
- **Recoverability [ASSUMPTION]:** Automated `pg_dump -Fc` backup & `pg_restore` runbook (`RPO 24h`, `RTO 30m`).
