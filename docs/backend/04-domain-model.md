# 04 — Domain Model

- **Subdomain Classification:**
  - *Core:* `trip` (State Pattern, sequential 20s dispatch, 50% cancellation guard), `pricing` (traffic-aware locked quote engine), `geo` (PostGIS spatial search & `EntryPoint` micro-addresses).
  - *Supporting:* `driver` (verification & fleet), `payment` (Cash/Mock QR & append-only ledger), `organization` (B2B accounts & invoicing), `sharing` (privacy-safe public tracking), `rating` (mutual ratings & complaints), `analytics` (SQL read models & ML export).
  - *Generic:* `identity` (OTP/JWT/refresh rotation/staff auth), `notification` (SMS & push ports), `admin` (CRM orchestration, settings, audit log).
- **Shared Value Objects (`kg.tulpar.common.domain`):**
  - `Money(long minorUnits, String currency)` — immutable, `KGS` only, `HALF_UP` basis-point commission math, zero floats.
  - `GeoPoint(double lat, double lng)` — WGS84 + Bishkek service bbox validation (`42.75..42.98`, `74.40..74.75`).
  - `PhoneNumber(String e164)` — canonical `^\+996[0-9]{9}$`.
  - `RouteMetrics(int plannedDistanceMeters, int coveredDistanceMeters)` — exact integer 50% guard `covered * 2 < planned`.
- **Trip State Machine:** `CREATED -> SEARCHING_DRIVER -> DRIVER_ASSIGNED -> DRIVER_EN_ROUTE -> DRIVER_ARRIVED -> IN_PROGRESS -> COMPLETED | CANCELLED | NO_DRIVER_FOUND`. Terminal states reject all transitions with `409 INVALID_TRIP_TRANSITION`.
- **Aggregate Invariants:**
  - `Trip`: locked fare immutable; `SINGLE` has 2 stops, `B2B_BATCH` has 3–4 stops (`ORGANIZATION_INVOICE`); participant cancellation blocked at `>= 50%`; max 1 active trip per commuter & per driver.
  - `DriverProfile`: `online = true` requires `VERIFIED` + `vehicle.approved == true`; `womenVerified` controlled exclusively by CRM staff.
  - `PriceQuote`: immutable pricing snapshot (`5m` TTL), consumed at most once.
  - `DriverLedgerEntry`: append-only with snapshotted `commission_rate_bps`.
