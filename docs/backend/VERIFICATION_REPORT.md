# Tulpar Backend — Verification, Fixes & Release Audit Report (`docs/backend/VERIFICATION_REPORT.md`)

**Date:** 2026-12-18  
**Baseline Commit:** `b0c5f1b0d15e730e16a9d20e2f10c0861756f944` (`b0c5f1b`)  
**Java Target / Runtime:** Compiler `--release 21`, Maven `3.9.11`, OpenJDK `27.0.1.1`  
**Python Runtime:** Python `3.12.16` via `uv 0.13.12`  
**Docker / PostGIS Environment on Host:** Docker `29.10.1`, Docker Compose `5.8.1`, `docker ps` -> `permission denied while trying to connect to the docker API at unix:///var/run/docker.sock`; local `pg_isready` -> `/run/postgresql:5432 - no response`

---

## 1. Phase-by-Phase Audit Results

| Phase | Scope | Status | Observed Evidence |
|---|---|---|---|
| **Phase 0** | Baseline & Environment | **PASS** *(Docker socket blocked)* | `git diff --stat -- tulpar-platform/frontend-map/index.html` empty (`index.html` untouched); `java`/`mvn`/`uv`/`docker`/`curl`/`jq`/`psql`/`pg_restore` present; `k6` absent; `.env` absent; `TOMTOM_API_KEY` unset; `docker ps` failed on `/var/run/docker.sock` permission denied. |
| **Phase 1 (Static + Surefire)** | Java Compile, ArchUnit & Persistence Fixes | **FIXED / PASS** | Compiled **169** main + **38** test `.java` files. Surefire (`mvn -B test`): **87 tests run, 0 failures, 0 errors, 0 skipped** across **31** test classes, including **15/15** `ModuleArchitectureTest` ArchUnit rules (with acyclic module slices & Spring bean constructor DAG enforcement). Fixed all circular Spring bean dependencies and PostgreSQL parameter/type & seed issues (Section 2). |
| **Phase 1 (Failsafe `*IT`)** | Testcontainers PostGIS Integration Suites | **BLOCKED** | `mvn -B verify` attempted all **6** `*IT` classes (`AuthSecurityIT`, `DriverAndGeoIT`, `PricingQuoteIT`, `DispatchConcurrencyIT`, `FinanceAndSharingIT`, `AnalyticsIT`) and failed with **6 errors** (`IllegalStateException: Could not find a valid Docker environment` due to `/var/run/docker.sock` permission denied). |
| **Phase 2** | Python Pricing & Traffic Engine | **FIXED / PASS** | Fixed malformed HTTP 200 retry behavior in `traffic.py`; expanded `tests/test_pricing.py` to **7** tests. Executed `uv run ruff check .` (**All checks passed!**), `uv run mypy --strict .` (**Success: no issues found in 6 source files**), `uv run pytest -v` (**7/7 passed**). |
| **Phase 3 (Non-Docker)** | `prod` Safety & JSON Log Redaction | **FIXED / PASS** | `ProdSafetyAndLogRedactionTest` (**3/3 passed**): verified `LoggingSmsGateway` throws `IllegalStateException` in `prod`, `LogstashEncoder` + `MaskingJsonGeneratorDecorator` emits `traceId`/`requestId`/`service` and masks Bearer tokens, `otpCode`, `refreshToken`, `password`, and `application-prod.yml` disables `springdoc.api-docs` & `swagger-ui`. Verified internal URL `http://ml-simulator-python:8000` in `docker-compose.yml` & `.env.example`. |
| **Phase 3 (Docker Boot)** | Live Compose Stack & Actuator Probes | **BLOCKED** | `docker compose up --build -d` and live HTTP Actuator probes cannot execute without `/var/run/docker.sock` permission. |
| **Phase 4** | Live E2E API, Auth, Dispatch & STOMP Smoke | **BLOCKED** *(Unit/WebMvc covered)* | Live stack blocked on Docker daemon. Non-Docker WebMvc/STOMP/service suites passed (`SecurityRbacWebMvcTest`, `DriverAndGeoWebMvcTest`, `TrafficTileAndPricingWebMvcTest`, `TripAndAdminTripWebMvcTest`, `M7WebMvcTest`, `AnalyticsExportAndRbacTest`, `StompAuthChannelInterceptorTest`, `TelemetryIngestionServiceTest`, `TripLifecycleAndDispatchTest`, `PaymentServiceTest`, `ShareTripAndRatingTest`). |
| **Phase 5** | Live TomTom Bishkek Coverage Probe | **BLOCKED** | `TOMTOM_API_KEY` not configured and Docker Compose stack not running; fallback behavior (`HISTORICAL_PROFILE` -> `SYNTHETIC_FALLBACK` + circuit breaker) verified in Python `pytest` and Java unit tests. |
| **Phase 6** | Contract Reconciliation & OpenAPI Export | **FIXED / PASS** | Updated `GET /api/v1/admin/trips/{tripId}` (`TripAdminDetail`) to include `trip`, `events`, `payment`, `ratings`, `complaints`. `OpenApiContractGenerationTest` exported `docs/api/openapi-generated.json` (**60 paths, 68 operations**, validated via `jq`). Documented full diff in `docs/backend/CONTRACT_DIFF.md`. |
| **Phase 7** | Hygiene, Scripts, CI & Load Test Audit | **FIXED / PASS** *(k6 & pg_restore runtime blocked)* | Confirmed `index.html` untouched; zero auction/bidding/`STEALTH`/surge-zone code; zero `Math.sin`/`cos`/`atan2` Haversine in `src/main`; zero floating-point money math bypassing `Money` / basis points; zero hardcoded secrets; zero `TODO`/`FIXME`; `bash -n` passed on `backup-postgres.sh` & `restore-postgres.sh` (added `POSTGRES_PASSWORD` -> `PGPASSWORD` forwarding); fixed `.gitignore` (`.idea/`, Python caches/venv, backups/dumps). Live `k6` (`k6` binary absent + no live server) & live `pg_dump`/`pg_restore` **BLOCKED**. |

