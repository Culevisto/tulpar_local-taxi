# Tulpar Backend — Final Implementation, Architecture & Verification Report (`M1` – `M9`)

**Date:** 2026-12-21  
**Architecture:** Spring Boot `3.4.3` (Java `21` release target) Acyclic Modular Monolith (`kg.tulpar.*`, `209` main files / `16,338` LOC) + Python `3.12` FastAPI Stateless Pricing & Traffic Engine (`tulpar-platform/ml-simulator-python/`) + PostgreSQL `16.4` / PostGIS `3.4.3` (`V1`–`V8` Flyway migrations + `dev`-only Bishkek seed).  
**Detailed Release Audit:** [VERIFICATION_REPORT.md](VERIFICATION_REPORT.md) | **API Contract Diff:** [CONTRACT_DIFF.md](CONTRACT_DIFF.md) | **Generated OpenAPI Spec:** [openapi-generated.json](../api/openapi-generated.json)

---

## 1. Delivered Scope & Refactored Modular Architecture

- **M1 (Foundation, PostGIS, Error Registry & Observability):**
  - `tulpar-platform/docker-compose.yml` (`postgis`, `ml-simulator-python`, `backend-java`, optional `osrm` profile), `tulpar-platform/.env.example`, Dockerfiles (non-root `tulpar` runtime user across both services), `server.forward-headers-strategy: framework` for reverse-proxy client IP preservation, and `.github/workflows/backend-ci.yml`.
  - Spring profiles (`application.yml`, `application-dev.yml`, `application-test.yml`, `application-prod.yml`), structured JSON logging (`logback-spring.xml` + `MaskingJsonGeneratorDecorator`), Springdoc OpenAPI 3 (`OpenApiConfig`, enabled in `dev`, disabled in `application.yml` & `application-prod.yml`).
  - `kg.tulpar.common`: `Money` (`BIGINT` KGS tyiyn + `HALF_UP` basis points), `GeoPoint` (Bishkek bounding-box guard), `PhoneNumber`, `RouteMetrics` (exact integer 50% threshold), `ErrorCode` (`25` RFC 7807 error codes), `GlobalExceptionHandler`, `CursorCodec` / `CursorPage`, shared `IdempotencyJdbcStore`, `TimeProvider`.
  - Flyway `V1__enable_postgis_and_settings.sql`.
- **M2 (`identity`, `notification`, `admin` Auth & Audit):**
  - Flyway `V2__identity_and_staff.sql`.
  - Kyrgyz phone validation (`libphonenumber` + DB prefix allowlist + regex `^\+996[0-9]{9}$`), HMAC-SHA256 OTP (`5m` TTL, max `5` attempts, `dev`-only `tulpar.security.dev-static-otp` blocked in `prod`), `SmsGateway` (`LoggingSmsGateway` rejects `prod` profile on startup; `HttpSmsGateway`).
  - Dual-audience JWT filter chains (`tulpar-client`, `tulpar-crm`, dedicated `ADMIN`-restricted `/actuator/**` Prometheus chain while preserving public `/actuator/health/**`, plus shared `geo`/`traffic/tiles` matcher), SHA-256 refresh token rotation + family reuse revocation (`RefreshTokenTxHelper`), Bucket4j + Caffeine rate limiting (`RateLimiterService` non-burning precheck).
  - Decomposed `admin` governance: `StaffAuthService`, `SystemSettingsService` (commit-safe `afterCommit()` cache invalidation), `StaffManagementService`, `UserModerationService`, `AuditLogQueryService` (`JpaSpecificationExecutor` dynamic Criteria predicates), and `@Transactional @AuditedAction` CRM facades (`AdminDriverModerationService`, `AdminTripCommandService`, `AdminOrganizationService`, `AdminEntryPointService`, `AdminComplaintService`).
- **M3 (`geo`, `driver` Onboarding & PostGIS Spatial Lookup):**
  - Flyway `V3__drivers_vehicles_and_entry_points.sql` (`FILLFACTOR=70` on `driver_profiles`, PostGIS `GEOGRAPHY(Point, 4326)`, GiST spatial indexes).
  - `GeoController` (`/api/v1/geo/search`, `/geo/reverse`, `/entry-points/nearby` bilingual `en`/`ky`), `GeocodingProxyAdapter` delegating to `TomTomGeocodingProvider` / `NominatimGeocodingProvider`, & `AdminEntryPointController` (soft-delete CRUD).
  - Decomposed `driver`: `DriverOnboardingService`, `DriverAdminService`, `DriverDispatchAdapter` backed by focused `DriverJdbcRepository`, `DriverVehicleJdbcRepository`, and `DriverDispatchJdbcRepository`.
