# Tulpar Backend — Verification, Fixes & Release Audit Report (`docs/backend/VERIFICATION_REPORT.md`)

**Date:** 2026-12-21  
**Java Target / Runtime:** Compiler `--release 21`, Maven `3.9.11`, OpenJDK `27.0.1.1`  
**Python Runtime:** Python `3.12.16` via `uv`  
**Docker / PostGIS Environment:** Docker Compose stack with `postgis/postgis:16-3.4-alpine` (`PostgreSQL 16.4`, `PostGIS 3.4.3`) and `testcontainers` `1.21.4`

---

## 1. Phase-by-Phase Audit Results

| Scope | Status | Observed Evidence |
|---|---|---|
| **Baseline & Legacy Guardrails** | **PASS** | `git diff --exit-code tulpar-platform/frontend-map/index.html` passed (`0` diffs; legacy prototype untouched). Zero references to bidding/auction/`BIDDING`, counter-offers, `STEALTH`/invisible/way-home modes, or surge zones; zero Java `Math.sin`/`Math.cos`/`atan2` Haversine calls; integer `Money` minor units (`BIGINT` tyiyn) enforced; zero hardcoded secrets or unresolved `TODO`/`FIXME` items. |
| **Java Compile, ArchUnit, WebMvc & STOMP (`mvn -B verify` Surefire)** | **FIXED / PASS** | Compiled **209** main `.java` files (`16,338` LOC) and **40** test `.java` files. Surefire: **98 tests run, 0 failures, 0 errors, 0 skipped** across **32** test classes, including **18/18** `ModuleArchitectureTest` ArchUnit rules (`moduleSlicesShouldBeFreeOfCycles`, `springBeanConstructorGraphMustBeFreeOfCycles`, strict module DAG, no controller repository bypass, no Haversine, no float/double currency), `TripNotificationListenerTest` (**3/3**), `SecurityRbacWebMvcTest` (**5/5**), `OpenApiContractGenerationTest` (**1/1**), and `ProdSafetyAndLogRedactionTest` (**4/4**). |
| **PostGIS Testcontainers (`mvn -B verify` Failsafe `*IT`)** | **FIXED / PASS** | Failsafe against `postgis/postgis:16-3.4-alpine`: **13 tests run, 0 failures, 0 errors, 0 skipped** across all **7** `*IT` classes (`AuthSecurityIT` **4**, `DriverAndGeoIT` **2**, `PricingQuoteIT` **1**, `DispatchConcurrencyIT` **2**, `FinanceAndSharingIT` **2**, `AnalyticsIT` **1**, `FullContextStartupIT` **1**). |
| **Python Pricing & Traffic Engine (`tulpar-platform/ml-simulator-python/`)** | **FIXED / PASS** | Fixed malformed HTTP 200 payload retry bug, `?key=` exception redaction & thread-safe circuit breaker (`threading.Lock`) in `traffic.py`/`routing.py`, tightened upstream timeouts, non-root `tulpar` user in `Dockerfile`, FastAPI lifespan client cleanup in `main.py`, and `.dockerignore`. Executed `uv run ruff check .` (**All checks passed!**), `uv run mypy --strict .` (**Success: no issues found in 6 source files**), and `uv run pytest -v` (**9/9 passed**). |
| **Docker Compose Boot, Probes, Security & `prod` Safety** | **FIXED / PASS** | `docker compose up --build -d --wait`: `tulpar-postgis`, `tulpar-ml-pricing`, and `tulpar-backend` all **`healthy`**. Both `tulpar-backend` and `tulpar-ml-pricing` run as `uid=100(tulpar)`. Flyway `V1`–`V8` + `R__dev_seed_bishkek.sql` & Hibernate `ddl-auto=validate` clean on PostgreSQL `16.4`. Verified `GET http://localhost:8000/health` (`200`), `/actuator/health/liveness` (`UP`), `/actuator/health/readiness` (`UP`), `/v3/api-docs` (`OpenAPI 3.1.0`, `60` paths / `69` operations), `/actuator/prometheus` restricted to `tulpar-crm` `ADMIN` role (`401` unauthenticated, `403` `COMMUTER`/`MANAGER`, `200` `ADMIN`), `server.forward-headers-strategy: framework` for proxy IP rate-limiting, JSON logs with `traceId`/`requestId` & zero secret leaks, and `ProdSafetyAndLogRedactionTest`. |
| **Live Compose End-to-End REST & WebSocket STOMP Smoke** | **FIXED / PASS** | Verified live end-to-end across HTTP + raw RFC 6455 WebSocket STOMP `/ws`: invalid KG phone `400 INVALID_KG_PHONE`, OTP normalization & `429 RATE_LIMIT_EXCEEDED`, `dev` OTP verify (`123456`), refresh rotation & replay family revocation (`401 REFRESH_TOKEN_INVALID`), `ADMIN`/`MANAGER` RBAC & admin self-suspend guard, entry points/geo/Nominatim reverse & traffic PNG tile (`z=13`), pricing quote rules (`SINGLE`, `B2B_BATCH` org guard, `womenOnly` guard), `Idempotency-Key` replay/`409 IDEMPOTENCY_CONFLICT`/`409 ACTIVE_TRIP_ALREADY_EXISTS`, unauthorized STOMP `ERROR`, live driver STOMP `DISPATCH_OFFER` + accept, live Share Trip zero-PII + STOMP `/topic/track/{token}` + telemetry >=50% cancel rejection (`409 TRIP_CANCELLATION_THRESHOLD_EXCEEDED`) + post-completion redaction + `DELETE .../share` `410`, `<50%` cancel, `CASH` commission debit & ledger, `MOCK_QR` + `QR_TRIP_CREDIT`, mutual ratings & duplicate guard, CRM force-cancel + `AdminTripDetail` + complaint resolution, 3-stop `B2B_BATCH` intermediate stop complete & `organization_invoices`, user block + lockout, filtered & cursor-paginated `GET /api/v1/admin/audit-logs`, analytics summary/timeseries/empty-range/CSV & Trips/Telemetry `PAR1` Parquet exports. |
| **Live TomTom Bishkek Coverage Probe** | **BLOCKED** | `TOMTOM_API_KEY` is unset (`EMPTY`) in local `tulpar-platform/.env`. Fallback to `HISTORICAL_PROFILE` / `SYNTHETIC_FALLBACK` verified end-to-end without crashes or key leakage. |
| **Backup/Restore & `k6` Load Test** | **FIXED / PASS** *(`k6` absent)* | Executed `tulpar-platform/scripts/backup-postgres.sh` (`tulpar_20261221T140959Z.dump`, `84,953` bytes, `181` TOC entries) -> validated via `pg_restore -l` -> restored via `POSTGRES_DB=tulpar_restore_verify ./scripts/restore-postgres.sh` (`postgis 3.4.3`, `staff=2`, `entry_points=10`, `users=5`, `drivers=2`) -> dropped scratch DB & deleted dump. Live `pg_class.reloptions` (`{fillfactor=70}`), partial unique indexes (`ux_trips_active_commuter`, `ux_trips_active_driver`, `ux_offers_pending_driver`), and `v_trip_analytics`/`v_ml_eta_training_features` confirmed. `k6` CLI not installed (`which k6` empty). |