---

## 2. Root-Cause Fixes Applied During Audit

1. **PostgreSQL `JdbcClient` Array & Nullable Parameter Inference Fixes:**
   - Replaced `AND NOT (dp.user_id = ANY(:excluded))` + `new UUID[0]` in `DriverJdbcRepository.findNearestCandidate` with conditional `AND dp.user_id NOT IN (:excluded)` when `!excluded.isEmpty()`.
   - Added explicit PostgreSQL `CAST(:param AS <type>)` across native `JdbcClient` queries in `DriverJdbcRepository`, `EntryPointJdbcRepository`, `TripJdbcRepository`, `OrganizationJdbcRepository`, `PaymentJdbcRepository`, and `RatingJdbcRepository` so typed `NULL` binds safely in PostgreSQL.
2. **JPA Column Definition Alignment (`ddl-auto=validate`):**
   - Added `columnDefinition = "text"` on `AuditLogEntity.reason` and `DevicePushTokenEntity.pushToken` to match Flyway `V2` `TEXT` columns.
3. **Dev Seed Credentials (`R__dev_seed_bishkek.sql`):**
   - Updated the dev staff seed BCrypt hash to match `"TulparDev123!"` (`BCryptPasswordEncoder(12)` hash).
4. **CRM Trip Detail & Acyclic Bean Graph Refactor (`GET /api/v1/admin/trips/{tripId}`):**
   - Broke all Spring circular bean dependencies cleanly without `@Lazy` or `allow-circular-references` by extracting zero-cycle read-only query services ([`OrganizationMembershipQueryService`](../../tulpar-platform/backend-java/src/main/java/kg/tulpar/organization/application/OrganizationMembershipQueryService.java), [`PaymentSnapshotQueryService`](../../tulpar-platform/backend-java/src/main/java/kg/tulpar/payment/application/PaymentSnapshotQueryService.java), [`RatingSnapshotQueryService`](../../tulpar-platform/backend-java/src/main/java/kg/tulpar/rating/application/RatingSnapshotQueryService.java), [`ActiveShareTokenStore`](../../tulpar-platform/backend-java/src/main/java/kg/tulpar/sharing/application/ActiveShareTokenStore.java) + [`ShareTripQueryService`](../../tulpar-platform/backend-java/src/main/java/kg/tulpar/sharing/application/ShareTripQueryService.java), and [`TripQueryService`](../../tulpar-platform/backend-java/src/main/java/kg/tulpar/trip/application/TripQueryService.java)) and composing `TripAdminDetail` `{ trip, events, payment, ratings, complaints }` in [`AdminTripQueryService`](../../tulpar-platform/backend-java/src/main/java/kg/tulpar/admin/application/AdminTripQueryService.java).
   - Added permanent ArchUnit regression guards in [`ModuleArchitectureTest`](../../tulpar-platform/backend-java/src/test/java/kg/tulpar/ModuleArchitectureTest.java) (`moduleSlicesShouldBeFreeOfCycles` and `springBeanConstructorGraphMustBeFreeOfCycles`).