- **M4 (Python FastAPI Pricing Engine, `pricing`, Traffic Flow Tile Proxy):**
  - `tulpar-platform/ml-simulator-python/` (`main.py`, `calculator.py`, `routing.py`, `traffic.py`, `pricing_models.py`) with FastAPI lifespan cleanup, OSRM router + Manhattan `1.35x` fallback + Google polyline encoder, and `TomTomTrafficProvider -> HistoricalProfileTrafficProvider -> SyntheticTrafficProvider` fallback chain (`threading.Lock` circuit breaker, `?key=` log redaction, strict `mypy`, `ruff` clean).
  - Flyway `V4__organizations_and_quotes.sql`, `FastApiPricingClient` (Resilience4j circuit breaker), `PricingService` (`POST /api/v1/pricing/quote`, external HTTP isolated outside DB tx via `PricingLookupTxHelper`, `5m` quote lock, `WOMEN` check, `B2B_BATCH` 3–4 stop + org check, nearby PostGIS driver counts), and `GET /api/v1/traffic/tiles/{z}/{x}/{y}.png` proxy (Caffeine 60s cache + Micrometer counter + synthetic fallback PNG).
- **M5 (`trip` State Machine, Sequential Dispatch & 50% Rule):**
  - Flyway `V5__trips_stops_offers_and_telemetry.sql` (partial unique indexes `ux_trips_active_commuter`, `ux_trips_active_driver`, `ux_offers_pending_driver`).
  - Decomposed `trip`: `TripCreationService`, `TripCancellationService`, `TripProgressionService`, `TripAdminService`, `TripReadService`, `DispatchOfferDispatcher`, `DispatchOfferResponseService`, `DispatchOfferExpiryService`, `DispatchTimeoutScheduler`, and focused persistence adapters (`TripJdbcRepository`, `TripStopJdbcRepository`, `DispatchOfferJdbcRepository`, `TripTelemetryJdbcRepository`).
  - Strict lock ordering (`trips FOR UPDATE -> dispatch_offers FOR UPDATE`) + optimistic version checks + `@Scheduled(fixedDelay = 1000)` 20s offer timeout advancement & stranded trip recovery.
  - `TripNotificationListener` (`AFTER_COMMIT` post-transaction dispatch via `NotificationPort` on `DispatchOfferIssuedEvent`, `TripAssignedEvent`, `TripStatusChangedEvent`, and `TripCancelledEvent`).
  - `AdminTripQueryService` composes full `TripAdminDetail` (`trip`, `events`, `payment`, `ratings`, `complaints`) via read-only ports.
- **M6 (Real-Time STOMP & GPS Telemetry):**
  - Raw WebSocket STOMP `/ws` (`10000,10000` heartbeats), `StompAuthChannelInterceptor` authenticating/revalidating `CONNECT`, `SUBSCRIBE`, and `SEND` (`Authorization: Bearer` or `X-Share-Token`, plus `isVerifiedActive` driver check), and `tulpar.stomp.active.sessions` gauge.
  - `TelemetryIngestionService` (`/app/driver/telemetry`): acquires `trips FOR UPDATE` before `driver_profiles`, filters accuracy `> 100m`, speed `> 160 km/h`, and `< 3m` jitter, clamps `recordedAt`, accumulates covered meters via PostGIS `ST_Distance`, and emits throttled (or 50%-crossing immediate) STOMP broadcasts via bounded Caffeine cache.
- **M7 (`payment`, `organization`, `rating`, `sharing`):**
  - Flyway `V6__payments_ledger_and_invoices.sql` & `V7__sharing_ratings_complaints_and_audit.sql`.
  - Decomposed `payment`: `CashPaymentService`, `QrPaymentService`, `DriverLedgerQueryService`, `PaymentSnapshotQueryService`, `StompPaymentEventBroadcaster`, `TripCompletedSettlementListener` + OCP `TripCompletionSettlementStrategy` (`OrganizationInvoiceSettlementStrategy`, `PendingPaymentSettlementStrategy`), backed by `PaymentJdbcRepository` (`pg_advisory_xact_lock`) & `DriverLedgerJdbcRepository`.
  - `AdminOrganizationController` (CRUD, member enrollment, B2B invoices via `OrganizationJdbcRepository`, `OrganizationMemberJdbcRepository`, `OrganizationInvoiceJdbcRepository`), `RatingController` & `AdminComplaintController`, and `ShareTripController` (`POST/DELETE /share`, zero-PII public tracking + post-completion redaction + `/topic/track/{token}`).
