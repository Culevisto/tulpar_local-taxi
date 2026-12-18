# 15 — Implementation Roadmap (`M1 -> M9`)

| Milestone | Scope | Gate Verification |
|---|---|---|
| `M1` | Phase 0 docs, PostGIS Docker Compose, `.env.example`, Flyway `V1`, `common` module (RFC 7807, `Money`, `GeoPoint`, `PhoneNumber`, cursor pagination), OpenAPI 3, ArchUnit skeleton, Actuator/JSON log redaction, GitHub Actions CI | Maven compile + unit/ArchUnit/RFC 7807 tests green; Python tools verified; `index.html` untouched |
| `M2` | `identity` + `notification` + `admin` auth (`Phone+OTP`, `tulpar-client`/`tulpar-crm` JWT, rotating refresh tokens, Bucket4j, Staff login, `@AuditedAction` AOP, push tokens) | Security & token rotation tests green |
| `M3` | `driver` onboarding/verification (`womenVerified`), `geo` PostGIS `EntryPoint` CRUD/nearby, `/geo/search` & `/geo/reverse` proxy | Geo/driver validation & RBAC tests green |
| `M4` | FastAPI pricing engine (`TomTom -> Historical -> Synthetic` + OSRM), Java `PriceQuote` lock (`5m` TTL), `/traffic/tiles/{z}/{x}/{y}.png` proxy | `ruff`, `mypy --strict`, `pytest`, Spring <-> FastAPI contract test green |
| `M5` | `trip` State Machine, `SINGLE` & `B2B_BATCH` (`Idempotency-Key`), sequential `20s` dispatch, race-safe locking, 50% cancellation guard + CRM `force-cancel` | State machine, 49.9% vs 50.0% boundary, concurrency & idempotency tests green |
| `M6` | Authenticated STOMP (`/app/driver/telemetry`, `/user/queue/driver/offers`, `/user/queue/trips/{tripId}`), server distance tracking, `GET /api/v1/trips/active` resync | STOMP auth & telemetry accumulation tests green |
| `M7` | `payment` (`CASH` + `MOCK_QR` + append-only `3%` ledger), `organization` CRUD + B2B invoices, `rating` & `complaints` + user block, `sharing` (`/track/{token}` & `/topic/track/{token}`) | Ledger math, duplicate rating, Share Trip zero-PII/redaction tests green |
| `M8` | `analytics` views (`V8`), CRM KPI/timeseries, CSV & Parquet streaming export, `ADMIN`-only settings & staff CRUD | Export & `ADMIN` vs `MANAGER` RBAC tests green |
| `M9` | Hardening, `perf/k6-tulpar-load.js`, DB backup/restore scripts, OpenAPI diff vs `API_CONTRACT_v1.md`, `docs/backend/FINAL_REPORT.md` | Full test suites, ArchUnit, OpenAPI check, zero undocumented TODOs |
