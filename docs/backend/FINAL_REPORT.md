# Tulpar Backend — Final Implementation & Verification Report (`M1` – `M9`)

**Date:** 2026-12-18  
**Architecture:** Spring Boot `3.4.3` (Java `21` release target) Modular Monolith (`kg.tulpar.*`) + Python `3.12` FastAPI Stateless Pricing & Traffic Engine (`tulpar-platform/ml-simulator-python/`) + PostgreSQL `16` / PostGIS `3.4` (`V1`–`V8` Flyway migrations + `dev`-only Bishkek seed).  
**Detailed Release Audit:** [VERIFICATION_REPORT.md](VERIFICATION_REPORT.md) | **API Contract Diff:** [CONTRACT_DIFF.md](CONTRACT_DIFF.md) | **Generated OpenAPI Spec:** [openapi-generated.json](../api/openapi-generated.json)

---

## 1. Delivered Scope Across Milestones

- **M1 (Foundation, PostGIS, Error Registry & Observability):**
  - `tulpar-platform/docker-compose.yml` (`postgis`, `ml-simulator-python`, `backend-java`, optional `osrm` profile), `tulpar-platform/.env.example`, Dockerfiles, and `.github/workflows/backend-ci.yml`.
  - Spring profiles (`application.yml`, `application-dev.yml`, `application-test.yml`, `application-prod.yml`), structured JSON logging (`logback-spring.xml` + `MaskingJsonGeneratorDecorator`), Springdoc OpenAPI 3 (`OpenApiConfig`, enabled in `dev`, disabled in `application.yml` & `application-prod.yml`).
  - `kg.tulpar.common`: `Money` (`BIGINT` KGS tyiyn + `HALF_UP` basis points), `GeoPoint` (Bishkek bounding-box guard), `PhoneNumber`, `RouteMetrics` (exact integer 50% threshold), `ErrorCode` (25 RFC 7807 error codes), `GlobalExceptionHandler`, `CursorCodec` / `CursorPage`, `TimeProvider`.
  - Flyway `V1__enable_postgis_and_settings.sql`.
- **M2 (`identity`, `notification`, `admin` Auth & Audit):**
  - Flyway `V2__identity_and_staff.sql`.
  - Kyrgyz phone validation (`libphonenumber` + DB prefix allowlist + regex `^\+996[0-9]{9}$`), HMAC-SHA256 OTP (`5m` TTL, max `5` attempts), `SmsGateway` (`LoggingSmsGateway` rejects `prod` profile on startup; `HttpSmsGateway`).
  - Dual audience JWT filter chains (`tulpar-client` vs `tulpar-crm`, plus shared `geo`/`traffic/tiles` matcher permitting `tulpar-client` and `tulpar-crm`), SHA-256 refresh token rotation + family reuse revocation, Bucket4j + Caffeine rate limiting.
  - Staff auth with lockout, `@AuditedAction` + `AuditLogAspect` atomic CRM audit logging, system settings & staff CRUD (`ADMIN`-only guards on `/settings` and `/staff`).
- **M3 (`geo`, `driver` Onboarding & PostGIS Spatial Lookup):**
  - Flyway `V3__drivers_vehicles_and_entry_points.sql` (`FILLFACTOR=70` on `driver_profiles`, PostGIS `GEOGRAPHY(Point, 4326)`, GiST spatial indexes).
  - `GeoController` (`/api/v1/geo/search`, `/geo/reverse`, `/entry-points/nearby` bilingual `en`/`ky` `Accept-Language`) & `AdminEntryPointController` (soft-delete CRUD).
  - `DriverController` (`/api/v1/drivers/me`, `/me/profile`, `/me/availability`) & `AdminDriverController` (`/verify`, `/reject`, `/suspend`, `/women-verified`).
