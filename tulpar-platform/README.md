# Tulpar Platform (`tulpar-platform/`)

Runtime workspace for the Tulpar Bishkek backend stack:
- [`backend-java/`](backend-java) — Spring Boot `3.4.3` (Java `21` release target) acyclic modular monolith (`kg.tulpar.*`) + Flyway PostGIS migrations (`V1`–`V8`) & `dev` seed.
- [`ml-simulator-python/`](ml-simulator-python) — Python `3.12` FastAPI stateless routing, traffic fallback, and integer KGS tyiyn pricing engine.
- [`scripts/`](scripts) & [`perf/`](perf) — PostgreSQL backup/restore utilities (`pg_dump`/`pg_restore`) and `k6` load script.
- [`frontend-map/index.html`](frontend-map/index.html) — **Legacy offline prototype** kept untouched per project scope. It targets removed prototype routes (`/api/v1/health`, `/api/v1/orders`) and falls back to offline client-side simulation; do not use it against the v1 backend.

## 1. Run with Docker Compose (PostgreSQL 16 + PostGIS 3.4 + FastAPI + Spring Boot)

```bash
cd tulpar-platform
cp -n .env.example .env
docker compose up --build -d --wait
docker compose ps
```

Service endpoints (default `SPRING_PROFILES_ACTIVE=dev`):
- **Backend REST API:** `http://localhost:8080/api/v1` (CRM admin routes under `/api/v1/admin`)
- **WebSocket STOMP:** `ws://localhost:8080/ws`
- **Swagger UI (`dev` only):** `http://localhost:8080/swagger-ui.html` (`OpenAPI 3.1`: `http://localhost:8080/v3/api-docs`)
- **Backend Health Probes:** `http://localhost:8080/actuator/health/readiness` and `http://localhost:8080/actuator/health/liveness`
- **FastAPI Pricing Service:** `http://localhost:8000/health`

> **Note:** There is no in-memory H2 profile (`local`) or standalone `bishkek_sim.py` script; the backend always requires PostgreSQL + PostGIS (started automatically by Compose or Testcontainers).

### Optional: Real Street Routing with OSRM

By default (`OSRM_URL=` empty), `ml-simulator-python` uses a deterministic `1.35x` Bishkek Manhattan factor over Haversine distances. To enable OSRM street routing:
1. Build or place `kyrgyzstan-latest.osrm` (and its MLD data files) inside `tulpar-platform/osrm-data/`.
2. Set `OSRM_URL=http://osrm:5000` in `tulpar-platform/.env`.
3. Start the stack with the `osrm` Compose profile:

```bash
docker compose --profile osrm up --build -d --wait
```

When `TOMTOM_API_KEY` is empty, live TomTom flow and map tiles fall back automatically to Bishkek historical traffic profiles (`HISTORICAL_PROFILE`) and transparent fallback tiles (`SYNTHETIC_FALLBACK`), while geocoding falls back to Nominatim and local `entry_points`.

## 2. Build & Verification Commands

### Java Unit, WebMvc, STOMP, ArchUnit & Testcontainers (`*IT`)
```bash
mvn -f backend-java/pom.xml -B -s backend-java/.mvn/settings-mirror.xml verify
```
*(Or inside `tulpar-platform/backend-java`: `mvn -B -s .mvn/settings-mirror.xml verify`. Docker is required for `*IT` PostGIS Testcontainers suites.)*

### Python Lint, Strict Type Check & Tests
```bash
cd ml-simulator-python
uv run ruff check .
uv run mypy --strict .
uv run pytest -v
```

## 3. Seeded `dev` Accounts & OTP (`R__dev_seed_bishkek.sql`)

When `SPRING_PROFILES_ACTIVE=dev` is active:
- **Static dev OTP (`tulpar.security.dev-static-otp`):** **`123456`** (enabled strictly in `dev`; fails startup if ever configured in `prod`). Call `POST /api/v1/auth/otp/request` first, then `POST /api/v1/auth/otp/verify` with `"otpCode": "123456"`.
- **Staff CRM Accounts (`POST /api/v1/admin/auth/login`):**
  - `ADMIN`: `admin@tulpar.kg` / `TulparDev123!`
  - `MANAGER`: `ops@tulpar.kg` / `TulparDev123!`
- **Seeded Commuters (`COMMUTER`):**
  - `+996700123456` — Aibek Turgunov (`MALE`, locale `en`, member of `Bishkek Coffee Roasters LLC`)
  - `+996700654321` — Aigul Asanova (`FEMALE`, locale `ky`, member of `Tien Shan Tech Park`, `womenOnly` eligible)
- **Seeded Online Drivers (`DRIVER`, `VERIFIED`, `is_online = true`):**
  - `+996555987654` — Azamat Osmonov (`MALE`, Toyota Camry `01KG 482 ABC`, `COMFORT`, `women_verified = false`)
  - `+996555876543` — Bermet Kadyrova (`FEMALE`, Hyundai Sonata `01KG 779 WMN`, `COMFORT`, `women_verified = true`)
- **Bishkek Micro-Addresses (`entry_points`):** `10` pre-seeded locations with bilingual (`en`/`ky`) pickup notes and barrier codes.