5. **FastAPI Traffic Provider Retry Hygiene, `.dockerignore` & Expanded Tests:**
   - Updated `TomTomTrafficProvider.assess` in `tulpar-platform/ml-simulator-python/traffic.py` so invalid JSON / missing keys / non-positive `freeFlowSpeed` on HTTP `200` break immediately without burning retry attempts before circuit breaking; expanded `tests/test_pricing.py` from `4` to `7` tests; added `tulpar-platform/ml-simulator-python/.dockerignore`.
6. **Production Safety, Log Redaction & OpenAPI Verification Tests:**
   - Added `ProdSafetyAndLogRedactionTest` (verifying `LoggingSmsGateway` fails fast in `prod`, `logback-spring.xml` emits `traceId`/`requestId` JSON and redacts `Bearer` tokens, `otpCode`, `refreshToken`, `password`, and `application-prod.yml` disables OpenAPI docs).
   - Added `OpenApiContractGenerationTest` (validating core routes and exporting `docs/api/openapi-generated.json`).
7. **Operations & Repository Hygiene:**
   - Updated `tulpar-platform/scripts/backup-postgres.sh` and `restore-postgres.sh` to export `PGPASSWORD` when `POSTGRES_PASSWORD` is provided.
   - Fixed `.gitignore` typo `.ide/` -> `.idea/` and added Python `.venv/`, caches, `backups/`, and `*.dump`.

---

## 3. Commands Blocked by Environment (Execute on Docker-Permitted Host / CI)

1. **Testcontainers PostGIS Integration Suites (`AuthSecurityIT`, `DriverAndGeoIT`, `PricingQuoteIT`, `DispatchConcurrencyIT`, `FinanceAndSharingIT`, `AnalyticsIT`):**
   ```bash
   cd tulpar-platform/backend-java && mvn -B verify
   ```
2. **Docker Compose Full Stack Boot, Health Check & API Smoke Verification:**
   ```bash
   cd tulpar-platform && cp -n .env.example .env && docker compose up --build -d && docker compose ps
   ```
3. **Optional Live TomTom Bishkek Coverage Probe (requires valid key in `.env`):**
   ```bash
   TOMTOM_API_KEY=<your-key> cd tulpar-platform && docker compose up -d --force-recreate ml-simulator-python backend-java
   ```
4. **Backup / Restore Round-Trip Test Against Live Container:**
   ```bash
   cd tulpar-platform/scripts && POSTGRES_PASSWORD=tulpar_dev_password_change_me ./backup-postgres.sh && pg_restore --list ./backups/tulpar_*.dump | head
   ```

---

## 4. Client / CRM / Flutter Handoff Verdict

- **Verdict:** **CONDITIONAL GREEN FOR MOCK/CONTRACT INTEGRATION — RUNTIME DOCKER VERIFICATION PENDING HOST PRIVILEGE**
- React Web, Admin CRM, and Flutter teams can safely build against [API_CONTRACT_v1.md](../api/API_CONTRACT_v1.md), [openapi-generated.json](../api/openapi-generated.json), and [CONTRACT_DIFF.md](CONTRACT_DIFF.md).
- Before production cutover or relying on live PostGIS query/Flyway execution paths, run `mvn -B verify` (`*IT` suites) and Docker Compose E2E smoke tests in a Docker-enabled environment (or GitHub Actions workflow `.github/workflows/backend-ci.yml`).