---

## 2. Architecture Decomposition & Critical Fixes Applied

1. **Eliminated Spring Bean Cycles & God-Classes (SOLID / ArchUnit):**
   - Split monolithic services and JDBC repositories into cohesive, single-responsibility adapters (`TripJdbcRepository` `401` lines, `TripStopJdbcRepository` `145`, `DispatchOfferJdbcRepository` `188`, `TripTelemetryJdbcRepository` `160`; `DriverJdbcRepository` `298`, `DriverVehicleJdbcRepository` `82`, `DriverDispatchJdbcRepository` `132`; `CashPaymentService` `115`, `QrPaymentService` `195`, `DriverLedgerQueryService` `51`, OCP `TripCompletionSettlementStrategy` strategies; `SystemSettingsService` `216`, `StaffManagementService` `111`, `AuditLogQueryService` `68`, `UserModerationService` `49`, `@Transactional @AuditedAction` CRM facades; `AdminTripQueryService` `53`; `GeocodingProxyAdapter` `131` delegating to `NominatimGeocodingProvider` / `TomTomGeocodingProvider`).
   - Changed `SecurityConfig.passwordEncoder()` to `static @Bean` so `SecurityConfig <-> StaffAttemptTxHelper` circular initialization cannot occur.
   - Added permanent `moduleSlicesShouldBeFreeOfCycles` and `springBeanConstructorGraphMustBeFreeOfCycles` rules in [`ModuleArchitectureTest`](../../tulpar-platform/backend-java/src/test/java/kg/tulpar/ModuleArchitectureTest.java).