- **M4 (Python FastAPI Pricing Engine, `pricing`, Traffic Flow Tile Proxy):**
  - Rebuilt `tulpar-platform/ml-simulator-python/` (`GET /health`, `POST /internal/v1/pricing/calculate`) with OSRM router + Manhattan `1.35x` fallback + Google polyline encoder and `TomTomTrafficProvider -> HistoricalProfileTrafficProvider -> SyntheticTrafficProvider` fallback chain (`strict` mypy, ruff clean).
  - Flyway `V4__organizations_and_quotes.sql`, `FastApiPricingClient` (Resilience4j circuit breaker), `PricingService` (`POST /api/v1/pricing/quote` with `5m` quote lock, `WOMEN` check, `B2B_BATCH` 3–4 stop + org check, nearby PostGIS driver counts), and `GET /api/v1/traffic/tiles/{z}/{x}/{y}.png` proxy (Caffeine 60s cache + Micrometer counter + synthetic fallback PNG).
- **M5 (`trip` State Machine, Sequential Dispatch & 50% Rule):**
  - Flyway `V5__trips_stops_offers_and_telemetry.sql` (including partial unique indexes `ux_trips_active_commuter`, `ux_trips_active_driver`, `ux_offers_pending_driver`).
  - `TripController` (`SINGLE` / `B2B_BATCH` idempotent `POST /api/v1/trips`, `/active`, `/trips`, `/{tripId}`, `/cancel`, `/offers/{offerId}/accept|decline`, `/status`, `/stops/{stopId}/complete`) and `AdminTripController` (`/api/v1/admin/trips`, full `TripAdminDetail` `{ trip, events, payment, ratings, complaints }` at `GET /api/v1/admin/trips/{tripId}`, `/force-cancel`).
  - Strict lock ordering (`trips FOR UPDATE -> dispatch_offers FOR UPDATE`) + optimistic version checks + `@Scheduled(fixedDelay = 1000)` 20s offer timeout advancement.
- **M6 (Real-Time STOMP & GPS Telemetry):**
  - Raw WebSocket STOMP endpoint `/ws` (`10000,10000` heartbeats), `StompAuthChannelInterceptor` authenticating `CONNECT` (`Authorization: Bearer` or `X-Share-Token`), `SUBSCRIBE`, and `SEND`, plus `tulpar.stomp.active.sessions` gauge.
  - `TelemetryIngestionService` (`/app/driver/telemetry`): filters accuracy `> 100m`, speed `> 160 km/h`, and `< 3m` GPS jitter; accumulates covered meters via PostGIS `ST_Distance`; emits throttled `DRIVER_LOCATION_UPDATED` (or immediate flip broadcast when crossing 50%) and `TRIP_STATUS_CHANGED` / `DISPATCH_OFFER` events.
- **M7 (`payment`, `organization`, `rating`, `sharing`):**
  - Flyway `V6__payments_ledger_and_invoices.sql` & `V7__sharing_ratings_complaints_and_audit.sql`.
  - `PaymentService` (`CASH` confirm, `MOCK_QR` intent + non-`prod` confirm, automatic `B2B_BATCH` `ORGANIZATION_INVOICE` settlement, `HALF_UP` basis-point commission math, append-only `driver_ledger_entries`, `/api/v1/drivers/me/ledger`, STOMP `PAYMENT_STATUS_CHANGED`).
  - `AdminOrganizationController` (CRUD, member phone enrollment/removal, B2B invoices), `RatingController` & `AdminComplaintController` (1–5 mutual ratings + complaints), and `ShareTripController` (`POST/DELETE /share`, public zero-PII `GET /api/v1/trips/track/{token}` with post-completion redaction + STOMP `/topic/track/{token}`).
- **M8 (`analytics` Views, Streaming Export & Bishkek Dev Seeds):**
  - Flyway `V8__analytics_views.sql` (`v_trip_analytics`, `v_ml_eta_training_features`) and `db/seed/R__dev_seed_bishkek.sql`.
  - `AdminAnalyticsController` (`/summary`, `/timeseries`, streaming `/export?dataset=TRIPS|TELEMETRY&format=CSV|PARQUET`), configured with `DispatcherType.ASYNC` handling in `SecurityConfig`.
