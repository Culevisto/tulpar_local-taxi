# 16 — Technical Risks, Decisions & ADRs

## Risk Register
- **RISK-01 (TomTom Bishkek coverage / quota):** Mitigated by `TomTom -> HistoricalProfile -> Synthetic` fallback chain, `60–120s` caches, and explicit `trafficSource` field (`docs/backend/00-discovery.md`).
- **RISK-02 (Telemetry DB bloat):** Mitigated by `FILLFACTOR=70` on `driver_profiles` and writing `trip_telemetry_points` only during active `IN_PROGRESS` trips with 90-day batch pruning.
- **RISK-03 (Dispatch concurrency races):** Mitigated by consistent lock ordering (`trips FOR UPDATE -> dispatch_offers FOR UPDATE`), `@Version`, and partial unique indexes (`ux_trips_active_driver`, `ux_offers_pending_driver`).
- **RISK-04 (GPS jitter false 50% lockout):** Mitigated by filtering `accuracyMeters > 100`, steps `< 3m`, speed `> 160 km/h`, and integer check `covered_distance_meters * 2 >= planned_distance_meters`.
- **RISK-05 (Client/backend contract drift):** Mitigated by frozen `docs/api/API_CONTRACT_v1.md` and Springdoc OpenAPI verification.
- **RISK-06 (Legacy `index.html` untouched):** `tulpar-platform/frontend-map/index.html` remains untouched and legacy changes are documented in `docs/backend/api-changes.md`.

## Architecture Decision Records (ADRs)
- **ADR-001:** Spring Boot Modular Monolith + Narrow FastAPI Companion.
- **ADR-002:** No Redis or Kafka in MVP; PostgreSQL/PostGIS + Caffeine + Bucket4j + Spring simple STOMP broker.
- **ADR-003:** Pessimistic Row Locks + Partial Unique Indexes for Sequential Dispatch.
- **ADR-004:** Active-Trip-Only `trip_telemetry_points` + `FILLFACTOR=70` on `driver_profiles`.
- **ADR-005:** Integer Minor Units (`BIGINT` KGS Tyiyn) + Basis Points Commission (`HALF_UP`).
- **ADR-006:** Separate JWT Audiences (`tulpar-client` vs `tulpar-crm`) & Security Filter Chains.
