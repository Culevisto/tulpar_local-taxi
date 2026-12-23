# 12 — Infrastructure & DevOps

- **Docker Compose Stack (`tulpar-platform/docker-compose.yml`):**
  - `postgis` (`postgis/postgis:16-3.4-alpine`, named volume, `pg_isready` healthcheck).
  - `ml-simulator-python` (FastAPI + uvicorn on `:8000`, `/health` check).
  - `backend-java` (Java 21 JRE slim on `:8080`, `/actuator/health/readiness` check).
  - Optional profile `osrm` (`osrm/osrm-backend`).
- **Configuration & Profiles:** `100%` env-driven via `tulpar-platform/.env.example`.
  - `dev`: Flyway `db/seed` enabled, `LoggingSmsGateway`, OpenAPI UI enabled.
  - `test`: Testcontainers PostGIS or isolated test config.
  - `prod`: `ddl-auto=validate`, seeds disabled, OpenAPI UI disabled, strict CORS/HTTPS, fails startup if dev SMS stub is active.
- **CI/CD (`.github/workflows/backend-ci.yml`):** Runs `mvn verify` (unit, ArchUnit, security, concurrency, integration tests), Python `ruff check`, `mypy --strict`, `pytest`, and Docker image build verification.
- **PostgreSQL Backup & Restore Runbook (`tulpar-platform/scripts/`):**
  - Backup: `pg_dump -Fc -U "$POSTGRES_USER" -d "$POSTGRES_DB" -f "tulpar_$(date -u +%Y%m%dT%H%M%SZ).dump"`
  - Restore: `pg_restore --clean --if-exists --no-owner -U "$POSTGRES_USER" -d "$POSTGRES_DB" "<backup.dump>"`