2. **PostgreSQL Untyped Null JPQL Bug (`GET /api/v1/admin/audit-logs` 500):**
   - Replaced `(:param is null or ...)` JPQL clauses in [`AuditLogJpaRepository`](../../tulpar-platform/backend-java/src/main/java/kg/tulpar/admin/infrastructure/persistence/AuditLogJpaRepository.java) with `JpaSpecificationExecutor` dynamic predicates in [`AuditLogQueryService`](../../tulpar-platform/backend-java/src/main/java/kg/tulpar/admin/application/AuditLogQueryService.java), verified in `FullContextStartupIT` and live Compose (unfiltered, filtered, and cursor-paginated).
3. **PostgreSQL `float4 -> Double` Mapping Bug (`GET /api/v1/admin/analytics/export?dataset=TELEMETRY`):**
   - Fixed `AnalyticsJdbcRepository.fetchTelemetryForExport` using `nullableDouble(ResultSet, String)` (`Number::doubleValue`) so PostgreSQL `REAL` (`float4`) columns (`heading`, `speed_kmh`, `accuracy_m`) convert cleanly without `PSQLException`, verified in `AnalyticsIT` and live CSV/Parquet export.
4. **Transactions, Concurrency, STOMP Security & Cache Safety:**
   - Moved FastAPI pricing calls (`PricingService` via `PricingLookupTxHelper`) and SMS delivery (`AuthService`) outside DB transactions.
   - Fixed `TelemetryIngestionService` lock acquisition order (`trips FOR UPDATE` before `driver_profiles`), bounded dedup cache (Caffeine 15m / 10k max), and server-clamped `recordedAt`.
   - Enforced `SubjectStatusValidator` & `DriverAvailabilityPort.isVerifiedActive` on STOMP `SUBSCRIBE`/`SEND` in `StompAuthChannelInterceptor`.
   - Deferred `SystemSettingsService` cache eviction until `TransactionSynchronizationManager.afterCommit()` (verified on rollback in `FullContextStartupIT`).
   - Added `dev`-only `tulpar.security.dev-static-otp=123456` in `application-dev.yml` + `OtpHasher` (strictly rejected on `prod` startup) so local/mobile/Swagger developers can sign in cleanly without exposing OTPs in logs.
   - Fixed async `MockMvc` executor wiring in `AnalyticsExportAndRbacTest` (`ConcurrentTaskExecutor(Runnable::run)`).
5. **Pre-Handoff Hardening & Notification Wiring:**
   - Added `TripAssignedEvent` + `@TransactionalEventListener(AFTER_COMMIT)` [`TripNotificationListener`](../../tulpar-platform/backend-java/src/main/java/kg/tulpar/trip/infrastructure/notification/TripNotificationListener.java) invoking `NotificationPort.notifyUser(...)` on `DispatchOfferIssuedEvent`, `TripAssignedEvent`, `TripStatusChangedEvent`, and `TripCancelledEvent` without duplicate assignment/cancellation pushes.
   - Isolated `/actuator/**` into a dedicated `@Order(2)` CRM-audience chain in [`SecurityConfig`](../../tulpar-platform/backend-java/src/main/java/kg/tulpar/identity/infrastructure/security/SecurityConfig.java) so `/actuator/health/**` stays public while `/actuator/prometheus` requires CRM `ADMIN`, and set `server.forward-headers-strategy: framework` in [`application.yml`](../../tulpar-platform/backend-java/src/main/resources/application.yml) for reverse-proxy IP rate-limiting.

---

## 3. Blocked External-Tool / Key Items

- **Live TomTom Bishkek Flow Coverage Probe:**
  ```bash
  cd tulpar-platform && TOMTOM_API_KEY=<your-key> docker compose up -d --force-recreate ml-simulator-python backend-java
  ```
- **k6 Load Test (install `k6` CLI first and supply a valid JWT):**
  ```bash
  COMMUTER_JWT=<jwt> k6 run --vus 10 --duration 15s tulpar-platform/perf/k6-tulpar-load.js
  ```

---

## 4. Client / CRM / Flutter Handoff Verdict

- **Verdict:** **GREEN — VERIFIED READY FOR REACT WEB, ADMIN CRM & FLUTTER HANDOFF**
- Java unit/ArchUnit/WebMvc/STOMP/OpenAPI tests (`98/98`), PostGIS Testcontainers integration suites (`13/13` across `7` `*IT` classes), Python pricing/traffic checks (`ruff`, `mypy --strict`, `pytest 9/9`), live Compose stack (`3/3` healthy, non-root runtime), live REST + WebSocket STOMP E2E workflow, `/actuator/prometheus` `ADMIN`-only RBAC, `NotificationPort` lifecycle wiring, OpenAPI `60`-path/`69`-operation reconciliation, and live PostGIS backup/restore passed after all final edits.