- **M9 (Hardening, Retention, Metrics & Runbooks):**
  - `DataRetentionScheduler` (daily Bishkek cron pruning 90-day telemetry, 24h OTP challenges, expired idempotency keys, old refresh tokens).
  - `TripMetricsRecorder` (`tulpar.trips.created.total`, `tulpar.dispatch.offer.outcome`, `tulpar.eta.error.seconds`).
  - Operational PostgreSQL backup/restore scripts (`tulpar-platform/scripts/backup-postgres.sh`, `restore-postgres.sh`) and k6 load script (`tulpar-platform/perf/k6-tulpar-load.js`).

---

## 2. Verification Results Observed (`2026-12-20`)

1. **Java Backend (`mvn -f tulpar-platform/backend-java/pom.xml -B verify`):**
   - Compiled **169** main Java files and **38** test Java files (`maven-compiler-plugin` `--release 21`, JDK `27.0.1.1`).
   - **Surefire:** **Tests run: 87, Failures: 0, Errors: 0, Skipped: 0** across **31** test classes (`15/15` `ModuleArchitectureTest` ArchUnit rules including acyclic module slices & Spring bean constructor DAG enforcement).
   - **Failsafe (`*IT` against Testcontainers `1.21.4` + `postgis/postgis:16-3.4-alpine`):** **Tests run: 8, Failures: 0, Errors: 0, Skipped: 0** across all `6` integration suites (`AuthSecurityIT` `2`, `DriverAndGeoIT` `2`, `PricingQuoteIT` `1`, `DispatchConcurrencyIT` `1`, `FinanceAndSharingIT` `1`, `AnalyticsIT` `1`).
2. **OpenAPI 3 Export (`docs/api/openapi-generated.json`):**
   - `diff -u` against live `GET http://localhost:8080/v3/api-docs` confirmed identical **60** REST paths and **68** operations matching `docs/api/API_CONTRACT_v1.md`.
3. **Python Pricing Engine (`tulpar-platform/ml-simulator-python/`):**
   - `uv run ruff check .`: passed (`All checks passed!`).
   - `uv run mypy --strict .`: passed (`Success: no issues found in 6 source files`).
   - `uv run pytest -v`: passed (**7/7** tests).
4. **Live Docker Compose Stack, API Smoke & Backup/Restore Verification:**
   - `docker compose up --build -d`: all `3` services (`tulpar-postgis`, `tulpar-ml-pricing`, `tulpar-backend`) healthy; Flyway validated `9` migrations (`V1`–`V8` + `R__dev_seed_bishkek.sql`); Hibernate `ddl-auto=validate` passed on PostgreSQL `16.4`.
   - Live HTTP checks passed across FastAPI `/health` & `/internal/v1/pricing/calculate`, Spring Actuator liveness/readiness/prometheus, OTP validation/429 rate limits, staff auth/refresh family revocation/RBAC, geo/traffic PNG tile proxy, and CSV/Parquet (`PAR1`) exports.
   - `backup-postgres.sh` + `restore-postgres.sh` verified cleanly (exit `0`, `191` TOC items restored into scratch DB `tulpar_restore_test`, `postgis=3.4.3`, all seed tables verified, scratch DB dropped).
5. **Architecture & Hygiene Guardrails:**
   - `git diff --stat b0c5f1b..HEAD -- tulpar-platform/frontend-map/index.html`: empty (`index.html` untouched).
   - Search across `backend-java/src/main` and `ml-simulator-python/*.py` for forbidden legacy terms (`BIDDING`, `counterOffer`/`counter-offer`, `auction`, `invisible`, `way-home`, `surge-zone`, `stealth`), Haversine trig in Java, hardcoded secrets, and `TODO`/`FIXME`: clean (`0` offending matches).
6. **External Optional Checks Pending Key / CLI:**
   - Live TomTom flow probe (`TOMTOM_API_KEY` unset in `.env`; fallback verified) and live `k6` run (`k6` binary not installed).
