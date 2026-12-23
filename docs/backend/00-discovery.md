# Phase 0 — Repository Discovery & Baseline Audit

## 1. Existing Workspace Inventory

- `tulpar-platform/backend-java/`
  - Spring Boot `3.3.5` Maven app (`kg.tulpar:tulpar-backend`) targeting Java 21.
  - Prototype classes: `TulparApplication`, `DataSeeder`, `DispatchController`, `DispatchService`, `CreateOrderRequest`, `Driver`, `EntryPoint`, `RideOrder`, `DriverRepository`, `EntryPointRepository`, `RideOrderRepository`.
  - Resources: `application.yml` (`ddl-auto: update`), `application-local.yml` (H2 in-memory `create-drop`).
  - Zero automated tests (`src/test` absent) and zero Flyway/Liquibase migrations.
  - **Build finding on current host:** `mvn test-compile` fails on baseline code under `java-27-openjdk` because Spring Boot `3.3.5` pins Lombok `1.18.34`, which fails annotation processing on JDK 27. Production modules will avoid Lombok completely (using Java 21 `record` DTOs and explicit constructor injection).
- `tulpar-platform/ml-simulator-python/`
  - FastAPI skeleton (`main.py`) with `POST /predict/trip` (Haversine + `1.28` Bishkek factor + legacy auction bid fields `min_auction_bid` / `max_auction_bid`) and `GET /health`.
  - Background simulator (`bishkek_sim.py`) polling `GET /api/v1/drivers` and posting to `POST /api/v1/drivers/{id}/location`.
- `tulpar-platform/frontend-map/index.html` (~39 KB, 951 lines)
  - Monolithic MapLibre prototype with inline mock drivers, surge-zone toggle (`surge-zones`), `STEALTH` visibility filter, public OSRM demo routing, and polling against `/api/v1/health`, `/api/v1/orders`, `/api/v1/orders/complete/{driverId}`.
  - **Constraint:** Must remain untouched.
- `tulpar-platform/docker-compose.yml`
  - Uses plain `postgres:16-alpine` (no PostGIS), `backend-java`, and `ml-simulator` (with `depends_on: backend-java` because `bishkek_sim.py` polls Java).
- Root `backend/` and `frontend/` contain stub `README.md` files only.

## 2. Host Environment Findings

- Java runtime installed: `openjdk 27.0.1.1` (`/usr/lib/jvm/java-27-openjdk`); Maven `3.9.11`; Python `3.14.10`; `uv 0.13.12`.
- Docker daemon socket `/var/run/docker.sock` is `root:docker` (`0660`), and the current user `manas` is not in the `docker` group; native `postgres` server is not installed on the host. Therefore, Docker Compose and Testcontainers PostGIS integration tests must be verified in a Docker-enabled CI/local environment, while unit, ArchUnit, Spring Security/MockMvc, STOMP, concurrency, and Python (`ruff`, `mypy`, `pytest`) suites execute directly on the host.

## 3. Reuse, Freeze, Remove & Replace Decisions

| Category | Items | Decision |
|---|---|---|
| Keep / Freeze | `tulpar-platform/frontend-map/index.html`, `EntryPoint` domain concept, Docker Compose entry workflow | Leave `index.html` untouched; document any legacy endpoint changes in `docs/backend/api-changes.md`. |
| Remove Completely | `STEALTH` / "On the way home" driver modes, auction/bidding fields (`min_auction_bid`, `max_auction_bid`, `offeredPriceSom`), Java Haversine math, Hibernate `ddl-auto=update`, `FEMALE`/`B2B_BATCH` as tariff classes | Purge from entities, services, pricing formulas, and seeds. |
| Replace / Build | 13-module Spring Boot Modular Monolith (`kg.tulpar.<module>`), PostGIS `GEOGRAPHY(Point, 4326)`, Flyway `V1–V8`, Auth (Phone+OTP & Staff CRM), STOMP telemetry/dispatch, FastAPI `TomTom -> Historical -> Synthetic` + OSRM pricing, Payments & Ledger, B2B Batching, Share Trip, Ratings/Complaints, CRM API + Audit Log + CSV/Parquet export | Implement across milestones `M1–M9` per `docs/api/API_CONTRACT_v1.md`. |

## 4. TomTom Traffic API & Bishkek Verification

- **Free-Tier Limits (Verified via TomTom Developer Documentation):**
  - *Start Building* (no credit card upfront): `2,500` free non-tile API requests/day (`flowSegmentData`, Search) and up to `50,000` tile requests/day (with hard cap blocking / `402` on exhaustion rather than overage billing).
- **Bishkek (`42.8746, 74.5698`) Coverage Finding:**
  - TomTom's official Traffic API Market Coverage tables do **not** list Kyrgyzstan/Bishkek as a supported live Traffic Flow / Incidents market; base maps, geocoding, and routing have regional coverage.
  - No `TOMTOM_API_KEY` is configured in the current workspace environment.
  - **Architectural Consequence:** The FastAPI `TomTomTrafficProvider -> HistoricalProfileTrafficProvider -> SyntheticTrafficProvider` fallback chain and the Spring Boot `/api/v1/traffic/tiles/{z}/{x}/{y}.png` proxy fallback are critical—when TomTom is unconfigured, returns empty/404 coverage for Bishkek, or hits quota limits, the platform transparently degrades to historical/synthetic congestion profiles and always reports `trafficSource` (`TOMTOM_LIVE`, `HISTORICAL_PROFILE`, or `SYNTHETIC_FALLBACK`).

## 5. Kyrgyz Mobile Operator Prefixes Verification

- Verified against Kyrgyzstan (`+996`) numbering allocations (`O!` / Nur Telecom, `Mega` / Alfa Telecom, `Beeline` / Sky Mobile):
  - `O!`: `500–509`, `700–709` (note `503`, `504` are active O! blocks).
  - `Mega`: `550–559`, `755`, `990`, `995`, `997–999`.
  - `Beeline`: `220–227` (plus `770–779`).
  - `880` is not a Kyrgyz mobile subscriber prefix.
- Default `system_settings.allowed_kg_prefixes` includes `220–227`, `500–509`, `550–559`, `700–709`, `755`, `770–779`, `990`, `995`, `997–999`, validated alongside regex `^\+996[0-9]{9}$` and Google `libphonenumber`.
