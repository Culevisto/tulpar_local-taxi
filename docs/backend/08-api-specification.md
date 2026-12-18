# 08 — API Specification Reference

The normative REST (Groups A–G), WebSocket STOMP (Group H), RFC 7807 `ProblemDetail` (`errorCode` registry), cursor pagination envelope, and internal FastAPI payload (`/internal/v1/pricing/calculate`) are defined in `docs/api/API_CONTRACT_v1.md`.

Springdoc OpenAPI 3 (`springdoc-openapi-starter-webmvc-ui`) exposes `/v3/api-docs` and `/swagger-ui.html` in `dev`/`test` profiles (disabled in `prod`), and must match `docs/api/API_CONTRACT_v1.md` without field drift.
