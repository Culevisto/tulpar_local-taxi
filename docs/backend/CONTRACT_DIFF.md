# Tulpar Backend — API Contract Reconciliation & Diff (`docs/backend/CONTRACT_DIFF.md`)

**Date:** 2026-12-21  
**Reference Documents:**
- Master Contract: [API_CONTRACT_v1.md](../api/API_CONTRACT_v1.md) (`v1.0`)
- Generated OpenAPI 3.1 Spec: [openapi-generated.json](../api/openapi-generated.json) (`60` paths, `69` operations)
- Legacy Prototype Transition Notes: [api-changes.md](api-changes.md)

---

## 1. Contract Reconciliation Summary

All **69** REST operations across Groups A–G, all **16** canonical enums (`UserRole`, `AccountStatus`, `Gender`, `DriverVerification`, `CarClass`, `OrderType`, `PaymentMethod`, `PaymentStatus`, `TrafficSource`, `CongestionLevel`, `TripStatus`, `StopType`, `StopStatus`, `LedgerEntryType`, `ComplaintStatus`, `Platform`), all **25** RFC 7807 `ErrorCode` values, the internal FastAPI boundary (`POST /internal/v1/pricing/calculate`), and all STOMP destinations/messages match [API_CONTRACT_v1.md](../api/API_CONTRACT_v1.md).

---

## 2. Discrepancies Found & Fixed

| Item | Contract Specification | Previous Code | Resolution Applied |
|---|---|---|---|
| `GET /api/v1/admin/trips/{tripId}` | Section 9.3 specifies full `TripDto` (`TripView`) + `events[]` + `payment` + `ratings[]` + `complaints[]`. | `TripAdminDetail` returned only `(trip, events)`. | **Fixed in code:** Isolated read-only snapshots behind focused module ports (`TripAdminService` implementing `TripAdminPort`, `PaymentSnapshotQueryService`, `RatingSnapshotQueryService`) and composed `{ trip, events, payment, ratings, complaints }` in [`AdminTripQueryService`](../../tulpar-platform/backend-java/src/main/java/kg/tulpar/admin/application/AdminTripQueryService.java) for [`AdminTripController`](../../tulpar-platform/backend-java/src/main/java/kg/tulpar/admin/api/AdminTripController.java) with zero circular dependencies. |
| Internal FastAPI invalid-200 retry count | Section 11 fallback chain expects transient retries only on network/5xx errors before opening circuit breaker. | `TomTomTrafficProvider.assess` caught `KeyError`/`ValueError`/`TypeError` together with `httpx.HTTPError`, retrying malformed HTTP 200 payloads twice. | **Fixed in code:** Isolated JSON/key/type parsing errors in [`traffic.py`](../../tulpar-platform/ml-simulator-python/traffic.py) so invalid HTTP 200 responses log once and fail over immediately without wasting retry budget. |

---

## 3. Protocol & Schema Notes for Client / CRM / Flutter Teams