- **M8 (`analytics` Views, Streaming Export & Bishkek Dev Seeds):**
  - Flyway `V8__analytics_views.sql` (`v_trip_analytics`, `v_ml_eta_training_features`) and `db/seed/R__dev_seed_bishkek.sql`.
  - `AdminAnalyticsController` (`/summary`, `/timeseries` in `Asia/Bishkek` timezone, bounded streaming `/export?dataset=TRIPS|TELEMETRY&format=CSV|PARQUET` with `float4 -> Double` safe JDBC mapping).
- **M9 (Hardening, Retention, Metrics & Runbooks):**
  - `DataRetentionScheduler` (batched `LIMIT 5000` `ctid` pruning), `TripMetricsRecorder` (`tulpar.*` Prometheus metrics), PostgreSQL backup/restore scripts (`tulpar-platform/scripts/backup-postgres.sh`, `restore-postgres.sh`), and `perf/k6-tulpar-load.js`.

---

## 2. Latest Verification Results (`2026-12-21`)

1. **Java Backend (`mvn -f tulpar-platform/backend-java/pom.xml -B -s tulpar-platform/backend-java/.mvn/settings-mirror.xml verify`):**
   - Compiled **209** main `.java` files (`16,338` LOC) and **40** test `.java` files (`--release 21`, JDK `27.0.1.1`).
   - **Surefire:** **Tests run: 98, Failures: 0, Errors: 0, Skipped: 0** across **32** test classes (`ModuleArchitectureTest` **18/18** including acyclic module slices & constructor bean DAG; `TripNotificationListenerTest` **3/3**; `SecurityRbacWebMvcTest` **5/5**; `OpenApiContractGenerationTest` **1/1**; `ProdSafetyAndLogRedactionTest` **4/4**).
   - **Failsafe (`*IT` against Testcontainers `1.21.4` + `postgis/postgis:16-3.4-alpine`):** **Tests run: 13, Failures: 0, Errors: 0, Skipped: 0** across all `7` integration classes (`AuthSecurityIT` `4`, `DriverAndGeoIT` `2`, `PricingQuoteIT` `1`, `DispatchConcurrencyIT` `2`, `FinanceAndSharingIT` `2`, `AnalyticsIT` `1`, `FullContextStartupIT` `1`).
2. **OpenAPI 3 Export (`docs/api/openapi-generated.json`):**
   - Diffed against live `GET http://localhost:8080/v3/api-docs`: matching **60** REST paths and **69** operations aligned with `docs/api/API_CONTRACT_v1.md` (`server.url` differs only by runtime port `:8080`).
3. **Python Pricing Engine (`tulpar-platform/ml-simulator-python/`):**
   - `uv run ruff check .`: passed (`All checks passed!`).
   - `uv run mypy --strict .`: passed (`Success: no issues found in 6 source files`).
   - `uv run pytest -v`: passed (**9/9** tests).
4. **Live Docker Compose Stack, Full REST/STOMP E2E & Backup/Restore Verification:**
   - `docker compose up --build -d --wait`: `3/3` services (`tulpar-postgis`, `tulpar-ml-pricing`, `tulpar-backend`) healthy; both app containers run as non-root `uid=100(tulpar)`.
   - Live REST + RFC 6455 WebSocket STOMP E2E smoke passed across auth/OTP/`429`/refresh-family revocation, RBAC & self-suspend, geo & PNG traffic tiles, pricing quotes (`SINGLE` & `B2B_BATCH` & `womenOnly` guards), idempotent trip create/replay/conflict, driver dispatch & progression, telemetry & >=50% cancel rejection, CRM force-cancel & audit logs (unfiltered + filtered + cursor), `CASH` & `MOCK_QR` settlement/ledgers, ratings, complaints, B2B invoices, zero-PII Share Trip + post-completion redaction + `410` revoke, analytics summary/timeseries/empty-range/CSV/Parquet (`PAR1`), and `8` `tulpar_*` Prometheus metric series with zero log errors/warnings/secret leaks.
   - `backup-postgres.sh` + `restore-postgres.sh` verified cleanly (`84,953`-byte archive, `181` TOC items restored into `tulpar_restore_verify`, `postgis 3.4.3`, scratch DB & dump removed).
5. **Architecture & Hygiene Guardrails:**
   - `tulpar-platform/frontend-map/index.html`: untouched (`git diff --exit-code` `0`).
   - Clean scans across `backend-java/src/main` and `ml-simulator-python` for forbidden legacy terms, Java Haversine trigonometry, float/double monetary math, hardcoded secrets, and unresolved `TODO`/`FIXME`.
6. **External Optional Checks Pending Key / CLI:**
   - Live TomTom flow probe (`TOMTOM_API_KEY` unset in `.env`; fallback verified) and live `k6` execution (`k6` binary not installed).
