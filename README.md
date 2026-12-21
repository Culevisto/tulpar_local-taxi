# Tulpar Platform — Bishkek Ride-Hailing & B2B Delivery Backend

Backend monorepo for **Tulpar** (Bishkek local taxi & 3–4 stop B2B delivery), implementing [`docs/api/API_CONTRACT_v1.md`](docs/api/API_CONTRACT_v1.md) (`60` paths / `69` OpenAPI operations + STOMP `/ws`).

> **Repository Status:** Backend services, PostGIS database schema, pricing engine, contracts, and test suites are implemented and verified. New React Web, Admin CRM, and Flutter client apps have **not** been started yet (`backend/` and `frontend/` at repo root are empty initialization stubs). [`tulpar-platform/frontend-map/index.html`](tulpar-platform/frontend-map/index.html) is a frozen legacy offline prototype (incompatible with v1 APIs) kept untouched by project policy.

## Stack Overview

- **Java Backend ([`tulpar-platform/backend-java`](tulpar-platform/backend-java)):** Java `21`, Spring Boot `3.4.3`, PostgreSQL `16.4` + PostGIS `3.4.3`, Flyway (`V1`–`V8` + `dev` Bishkek seed), JPA + `JdbcClient` (`ddl-auto: validate`), dual-audience JWT (`tulpar-client` / `tulpar-crm`), Bucket4j + Caffeine, WebSocket STOMP (`/ws`), Micrometer Prometheus, Apache CSV & Parquet export, ArchUnit (`18` module rules), Testcontainers PostGIS (`*IT`).
- **Python Pricing & Routing Engine ([`tulpar-platform/ml-simulator-python`](tulpar-platform/ml-simulator-python)):** Python `3.12`, FastAPI `0.115.6`, OSRM client (with `1.35x` Bishkek Manhattan fallback), TomTom Traffic Flow client (with Bishkek historical & synthetic fallback), strict `mypy` & `ruff`.
- **Contracts & Architecture Docs:** [`docs/api/API_CONTRACT_v1.md`](docs/api/API_CONTRACT_v1.md), [`docs/api/openapi-generated.json`](docs/api/openapi-generated.json), [`docs/backend/CONTRACT_DIFF.md`](docs/backend/CONTRACT_DIFF.md), [`docs/backend/VERIFICATION_REPORT.md`](docs/backend/VERIFICATION_REPORT.md).

## Quick Start (Docker Compose)

```bash
cd tulpar-platform
cp -n .env.example .env
docker compose up --build -d --wait
docker compose ps
```

- FastAPI Health: `GET http://localhost:8000/health`
- Spring Boot Readiness / Liveness: `GET http://localhost:8080/actuator/health/readiness`, `GET http://localhost:8080/actuator/health/liveness`
- Swagger UI & OpenAPI (`dev` profile only): `http://localhost:8080/swagger-ui.html`, `http://localhost:8080/v3/api-docs`
- WebSocket STOMP: `ws://localhost:8080/ws`

See [`tulpar-platform/README.md`](tulpar-platform/README.md) for optional OSRM setup, full verification commands, and seeded `dev` accounts (OTP `123456`).
