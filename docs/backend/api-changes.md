# Legacy Prototype API Changes (`docs/backend/api-changes.md`)

`tulpar-platform/frontend-map/index.html` must remain unmodified per project policy. During the transition from the baseline prototype to `API_CONTRACT_v1.md`, the legacy unauthenticated prototype routes are handled as follows:

| Legacy Prototype Endpoint | Prototype Consumer | v1 Replacement / Disposition |
|---|---|---|
| `GET /api/v1/health` | `index.html` | Replaced by Spring Actuator `GET /actuator/health` (and `/actuator/health/readiness`). Legacy `/api/v1/health` is removed in favor of standard Actuator probes unless explicitly fronted by a legacy compatibility profile. |
| `GET /api/v1/drivers?includeStealth=` | `bishkek_sim.py`, `index.html` | Removed (`STEALTH` mode purged). Admin fleet list lives at `GET /api/v1/admin/drivers` (`tulpar-crm` auth). |
| `POST /api/v1/drivers/{id}/location` | `bishkek_sim.py` | Replaced by authenticated STOMP `/app/driver/telemetry` (`DRIVER` JWT). |
| `PATCH /api/v1/drivers/{id}/visibility` | Prototype API | Removed (`STEALTH` purged). Driver online toggle is `POST /api/v1/drivers/me/availability`. |
| `POST /api/v1/orders`, `GET /api/v1/orders`, `POST /api/v1/orders/complete/{driverId}` | `index.html` | Replaced by `POST /api/v1/pricing/quote` -> `POST /api/v1/trips`, `GET /api/v1/trips`, and `POST /api/v1/trips/{tripId}/status`. |
| `GET /api/v1/entry-points`, `POST /api/v1/entry-points` | Prototype API | Replaced by `GET /api/v1/entry-points/nearby` (client/driver) and `/api/v1/admin/entry-points` (CRM). |
| `POST /predict/trip` (FastAPI) | Prototype ML API | Replaced by internal `POST /internal/v1/pricing/calculate` (drops `min_auction_bid`/`max_auction_bid` and `surge_multiplier` auction semantics). |
