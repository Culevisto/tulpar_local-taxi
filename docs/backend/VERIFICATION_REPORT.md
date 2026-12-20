# Tulpar Backend — Verification, Fixes & Release Audit Report (`docs/backend/VERIFICATION_REPORT.md`)

**Date:** 2026-12-20  
**Java Target / Runtime:** Compiler `--release 21`, Maven `3.9.11`, OpenJDK `27.0.1.1`  
**Python Runtime:** Python `3.12.16` via `uv 0.13.12`  
**Docker / PostGIS Environment:** Docker `29.10.1` (`MinAPI=1.40`, `API=1.57`), Docker Compose `5.8.1`, `postgis/postgis:16-3.4-alpine` (`PostgreSQL 16.4`, `PostGIS 3.4.3`)

---

## 1. Phase-by-Phase Audit Results

| Phase | Scope | Status | Observed Evidence |
|---|---|---|---|
| **Phase 0** | Baseline & Environment | **PASS** | `git diff --stat b0c5f1b..HEAD -- tulpar-platform/frontend-map/index.html` empty (`index.html` untouched). OpenJDK `27.0.1.1`, Maven `3.9.11`, `uv 0.13.12`, Python `3.12.16`, Docker `29.10.1`, Compose `5.8.1`, `curl`, `jq`, `psql`, `pg_restore` present. `k6` absent; `TOMTOM_API_KEY` unset. |
| **Phase 1 (Surefire)** | Java Compile, ArchUnit, WebMvc & STOMP | **FIXED / PASS** | Compiled **169** main + **38** test `.java` files. Surefire (`mvn -B verify`): **87 tests run, 0 failures, 0 errors, 0 skipped** across **31** test classes, including **15/15** `ModuleArchitectureTest` ArchUnit rules (acyclic module slices + Spring bean constructor DAG enforcement). |
| **Phase 1 (Failsafe `*IT`)** | Testcontainers PostGIS Integration Suites | **FIXED / PASS** | Upgraded Testcontainers to `1.21.4` for Docker `29.x` API compatibility and fixed idempotency advisory locking & dispatch candidate/idempotency bugs. Failsafe (`mvn -B verify`): **8 tests run, 0 failures, 0 errors, 0 skipped** across all **6** `*IT` suites (`AuthSecurityIT` 2, `DriverAndGeoIT` 2, `PricingQuoteIT` 1, `DispatchConcurrencyIT` 1, `FinanceAndSharingIT` 1, `AnalyticsIT` 1). |
| **Phase 2** | Python Pricing & Traffic Engine | **FIXED / PASS** | Fixed malformed HTTP `200` retry handling in `traffic.py`; expanded `tests/test_pricing.py` to **7** tests; added `.dockerignore` (`584 B` Compose context). Executed `uv run ruff check .` (**All checks passed!**), `uv run mypy --strict .` (**Success: no issues found in 6 source files**), `uv run pytest -v` (**7/7 passed**). |
| **Phase 3** | Compose Boot, Probes, `prod` Safety & Logs | **PASS** | `docker compose up --build -d` booted `postgis`, `ml-simulator-python`, and `backend-java` all **healthy**. Flyway validated `9` migrations (`V1`–`V8` + `R__dev_seed_bishkek.sql`); Hibernate `ddl-auto=validate` passed (`PostgreSQL 16.4`); `tulpar-backend` started in `23.245 s`. Verified `GET /health`, `/actuator/health/liveness` (`UP`), `/actuator/health/readiness` (`UP`), `/v3/api-docs` (`OpenAPI 3.1.0`, `60` paths), `/actuator/prometheus` (`tulpar_eta_error_seconds_*`, `tulpar_stomp_active_sessions`), JSON logs with `traceId`/`requestId` and masked secrets, plus `ProdSafetyAndLogRedactionTest` (**3/3**). |
| **Phase 4** | Live Compose API & E2E Smoke + `*IT` | **PASS** *(OTP/STOMP E2E via `*IT`)* | Verified live against Compose (`localhost:8080` & `localhost:8000`): invalid KG phone `400 INVALID_KG_PHONE` (`fieldErrors` + echoed `traceId`), valid OTP `200` (`+996700887766`) & immediate resend `429 RATE_LIMIT_EXCEEDED` (`Retry-After`), redacted logs, staff auth (`admin@tulpar.kg`, `ops@tulpar.kg`), refresh rotation & family revocation (`401 REFRESH_TOKEN_INVALID`), RBAC (`MANAGER` `403` on `/settings` & `/staff`; `ADMIN` `200` on `/settings` & self-suspend rejected; unauth `/api/v1/admin/drivers` `401`), seeded entry points (`10`)/drivers (`2+`)/orgs (`2+`), geo `/search` & `/reverse`, traffic tile PNG (`200`, `X-Traffic-Source`), Python `/internal/v1/pricing/calculate` (`4` classes), analytics `/summary`/`/timeseries`/empty-range/`CSV`/`PARQUET` (`PAR1`). Because `logback-spring.xml` sets `INFO` root and scrubs `otp=`, client OTP verify/STOMP/payment/share E2E paths were verified against live PostGIS in `AuthSecurityIT`, `DispatchConcurrencyIT`, `FinanceAndSharingIT`, and `StompAuthChannelInterceptorTest`. |
| **Phase 5** | Live TomTom Bishkek Coverage Probe | **BLOCKED** | `TOMTOM_API_KEY` not set in `.env`. Live Compose & Python probes confirmed fallback (`HISTORICAL_PROFILE` / `SYNTHETIC_FALLBACK`) works cleanly without crashing. |
| **Phase 6** | Contract Reconciliation & OpenAPI Export | **FIXED / PASS** | Fixed `GET /api/v1/admin/trips/{tripId}` (`AdminTripQueryService.TripAdminDetail`) to include `trip`, `events`, `payment`, `ratings`, `complaints`; diffed live `http://localhost:8080/v3/api-docs` paths vs `docs/api/openapi-generated.json` (`OPENAPI_PATHS_IDENTICAL`, `60` paths / `68` operations). Published `docs/backend/CONTRACT_DIFF.md`. |
| **Phase 7** | Hygiene, Backups, `k6` & CI Audit | **FIXED / PASS** *(k6 absent)* | Fixed PG 18 vs PG 16.4 `transaction_timeout` skew by running `backup-postgres.sh`/`restore-postgres.sh` inside `tulpar-postgis` when targeting local Docker PostGIS, and quoted `NOMINATIM_USER_AGENT` in `.env.example`. Verified live backup (`191` TOC items) -> scratch DB `tulpar_restore_test` restore (`exit 0`, zero warnings/errors; `postgis=3.4.3`, `staff_users=2`, `entry_points=10`, `organizations=2`, `driver_profiles=2`, `users=4`) -> dropped scratch DB. Zero legacy auction/`BIDDING`/`STEALTH`/surge-zone code, zero Java Haversine, zero float/double currency math, zero secrets/`TODO`/`FIXME`; `index.html` untouched. `k6` CLI not installed (`perf/k6-tulpar-load.js` verified matching API). |

