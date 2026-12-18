# 14 — Testing Strategy

- **Unit Tests (JUnit 5 / Pytest):** Phone normalization & KG prefix allowlist, OTP HMAC hashing/expiry/attempts, Trip State Machine (all valid/invalid edges), 50% cancellation boundary (`49.9%` allowed vs `50.0%` rejected), `Money` integer `HALF_UP` commission rounding, FastAPI versioned pricing & `TomTom -> Historical -> Synthetic` fallback chain.
- **Architecture Tests (`ArchUnit`):** `ModuleArchitectureTest` enforces 13-module isolation (zero cross-module repository imports, controllers never access repositories, `domain` has no Spring Web annotations).
- **Integration Tests (`@SpringBootTest` + Testcontainers `postgis/postgis:16-3.4`):** Clean Flyway `V1–V8` migration, PostGIS `ST_DWithin` ordering, partial unique indexes (`ux_trips_active_commuter`, `ux_trips_active_driver`, `ux_offers_pending_driver`).
- **Concurrency & Idempotency Tests (`ExecutorService` + `CountDownLatch`):**
  - 10 concurrent `POST /api/v1/trips` with identical `Idempotency-Key` -> 1 row created, 10 identical `201` responses.
  - 5 concurrent `POST /api/v1/trips/{tripId}/offers/{offerId}/accept` or accept/timeout race -> strictly 1 winner, all others `409`.
- **Security, API & STOMP Tests:** RFC 7807 format, role matrix (`403` for `MANAGER` on `/settings`/`/staff`, cross-audience token rejection), refresh token reuse family revocation, OTP `429` cooldown, Share Trip zero-PII & post-completion redaction, STOMP subscription authorization.
- **Contract & Load Tests:** Spring <-> FastAPI JSON contract test + `perf/k6-tulpar-load.js` (`500` drivers + `20 orders/min`, `p95 < 200ms`, `< 0.5%` error rate).