| Endpoint / Surface | Exact Behavior & Schema Detail | Client Action Needed |
|---|---|---|
| `GET /api/v1/trips/active` | OpenAPI lists `200` (`TripView`); runtime returns `200 OK` (`TripView`) when an active trip exists or `204 No Content` with empty body when none exists ([`TripController`](../../tulpar-platform/backend-java/src/main/java/kg/tulpar/trip/api/TripController.java#L82-L90)). | Treat both `200` and `204` as success; reconcile on startup & STOMP reconnect. |
| `POST /api/v1/payments/{paymentId}/mock-confirm` | Active in `dev`/`test`/non-`prod`; accepts `outcome: "SUCCESS" \| "FAILED"` and returns `403 FORBIDDEN` when `prod` profile is active ([`QrPaymentService`](../../tulpar-platform/backend-java/src/main/java/kg/tulpar/payment/application/QrPaymentService.java#L114-L119)). | Gate QA mock-pay UI behind non-`prod` build flavors and send `"SUCCESS"` / `"FAILED"`. |
| `GET /api/v1/admin/organizations/{orgId}/members` | Returns a JSON array (`OrganizationMemberView[]`: `{ userId, phone, firstName, lastName, addedAt }`), not a `CursorPage` envelope. | Parse as top-level JSON array. |
| `GET /api/v1/admin/staff` | Returns a JSON array (`StaffSummary[]`: `{ id, email, fullName, role, status, createdAt }`), not a `CursorPage` envelope. | Parse as top-level JSON array. |
| `GET /api/v1/admin/analytics/timeseries` | Returns a JSON array (`TimeseriesPoint[]`: `{ bucketStart, tripsCompleted, tripsCancelled, revenueMinorUnits, avgCongestionRatio, avgEtaErrorSeconds }`). | Parse as top-level JSON array (matches Section 9.7). |
| `GET /api/v1/admin/analytics/export` | `CSV` emits `snake_case` headers (`trip_id`, `planned_distance_meters`, `planned_eta_seconds`, `actual_duration_seconds`, ...); `PARQUET` uses `camelCase` Avro fields (`tripId`, `plannedDistanceMeters`, `plannedEtaSeconds`, `actualDurationSeconds`, ...). | Consume export columns according to the chosen format. |
| `GET /api/v1/admin/trips/{tripId}` nested fields | `TripAdminDetail`: `trip` (`TripView`), `events` (`TripEventView[]`), `payment` (`PaymentAdminSnapshot` \| `null`), `ratings` (`RatingSummarySnapshot[]`), `complaints` (`ComplaintSummarySnapshot[]`). | Regenerate Admin CRM TypeScript types from `docs/api/openapi-generated.json`. |
| `PUT /api/v1/drivers/me/profile` | Request field `vehicle` uses `VehiclePayload` (`make`, `model`, `year`, `color`, `plateNumber`, `carClass`). `approved` is server-managed in `VehicleSnapshot`. | Omit `approved` on `PUT` requests; read from `GET /api/v1/drivers/me`. |
| `POST /api/v1/auth/otp/request` (`dev` profile) | Structured JSON logs keep `otp`/`otpCode` redacted; when `SPRING_PROFILES_ACTIVE=dev` (Compose default), `application-dev.yml` sets `tulpar.security.dev-static-otp=123456` so local web/mobile testers can complete OTP verification cleanly (`OtpHasher` fails startup if set in `prod`). | Call `/otp/request`, then verify with `123456` against local Docker Compose (`dev`). |
| `Idempotency-Key` header | Validated programmatically as a required UUID v4 on `POST /trips`, `POST /trips/{tripId}/offers/{offerId}/accept`, `POST /trips/{tripId}/payment/qr-intent`, `POST /payments/{paymentId}/mock-confirm`, and `POST /trips/{tripId}/payment/confirm-cash`. Missing/non-UUID returns `400 VALIDATION_ERROR`; payload mismatch returns `409 IDEMPOTENCY_CONFLICT`. | Always send a fresh UUID v4 `Idempotency-Key` per user action and reuse the same UUID when retrying timeouts. |
| JSON Content-Type in OpenAPI | Controllers serialize JSON (`*/*` in SpringDoc metadata where `produces` is implicit) and `application/problem+json` on non-2xx via [`GlobalExceptionHandler`](../../tulpar-platform/backend-java/src/main/java/kg/tulpar/common/api/GlobalExceptionHandler.java). | Default client Accept/Content-Type to `application/json`; parse `application/problem+json` on non-2xx. |
| STOMP `/ws` Events | Verified server broadcasts: `/user/queue/driver/offers` (`DISPATCH_OFFER`, `DISPATCH_OFFER_CANCELLED`), `/user/queue/trips/{tripId}` (`TRIP_STATUS_CHANGED`, `DRIVER_LOCATION_UPDATED`, `PAYMENT_STATUS_CHANGED`), and `/topic/track/{token}` (`TRACK_UPDATE`, `TRACK_TERMINATED`). Client inbound telemetry destination: `/app/driver/telemetry`. | Authenticate `CONNECT` with `Authorization: Bearer <jwt>` (`COMMUTER`/`DRIVER`) or `X-Share-Token: <token>` (public share viewer). |