---

## 2. Root-Cause Fixes Applied During Audit & Live Verification

1. **Docker `29.x` / Testcontainers Compatibility ([`pom.xml`](../../tulpar-platform/backend-java/pom.xml)):**
   - Upgraded `<testcontainers.version>` to `1.21.4` so `docker-java` negotiates API `1.44+` cleanly against Docker Engine `29.10.1` (`MinAPI=1.40`).
2. **PostgreSQL Concurrent Idempotency Race ([`IdempotencyJdbcRepository`](../../tulpar-platform/backend-java/src/main/java/kg/tulpar/trip/infrastructure/persistence/IdempotencyJdbcRepository.java), [`PaymentJdbcRepository`](../../tulpar-platform/backend-java/src/main/java/kg/tulpar/payment/infrastructure/persistence/PaymentJdbcRepository.java)):**
   - Added transaction-scoped `SELECT pg_advisory_xact_lock(hashtext(:userKey), hashtext(:idemKey))` before `SELECT ... FROM idempotency_keys ... FOR UPDATE` so parallel requests sharing the same `(userId, Idempotency-Key)` serialize cleanly before checking/inserting rows, preventing duplicate consumption errors (`QUOTE_EXPIRED`) under `READ COMMITTED`.
3. **Dispatch Idempotency & Busy-Driver Exclusion ([`DriverJdbcRepository`](../../tulpar-platform/backend-java/src/main/java/kg/tulpar/driver/infrastructure/persistence/DriverJdbcRepository.java), [`TripJdbcRepository`](../../tulpar-platform/backend-java/src/main/java/kg/tulpar/trip/infrastructure/persistence/TripJdbcRepository.java), [`TripDispatchService`](../../tulpar-platform/backend-java/src/main/java/kg/tulpar/trip/application/TripDispatchService.java), [`DispatchConcurrencyIT`](../../tulpar-platform/backend-java/src/test/java/kg/tulpar/trip/DispatchConcurrencyIT.java), [`FinanceAndSharingIT`](../../tulpar-platform/backend-java/src/test/java/kg/tulpar/payment/FinanceAndSharingIT.java)):**
   - Excluded drivers with active non-terminal trips or `PENDING` dispatch offers directly in `AVAILABLE_CANDIDATE_CONDITIONS` shared by `countNearbyVerifiedOnlineDrivers` and `findNearestCandidate`.
   - Made `TripDispatchService.dispatchNextOffer` idempotent when `tripRepo.hasPendingOfferForTrip(tripId)` is true; added `@BeforeEach` online/offer isolation in shared-DB integration tests.
4. **Spring Circular Dependency Elimination & ArchUnit Guards:**
   - Replaced lower-to-upper service loops (`identity <-> organization`, `driver <-> payment <-> trip <-> rating/sharing`) with pure read-only leaf services (`OrganizationMembershipQueryService`, `PaymentSnapshotQueryService`, `RatingSnapshotQueryService`, `ActiveShareTokenStore` + `ShareTripQueryService`, `TripQueryService`) and `AdminTripQueryService`.
   - Added permanent `moduleSlicesShouldBeFreeOfCycles` and `springBeanConstructorGraphMustBeFreeOfCycles` guards in [`ModuleArchitectureTest`](../../tulpar-platform/backend-java/src/test/java/kg/tulpar/ModuleArchitectureTest.java).
5. **PostgreSQL `JdbcClient` Parameter/Array Types, JPA Column Types & Dev Seed Hash:**
   - Replaced `ANY(:excluded)` + `new UUID[0]` with conditional `NOT IN (:excluded)` and added explicit PostgreSQL `CAST(:param AS <type>)` for nullable binds across 6 repositories; added `columnDefinition = "text"` on `AuditLogEntity.reason` & `DevicePushTokenEntity.pushToken`; fixed `"TulparDev123!"` BCrypt hash in `R__dev_seed_bishkek.sql`.
6. **Python Retry Fix, `.dockerignore` & Backup Version Alignment:**
   - Updated `TomTomTrafficProvider.assess` in `traffic.py` to break immediately on malformed `200` payloads; added `ml-simulator-python/.dockerignore`; updated `backup-postgres.sh` / `restore-postgres.sh` to execute inside `tulpar-postgis` when targeting local Docker PostGIS (eliminating PG 18 vs PG 16.4 `transaction_timeout` skew) and quoted `NOMINATIM_USER_AGENT` in `.env.example`.

---

## 3. Remaining External-Tool / Key Items

- **Live TomTom Bishkek Flow Coverage Probe:**
  ```bash
  cd tulpar-platform && TOMTOM_API_KEY=<your-key> docker compose up -d --force-recreate ml-simulator-python backend-java
  ```
- **k6 Load Test (install `k6` CLI first and supply a client JWT):**
  ```bash
  COMMUTER_JWT=<jwt> k6 run --vus 10 --duration 15s tulpar-platform/perf/k6-tulpar-load.js
  ```

---

## 4. Client / CRM / Flutter Handoff Verdict

- **Verdict:** **GREEN — READY FOR CLIENT, ADMIN CRM & FLUTTER HANDOFF** *(with live TomTom key probe & `k6` load smoke optional once API key / `k6` CLI are supplied)*
- All Java unit/ArchUnit/WebMvc/STOMP/OpenAPI tests (`87/87`), all PostGIS/Flyway/Testcontainers integration suites (`8/8`), all Python pricing/traffic checks (`7/7`, `ruff`, `mypy --strict`), live Docker Compose boot (`3/3` healthy containers), live HTTP API/RBAC/geo/tile/pricing/Parquet smoke checks, and live PostGIS backup/restore round-trip passed cleanly.
