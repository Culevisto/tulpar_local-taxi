# TULPAR PLATFORM — MASTER API & REAL-TIME CONTRACT (v1.0)

This document is the single source of truth between the Backend (Spring Boot + FastAPI), Web Clients (React Web Client & Admin CRM), and Mobile Client (Flutter). Frontend and Mobile developers can generate mocks/DTOs directly from this contract while backend implementation is underway.

## 1. Global Protocol Conventions

### 1.1 Base URLs & Environments

| Service / Origin | Local Dev | Production Target | JWT Audience (`aud`) |
|---|---|---|---|
| Client & Driver REST API | `http://localhost:8080/api/v1` | `https://api.tulpar.kg/api/v1` | `tulpar-client` |
| Staff CRM REST API | `http://localhost:8080/api/v1/admin` | `https://api.tulpar.kg/api/v1/admin` | `tulpar-crm` |
| WebSocket (STOMP) | `ws://localhost:8080/ws` | `wss://api.tulpar.kg/ws` | `tulpar-client` (or public for `/topic/track/{token}`) |
| OpenAPI 3 Spec | `http://localhost:8080/v3/api-docs` | Disabled in prod | — |

### 1.2 Standard HTTP Headers

| Header | Required | Rules & Format |
|---|---|---|
| `Authorization` | Protected routes | `Bearer <jwt_access_token>` |
| `Content-Type` | Mutations | `application/json` |
| `Accept-Language` | All requests | `en` or `ky` (defaults to `en`) |
| `X-Request-Id` | Recommended | Client-generated UUID v4; echoed back in response & error `traceId` |
| `Idempotency-Key` | Critical mutations | Client-generated UUID v4; required on `POST /trips`, `POST /trips/{tripId}/offers/{offerId}/accept`, `POST /trips/{tripId}/payment/qr-intent`, `POST /trips/{tripId}/payment/confirm-cash`, `POST /payments/{paymentId}/mock-confirm`. Server caches result for 24h per user + key. |
| `Date` | Response (all) | Standard HTTP UTC timestamp; clients use this to compute server clock offset for 5-min quote and 20-sec offer countdowns. |

### 1.3 Data Type Standards

- **Identifiers:** UUID v4 strings (`"550e8400-e29b-41d4-a716-446655440000"`).
- **Timestamps:** ISO-8601 UTC (`"2026-12-18T14:30:00Z"`).
- **Money:** Always integer minor units (KGS tyiyn) where `100 = 1.00 KGS`. Example: `24500 = 245.00 KGS`. Never floats.
- **Coordinates:** WGS84 decimal degrees (`lat` in `[-90, 90]`, `lng` in `[-180, 180]`; Bishkek service bbox: `lat 42.75..42.98`, `lng 74.40..74.75`).
- **Phones:** Input accepts `+996XXXXXXXXX`, `996XXXXXXXXX`, `0XXXXXXXXX` (with spaces/dashes/parentheses). Responses ALWAYS return canonical E.164 (`"+996700123456"`).

### 1.4 Cursor Pagination Contract

All list endpoints use cursor pagination:
- **Query Params:** `cursor` (opaque base64 string, omitted on page 1), `limit` (integer `1..100`, default `20`).
- **Response Envelope:**

```json
{
  "items": [],
  "pageInfo": {
    "nextCursor": "eyJjcmVhdGVkQXQiOiIyMDI2LTEyLTE4VDE0OjAwOjAwWiIsImlkIjoiLi4uIn0=",
    "hasNext": true,
    "limit": 20
  }
}
```

### 1.5 Canonical Enums (Shared Across Java, TypeScript & Dart)

```text
UserRole:             COMMUTER | DRIVER | MANAGER | ADMIN
AccountStatus:        ACTIVE | SUSPENDED | BLOCKED
Gender:               FEMALE | MALE | UNSPECIFIED
DriverVerification:   UNSUBMITTED | PENDING_VERIFICATION | VERIFIED | REJECTED | SUSPENDED
CarClass:             ECONOMY | COMFORT | BUSINESS | MINIVAN
OrderType:            SINGLE | B2B_BATCH
PaymentMethod:        CASH | MOCK_QR | ORGANIZATION_INVOICE
PaymentStatus:        PENDING | PAID | FAILED | REFUNDED
TrafficSource:        TOMTOM_LIVE | HISTORICAL_PROFILE | SYNTHETIC_FALLBACK
CongestionLevel:      FREE_FLOW | MODERATE | HEAVY | SEVERE
TripStatus:           CREATED | SEARCHING_DRIVER | DRIVER_ASSIGNED | DRIVER_EN_ROUTE |
                      DRIVER_ARRIVED | IN_PROGRESS | COMPLETED | CANCELLED | NO_DRIVER_FOUND
StopType:             PICKUP | WAYPOINT_PICKUP | WAYPOINT_DROPOFF | DROPOFF
StopStatus:           PENDING | REACHED | COMPLETED
LedgerEntryType:      CASH_COMMISSION_DEBIT | QR_TRIP_CREDIT | B2B_TRIP_CREDIT | MANUAL_ADJUSTMENT
ComplaintStatus:      OPEN | IN_REVIEW | RESOLVED | DISMISSED
Platform:             ANDROID | IOS | WEB
```

## 2. Error Contract (RFC 7807 `application/problem+json`)

Every non-2xx response returns `Content-Type: application/problem+json`:

```json
{
  "type": "https://tulpar.kg/errors/trip-cancellation-threshold-exceeded",
  "title": "Trip Cancellation Not Allowed",
  "status": 409,
  "detail": "Trip has already covered 54.2% of the planned route distance.",
  "errorCode": "TRIP_CANCELLATION_THRESHOLD_EXCEEDED",
  "traceId": "9f8c2a1b-4d3e-4b2a-9a1c-7e6f5d4c3b2a",
  "timestamp": "2026-12-18T14:32:10Z",
  "fieldErrors": [
    {
      "field": "phone",
      "code": "INVALID_KG_PHONE",
      "message": "Phone number must be a valid Kyrgyz mobile number."
    }
  ]
}
```

*(Note: `fieldErrors` is only present on 400/422 validation errors. Clients localize user-facing copy strictly by `errorCode` using `en`/`ky` dictionaries.)*

### Error Code Registry

| HTTP | `errorCode` | Trigger |
|---|---|---|
| 400 | `VALIDATION_ERROR` | Invalid field format, missing required field, invalid B2B stop count (must be 3–4). |
| 400 | `INVALID_KG_PHONE` | Fails E.164 `^\+996[0-9]{9}$`, `libphonenumber`, or configured operator prefix allowlist. |
| 400 | `OUTSIDE_SERVICE_AREA` | Origin, destination, or waypoint outside Bishkek service bounds. |
| 401 | `UNAUTHORIZED` | Missing, malformed, or expired JWT access token. |
| 401 | `INVALID_CREDENTIALS` | Wrong staff email/password. |
| 401 | `OTP_INVALID` | Wrong 6-digit OTP code. |
| 401 | `OTP_EXPIRED` | OTP exceeded 5-minute TTL. |
| 401 | `REFRESH_TOKEN_INVALID` | Refresh token expired, revoked, or reused (reuse revokes token family). |
| 403 | `FORBIDDEN` | Valid token, insufficient role or resource ownership violation. |
| 403 | `ACCOUNT_BLOCKED` | User account is suspended or blocked. |
| 403 | `WOMEN_OPTION_NOT_ELIGIBLE` | Commuter is not eligible (`gender != FEMALE`) for `womenOnly: true`. |
| 403 | `DRIVER_NOT_VERIFIED` | Unverified or suspended driver attempted to go online or accept an offer. |
| 403 | `B2B_ORG_MEMBERSHIP_REQUIRED` | Commuter is not an active member of the requested Organization. |
| 404 | `RESOURCE_NOT_FOUND` | Trip, driver, organization, entry point, or share token does not exist. |
| 409 | `ACTIVE_TRIP_ALREADY_EXISTS` | Commuter or driver already has a non-terminal trip. |
| 409 | `QUOTE_EXPIRED` | Quote passed its 5-minute TTL (`expiresAt`). |
| 409 | `OFFER_EXPIRED_OR_TAKEN` | Driver accepted an offer after 20s timeout or trip was already assigned. |
| 409 | `INVALID_TRIP_TRANSITION` | Illegal state machine transition requested. |
| 409 | `TRIP_CANCELLATION_THRESHOLD_EXCEEDED` | Commuter or driver attempted to cancel at >= 50% covered route distance. |
| 409 | `RATING_ALREADY_SUBMITTED` | User already rated this trip in this direction. |
| 409 | `IDEMPOTENCY_CONFLICT` | Same `Idempotency-Key` reused with a different request payload. |
| 410 | `SHARE_LINK_REVOKED_OR_EXPIRED` | Public Share Trip token was revoked by commuter or expired. |
| 429 | `RATE_LIMIT_EXCEEDED` | OTP cooldown, per-phone/per-IP limit, or staff login brute-force lockout (`Retry-After` header included). |
| 502 | `ROUTING_SERVICE_UNAVAILABLE` | OSRM or FastAPI pricing service failed without fallback. |
| 500 | `INTERNAL_SERVER_ERROR` | Unexpected error (no internal details exposed). |

## 3. Group A — Consumer/Driver Auth, Profile & Devices

### `POST /api/v1/auth/otp/request`
- **Auth:** Public. Rate limit: 60s resend cooldown per phone + per-IP limit.
- **Request:**
```json
{
  "phone": "0700 12-34-56",
  "intendedRole": "COMMUTER"
}
```
- **Response `200 OK`:**
```json
{
  "normalizedPhone": "+996700123456",
  "expiresInSeconds": 300,
  "resendCooldownSeconds": 60,
  "isExistingUser": true
}
```

### `POST /api/v1/auth/otp/verify`
- **Auth:** Public.
- **Request:**
```json
{
  "phone": "+996700123456",
  "otpCode": "482910",
  "role": "COMMUTER",
  "firstName": "Aibek",
  "lastName": "Toktomushev",
  "gender": "MALE"
}
```
*(Note: `role`, `firstName`, `lastName`, `gender` are required only when `isExistingUser == false`. Existing accounts ignore `role` — one account has strictly one role.)*
- **Response `200 OK`:**
```json
{
  "accessToken": "eyJhbGciOiJSUzI1NiIs...",
  "accessTokenExpiresAt": "2026-12-18T14:45:00Z",
  "refreshToken": "rt_live_8f92a0c1...",
  "refreshTokenExpiresAt": "2027-01-17T14:30:00Z",
  "user": {
    "id": "11111111-1111-4111-8111-111111111111",
    "phone": "+996700123456",
    "role": "COMMUTER",
    "firstName": "Aibek",
    "lastName": "Toktomushev",
    "gender": "MALE",
    "womenOptionEligible": false,
    "status": "ACTIVE",
    "ratingAverage": 4.92,
    "ratingCount": 38,
    "organization": {
      "id": "22222222-2222-4222-8222-222222222222",
      "name": "Bishkek Coffee Roasters LLC"
    }
  }
}
```

### `POST /api/v1/auth/refresh`
- **Auth:** Public (validates rotating refresh token).
- **Request:** `{ "refreshToken": "rt_live_8f92a0c1..." }`
- **Response `200 OK`:** Same token pair structure (`accessToken`, `accessTokenExpiresAt`, `refreshToken`, `refreshTokenExpiresAt`). Old refresh token is immediately invalidated.

### `POST /api/v1/auth/logout`
- **Auth:** `COMMUTER`, `DRIVER`.
- **Request:** `{ "refreshToken": "rt_live_8f92a0c1...", "deviceId": "pixel-8-abc" }`
- **Response `204 No Content`** (revokes refresh token and unregisters push token for `deviceId`).

### `GET /api/v1/users/me` & `PATCH /api/v1/users/me`
- **Auth:** `COMMUTER`, `DRIVER`.
- **`PATCH` Request:** `{ "firstName": "Aibek", "lastName": "Toktomushev", "preferredLocale": "ky" }`
- **Response `200 OK`:** Full `UserDto` (as in `/auth/otp/verify`).

### `POST /api/v1/devices/push-token`
- **Auth:** `COMMUTER`, `DRIVER`.
- **Request:**
```json
{
  "deviceId": "pixel-8-abc",
  "platform": "ANDROID",
  "pushToken": "fcm_token_xyz...",
  "appVersion": "1.0.0+12"
}
```
- **Response `204 No Content`**.

## 4. Group B — Geo, Micro-Addresses & Traffic Proxy

### `GET /api/v1/geo/search`
- **Auth:** `COMMUTER`, `DRIVER`, `MANAGER`, `ADMIN`.
- **Query:** `q` (min 2 chars), `lat` (optional bias), `lng` (optional bias), `limit` (default 6).
- **Response `200 OK`:**
```json
{
  "items": [
    {
      "placeId": "geo_asia_mall",
      "title": "Asia Mall",
      "subtitle": "3 Chuy / Chingiz Aitmatov Ave, Bishkek",
      "lat": 42.85591,
      "lng": 74.58524,
      "matchedEntryPoints": [
        {
          "id": "33333333-3333-4333-8333-333333333333",
          "name": "Asia Mall — Main Fountain Entrance",
          "barrierCode": null,
          "lat": 42.85612,
          "lng": 74.58560
        }
      ]
    }
  ]
}
```

### `GET /api/v1/geo/reverse`
- **Auth:** `COMMUTER`, `DRIVER`, `MANAGER`, `ADMIN`.
- **Query:** `lat`, `lng`.
- **Response `200 OK`:**
```json
{
  "formattedAddress": "148 Chuy Ave, Bishkek",
  "lat": 42.87592,
  "lng": 74.60371,
  "nearestEntryPoint": {
    "id": "44444444-4444-4444-8444-444444444444",
    "name": "TSUM — Shopokova Side Drop-off",
    "barrierCode": "#4521",
    "distanceMeters": 34,
    "lat": 42.87605,
    "lng": 74.60401
  }
}
```

### `GET /api/v1/entry-points/nearby`
- **Auth:** `COMMUTER`, `DRIVER`.
- **Query:** `lat`, `lng`, `radiusMeters` (default `500`, max `2000`).
- **Response `200 OK`:**
```json
{
  "items": [
    {
      "id": "55555555-5555-4555-8555-555555555555",
      "name": "Asanbay Residence — Gate 2",
      "address": "Tokombaev St 21/4",
      "lat": 42.81842,
      "lng": 74.62891,
      "barrierCode": "#7890",
      "driverInstructions": "Enter from South Magistral, stop before block B",
      "distanceMeters": 85
    }
  ]
}
```

### `GET /api/v1/traffic/tiles/{z}/{x}/{y}.png`
- **Auth:** `COMMUTER`, `DRIVER`, `MANAGER`, `ADMIN` (via `Authorization` header in MapLibre `transformRequest`).
- **Behavior:** Backend proxies TomTom Flow tiles (with cache + quota tracking) so API keys never reach clients. Returns `image/png` with `Cache-Control: public, max-age=60` and custom header `X-Traffic-Source: TOMTOM_LIVE | HISTORICAL_PROFILE | SYNTHETIC_FALLBACK`.

## 5. Group C — Pricing & Locked Quotes

### `POST /api/v1/pricing/quote`
- **Auth:** `COMMUTER`.
- **Business Rules:**
  - `SINGLE`: `stops` must contain exactly 2 items (`PICKUP`, `DROPOFF`).
  - `B2B_BATCH`: `stops` must contain 3 or 4 items, `organizationId` is required, and commuter must belong to that organization.
  - `womenOnly: true`: allowed only if commuter's `womenOptionEligible == true`.
  - Server calls FastAPI pricing service, persists immutable quote with 5-minute TTL, and returns locked prices for requested class (or all 4 classes if `carClass` is omitted so UI can render the class picker in one round-trip).
- **Request:**
```json
{
  "orderType": "SINGLE",
  "organizationId": null,
  "womenOnly": false,
  "stops": [
    {
      "sequence": 0,
      "type": "PICKUP",
      "lat": 42.81842,
      "lng": 74.62891,
      "address": "Asanbay Residence — Gate 2",
      "entryPointId": "55555555-5555-4555-8555-555555555555"
    },
    {
      "sequence": 1,
      "type": "DROPOFF",
      "lat": 42.87592,
      "lng": 74.60371,
      "address": "148 Chuy Ave, Bishkek",
      "entryPointId": null
    }
  ]
}
```
- **Response `200 OK`:**
```json
{
  "pricingVersion": "v1.2.0",
  "distanceMeters": 7840,
  "freeFlowDurationSeconds": 840,
  "trafficAdjustedDurationSeconds": 1290,
  "congestionRatio": 0.65,
  "congestionLevel": "MODERATE",
  "trafficSource": "TOMTOM_LIVE",
  "routePolyline": "a~l~Fjk~uOwHJy@P...",
  "expiresAt": "2026-12-18T14:35:00Z",
  "quotes": [
    {
      "quoteId": "66666666-6666-4666-8666-666666666666",
      "carClass": "ECONOMY",
      "availableDriversNearby": 6,
      "estimatedPickupSeconds": 240,
      "currency": "KGS",
      "totalAmountMinorUnits": 21500,
      "breakdown": {
        "baseFareMinorUnits": 7000,
        "distanceFareMinorUnits": 9400,
        "timeFareMinorUnits": 3100,
        "trafficAdjustmentMinorUnits": 2000,
        "multiStopFeeMinorUnits": 0
      }
    },
    {
      "quoteId": "66666666-6666-4666-8666-666666666667",
      "carClass": "COMFORT",
      "availableDriversNearby": 3,
      "estimatedPickupSeconds": 360,
      "currency": "KGS",
      "totalAmountMinorUnits": 27500,
      "breakdown": {
        "baseFareMinorUnits": 9500,
        "distanceFareMinorUnits": 11500,
        "timeFareMinorUnits": 4000,
        "trafficAdjustmentMinorUnits": 2500,
        "multiStopFeeMinorUnits": 0
      }
    }
  ]
}
```

## 6. Group D — Trips, Dispatch & Lifecycle

### Canonical `TripDto` (Returned by Create, Active, Detail & Transition Endpoints)

```json
{
  "id": "77777777-7777-4777-8777-777777777777",
  "status": "IN_PROGRESS",
  "orderType": "SINGLE",
  "carClass": "COMFORT",
  "womenOnly": false,
  "paymentMethod": "MOCK_QR",
  "paymentStatus": "PENDING",
  "currency": "KGS",
  "lockedFareMinorUnits": 27500,
  "plannedDistanceMeters": 7840,
  "coveredDistanceMeters": 3100,
  "progressPercent": 39.5,
  "cancellationAllowed": true,
  "trafficSource": "TOMTOM_LIVE",
  "routePolyline": "a~l~Fjk~uOwHJy@P...",
  "stops": [
    {
      "id": "88888888-8888-4888-8888-888888888881",
      "sequence": 0,
      "type": "PICKUP",
      "status": "COMPLETED",
      "lat": 42.81842,
      "lng": 74.62891,
      "address": "Asanbay Residence — Gate 2",
      "barrierCode": "#7890",
      "driverInstructions": "Enter from South Magistral, stop before block B",
      "contactNote": null
    },
    {
      "id": "88888888-8888-4888-8888-888888888882",
      "sequence": 1,
      "type": "DROPOFF",
      "status": "PENDING",
      "lat": 42.87592,
      "lng": 74.60371,
      "address": "148 Chuy Ave, Bishkek",
      "barrierCode": null,
      "driverInstructions": null,
      "contactNote": null
    }
  ],
  "commuter": {
    "id": "11111111-1111-4111-8111-111111111111",
    "firstName": "Aibek",
    "ratingAverage": 4.92,
    "phone": "+996700123456"
  },
  "driver": {
    "id": "99999999-9999-4999-8999-999999999999",
    "firstName": "Azamat",
    "ratingAverage": 4.97,
    "womenVerified": false,
    "phone": "+996555987654",
    "vehicle": {
      "make": "Toyota",
      "model": "Camry",
      "color": "White",
      "plateNumber": "01KG 482 ABC",
      "carClass": "COMFORT"
    },
    "currentLocation": {
      "lat": 42.84510,
      "lng": 74.61420,
      "heading": 342.0,
      "speedKmh": 38.5,
      "updatedAt": "2026-12-18T14:38:12Z"
    }
  },
  "organization": null,
  "shareTrip": {
    "active": true,
    "shareUrl": "https://tulpar.kg/track/k9s8d7f6g5...",
    "expiresAt": "2026-12-18T18:30:00Z"
  },
  "myRatingSubmitted": false,
  "timestamps": {
    "createdAt": "2026-12-18T14:31:00Z",
    "assignedAt": "2026-12-18T14:31:14Z",
    "arrivedAt": "2026-12-18T14:35:02Z",
    "startedAt": "2026-12-18T14:36:10Z",
    "completedAt": null,
    "cancelledAt": null
  }
}
```
*(Privacy rule: `commuter.phone` and `driver.phone` are populated ONLY while `status` is in `DRIVER_ASSIGNED`, `DRIVER_EN_ROUTE`, `DRIVER_ARRIVED`, `IN_PROGRESS`, and set to `null` for terminal states.)*

### `POST /api/v1/trips`
- **Auth:** `COMMUTER`. **Required Header:** `Idempotency-Key`.
- **Request:**
```json
{
  "quoteId": "66666666-6666-4666-8666-666666666667",
  "paymentMethod": "MOCK_QR",
  "comment": "Waiting by the blue gate"
}
```
*(For `B2B_BATCH`, `paymentMethod` must be `ORGANIZATION_INVOICE`.)*
- **Response `201 Created`:** `TripDto` (`status: "SEARCHING_DRIVER"`).
- **Errors:** `409 ACTIVE_TRIP_ALREADY_EXISTS`, `409 QUOTE_EXPIRED`, `403 B2B_ORG_MEMBERSHIP_REQUIRED`, `403 WOMEN_OPTION_NOT_ELIGIBLE`.

### `GET /api/v1/trips/active`
- **Auth:** `COMMUTER`, `DRIVER`.
- **Response:** `200 OK` (`TripDto`) if an active non-terminal trip exists, or `204 No Content`. *(Called on app cold start and after every STOMP reconnect.)*

### `GET /api/v1/trips`
- **Auth:** `COMMUTER`, `DRIVER` (returns own trips only).
- **Query:** `cursor`, `limit`, `status` (optional).
- **Response `200 OK`:** Cursor-paginated list of compact `TripSummaryDto` (`id`, `status`, `orderType`, `carClass`, `lockedFareMinorUnits`, `currency`, `pickupAddress`, `finalDropoffAddress`, `createdAt`, `completedAt`, `myRatingSubmitted`).

### `GET /api/v1/trips/{tripId}`
- **Auth:** `COMMUTER` or `DRIVER` (must be trip participant; else `403`).
- **Response `200 OK`:** Full `TripDto`.

### `POST /api/v1/trips/{tripId}/cancel`
- **Auth:** `COMMUTER` or `DRIVER` (must be trip participant).
- **Request:** `{ "reason": "Plans changed" }`
- **Response `200 OK`:** Updated `TripDto` (`status: "CANCELLED"`).
- **Error:** `409 TRIP_CANCELLATION_THRESHOLD_EXCEEDED` if `coveredDistanceMeters / plannedDistanceMeters >= 0.50`.

### `POST /api/v1/trips/{tripId}/offers/{offerId}/accept`
- **Auth:** Verified `DRIVER`. **Required Header:** `Idempotency-Key`.
- **Response `200 OK`:** `TripDto` (`status: "DRIVER_ASSIGNED"`).
- **Error:** `409 OFFER_EXPIRED_OR_TAKEN`, `409 ACTIVE_TRIP_ALREADY_EXISTS`.

### `POST /api/v1/trips/{tripId}/offers/{offerId}/decline`
- **Auth:** Verified `DRIVER`.
- **Request:** `{ "reason": "TOO_FAR" }` (optional).
- **Response `204 No Content`** (backend immediately dispatches offer to next eligible driver).

### `POST /api/v1/trips/{tripId}/status`
- **Auth:** Assigned `DRIVER` only.
- **Allowed Transitions:**
  - `DRIVER_ASSIGNED -> DRIVER_EN_ROUTE`
  - `DRIVER_EN_ROUTE -> DRIVER_ARRIVED`
  - `DRIVER_ARRIVED -> IN_PROGRESS`
  - `IN_PROGRESS -> COMPLETED`
- **Request:**
```json
{
  "targetStatus": "DRIVER_ARRIVED",
  "lat": 42.81845,
  "lng": 74.62889
}
```
- **Response `200 OK`:** Updated `TripDto`.

### `POST /api/v1/trips/{tripId}/stops/{stopId}/complete` (B2B Multi-Stop Progression)
- **Auth:** Assigned `DRIVER` only (when `status == IN_PROGRESS` and `orderType == B2B_BATCH`).
- **Response `200 OK`:** Updated `TripDto` with stop `status: "COMPLETED"`.

## 7. Group E — Driver Onboarding, Shift & Commission Ledger

### `GET /api/v1/drivers/me`
- **Auth:** `DRIVER`.
- **Response `200 OK`:**
```json
{
  "driverId": "99999999-9999-4999-8999-999999999999",
  "verificationStatus": "VERIFIED",
  "rejectionReason": null,
  "online": true,
  "womenVerified": false,
  "licenseNumber": "KG-12345678",
  "ratingAverage": 4.97,
  "ratingCount": 142,
  "commissionBalanceMinorUnits": -4850,
  "currency": "KGS",
  "vehicle": {
    "id": "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa",
    "make": "Toyota",
    "model": "Camry",
    "year": 2019,
    "color": "White",
    "plateNumber": "01KG 482 ABC",
    "carClass": "COMFORT",
    "approved": true
  }
}
```
*(Negative `commissionBalanceMinorUnits` indicates platform commission owed by driver from cash trips.)*

### `PUT /api/v1/drivers/me/profile`
- **Auth:** `DRIVER`.
- **Behavior:** Submits/updates license & vehicle info, moving status to `PENDING_VERIFICATION` until CRM staff approves.
- **Request:**
```json
{
  "licenseNumber": "KG-12345678",
  "vehicle": {
    "make": "Toyota",
    "model": "Camry",
    "year": 2019,
    "color": "White",
    "plateNumber": "01KG 482 ABC",
    "carClass": "COMFORT"
  }
}
```
- **Response `200 OK`:** Updated `DriverProfileDto`.

### `POST /api/v1/drivers/me/availability`
- **Auth:** `DRIVER` (must be `VERIFIED` with `vehicle.approved == true`; else `403 DRIVER_NOT_VERIFIED`).
- **Request:** `{ "online": true, "lat": 42.8746, "lng": 74.5698 }`
- **Response `200 OK`:** `{ "online": true, "updatedAt": "2026-12-18T14:00:00Z" }`.

### `GET /api/v1/drivers/me/ledger`
- **Auth:** `DRIVER`.
- **Query:** `cursor`, `limit`, `from`, `to`.
- **Response `200 OK`:** Cursor-paginated ledger entries + summary header:
```json
{
  "summary": {
    "currentBalanceMinorUnits": -4850,
    "todayEarningsMinorUnits": 185000,
    "todayCommissionMinorUnits": 5550,
    "todayCompletedTrips": 7,
    "currency": "KGS"
  },
  "items": [
    {
      "id": "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb",
      "tripId": "77777777-7777-4777-8777-777777777777",
      "type": "CASH_COMMISSION_DEBIT",
      "amountMinorUnits": -825,
      "commissionRatePercent": 3.0,
      "tripFareMinorUnits": 27500,
      "createdAt": "2026-12-18T14:52:00Z"
    }
  ],
  "pageInfo": { "nextCursor": null, "hasNext": false, "limit": 20 }
}
```

## 8. Group F — Payments, Ratings, Complaints & Public Share Trip

### `POST /api/v1/trips/{tripId}/payment/qr-intent`
- **Auth:** `COMMUTER` (trip owner, `paymentMethod == MOCK_QR`). **Required Header:** `Idempotency-Key`.
- **Response `200 OK`:**
```json
{
  "paymentId": "cccccccc-cccc-4ccc-8ccc-cccccccccccc",
  "provider": "MOCK_QR",
  "status": "PENDING",
  "amountMinorUnits": 27500,
  "currency": "KGS",
  "qrPayload": "tulpar://mock-pay?paymentId=cccccccc-cccc-4ccc-8ccc-cccccccccccc&amount=27500",
  "expiresAt": "2026-12-18T15:05:00Z"
}
```

### `POST /api/v1/payments/{paymentId}/mock-confirm`
- **Auth:** `COMMUTER` (trip owner; active in `dev`/`demo`/`staging` profiles). **Required Header:** `Idempotency-Key`.
- **Request:** `{ "outcome": "SUCCESS" }` (`SUCCESS` or `FAILED` for QA testing).
- **Response `200 OK`:** `{ "paymentId": "...", "status": "PAID", "paidAt": "2026-12-18T14:53:00Z" }`.

### `POST /api/v1/trips/{tripId}/payment/confirm-cash`
- **Auth:** Assigned `DRIVER` (when `paymentMethod == CASH` and trip is `IN_PROGRESS` or `COMPLETED`). **Required Header:** `Idempotency-Key`.
- **Response `200 OK`:** `{ "paymentId": "...", "status": "PAID", "commissionDebitedMinorUnits": 825, "paidAt": "2026-12-18T14:53:00Z" }`.

### `POST /api/v1/trips/{tripId}/ratings`
- **Auth:** `COMMUTER` or `DRIVER` (participant of `COMPLETED` trip; once per direction).
- **Request:** `{ "score": 5, "comment": "Very clean car, knew the exact gate." }` (`score`: integer `1..5`).
- **Response `201 Created`:** `{ "id": "...", "tripId": "...", "score": 5, "comment": "...", "createdAt": "..." }`.

### `POST /api/v1/complaints`
- **Auth:** `COMMUTER`, `DRIVER`.
- **Request:**
```json
{
  "tripId": "77777777-7777-4777-8777-777777777777",
  "category": "SAFETY",
  "description": "Driver took an unrequested detour."
}
```
- **Response `201 Created`:** `{ "id": "...", "status": "OPEN", "createdAt": "..." }`.

### `POST /api/v1/trips/{tripId}/share` & `DELETE /api/v1/trips/{tripId}/share`
- **Auth:** `COMMUTER` (trip owner).
- **`POST` Response `201 Created`:** `{ "token": "k9s8d7f6g5...", "shareUrl": "https://tulpar.kg/track/k9s8d7f6g5...", "expiresAt": "2026-12-18T18:30:00Z" }`.
- **`DELETE` Response `204 No Content`** (immediately revokes token).

### `GET /api/v1/trips/track/{token}` (PUBLIC — NO AUTH)
- **Auth:** None.
- **Response `200 OK` (Active Trip):**
```json
{
  "status": "IN_PROGRESS",
  "driverFirstName": "Azamat",
  "vehicle": {
    "make": "Toyota",
    "model": "Camry",
    "color": "White",
    "plateNumber": "01KG 482 ABC"
  },
  "pickupAddress": "Asanbay Residence — Gate 2",
  "dropoffAddress": "148 Chuy Ave, Bishkek",
  "progressPercent": 62.0,
  "etaSeconds": 420,
  "routePolyline": "a~l~Fjk~uOwHJy@P...",
  "driverLocation": {
    "lat": 42.85910,
    "lng": 74.60950,
    "heading": 350.0,
    "updatedAt": "2026-12-18T14:44:00Z"
  },
  "completedAt": null
}
```
- **Response `200 OK` (Completed Trip — Privacy Redacted):**
```json
{
  "status": "COMPLETED",
  "driverFirstName": "Azamat",
  "vehicle": {
    "make": "Toyota",
    "model": "Camry",
    "color": "White",
    "plateNumber": "01KG 482 ABC"
  },
  "pickupAddress": "Asanbay Residence — Gate 2",
  "dropoffAddress": "148 Chuy Ave, Bishkek",
  "progressPercent": 100.0,
  "etaSeconds": null,
  "routePolyline": null,
  "driverLocation": null,
  "completedAt": "2026-12-18T14:51:30Z"
}
```
*(Strict invariant: NEVER contains any phone numbers, commuter last name, fare, or barrier code. Returns `410 SHARE_LINK_REVOKED_OR_EXPIRED` if revoked/expired.)*

## 9. Group G — Admin & Manager CRM API (`/api/v1/admin/**`)

All endpoints below enforce JWT audience `tulpar-crm`, CORS restricted to the CRM domain, and automatically write an immutable Audit Log entry on every `POST`/`PUT`/`PATCH`/`DELETE`.

### 9.1 Staff Auth
- `POST /api/v1/admin/auth/login` — Request: `{ "email": "ops@tulpar.kg", "password": "..." }`. Response `200 OK`: `{ accessToken, accessTokenExpiresAt, refreshToken, refreshTokenExpiresAt, staff: { id, email, fullName, role: "ADMIN" | "MANAGER" } }`.
- `POST /api/v1/admin/auth/refresh` — Rotating refresh token.
- `POST /api/v1/admin/auth/logout` — Revokes staff refresh token (`204`).

### 9.2 Drivers & Verification (`MANAGER`, `ADMIN`)
- `GET /api/v1/admin/drivers` — Query: `status`, `womenVerified`, `search` (phone/plate/name), `cursor`, `limit`.
- `GET /api/v1/admin/drivers/{driverId}` — Full profile, vehicle, stats, recent ledger entries.
- `POST /api/v1/admin/drivers/{driverId}/verify` — Request: `{ "approveVehicle": true, "womenVerified": false, "note": "Docs verified in office" }`. Response `200 OK`.
- `POST /api/v1/admin/drivers/{driverId}/reject` — Request: `{ "reason": "Expired driver license" }` (mandatory).
- `POST /api/v1/admin/drivers/{driverId}/suspend` — Request: `{ "reason": "Safety complaint #412" }` (mandatory; revokes tokens & forces driver offline).
- `PATCH /api/v1/admin/drivers/{driverId}/women-verified` — Request: `{ "womenVerified": true, "reason": "In-person verification completed" }`.

### 9.3 Trips & Force-Cancel (`MANAGER`, `ADMIN`)
- `GET /api/v1/admin/trips` — Query: `status`, `orderType`, `from`, `to`, `search`, `cursor`, `limit`.
- `GET /api/v1/admin/trips/{tripId}` — Full `TripDto` + append-only `events[]` timeline + payment + ratings + complaints.
- `POST /api/v1/admin/trips/{tripId}/force-cancel` — Bypasses the 50% rule. Request: `{ "reason": "Vehicle breakdown reported by driver at 68% route" }` (min 10 chars, mandatory). Response `200 OK` (`TripDto`).

### 9.4 B2B Organizations (`MANAGER`, `ADMIN`)
- `GET /api/v1/admin/organizations` & `POST /api/v1/admin/organizations` — Request: `{ "name": "Bishkek Coffee Roasters LLC", "taxId": "01234567890123", "billingEmail": "finance@roasters.kg", "contactPhone": "+996555111222" }`.
- `PATCH /api/v1/admin/organizations/{orgId}` — Update details or active status.
- `GET /api/v1/admin/organizations/{orgId}/members`, `POST .../members` (`{ "phone": "+996700123456" }`), `DELETE .../members/{userId}`.
- `GET /api/v1/admin/organizations/{orgId}/invoices` — Cursor-paginated B2B billing records (`invoiceId`, `periodStart`, `periodEnd`, `tripCount`, `totalAmountMinorUnits`, `status`).

### 9.5 Micro-Addresses (`EntryPoint`) CRUD (`MANAGER`, `ADMIN`)
- `GET /api/v1/admin/entry-points` — Query: `search`, `cursor`, `limit`.
- `POST /api/v1/admin/entry-points` & `PATCH /api/v1/admin/entry-points/{id}`:
```json
{
  "nameEn": "Asanbay Residence — Gate 2",
  "nameKy": "Асанбай Резиденс — 2-дарбаза",
  "address": "Tokombaev St 21/4",
  "lat": 42.81842,
  "lng": 74.62891,
  "barrierCode": "#7890",
  "driverInstructionsEn": "Enter from South Magistral, stop before block B",
  "driverInstructionsKy": "Түштүк магистралдан кирип, Б блогунун алдында токтоңуз"
}
```
- `DELETE /api/v1/admin/entry-points/{id}` — Soft delete (`204 No Content`).

### 9.6 Complaints, User Blocking & Audit Log (`MANAGER`, `ADMIN`)
- `GET /api/v1/admin/complaints` — Query: `status`, `cursor`, `limit`.
- `PATCH /api/v1/admin/complaints/{id}` — Request: `{ "status": "RESOLVED", "resolutionNote": "Driver warned and trip refunded" }`.
- `POST /api/v1/admin/users/{userId}/block` & `/unblock` — Request: `{ "reason": "Repeated abusive behavior" }` (mandatory; immediately revokes all active refresh tokens).
- `GET /api/v1/admin/audit-logs` — Query: `actorId`, `action`, `targetType`, `from`, `to`, `cursor`, `limit`.

### 9.7 Analytics Read Model & ML Export (`MANAGER`, `ADMIN`)
- `GET /api/v1/admin/analytics/summary?from=2026-12-01T00:00:00Z&to=2026-12-18T23:59:59Z`
```json
{
  "totalTrips": 1482,
  "completedTrips": 1310,
  "cancelledTrips": 134,
  "noDriverFoundTrips": 38,
  "completionRatePercent": 88.39,
  "grossMerchandiseValueMinorUnits": 34250000,
  "platformCommissionMinorUnits": 1027500,
  "averageEtaErrorSeconds": 94.5,
  "activeDriversOnlineNow": 47,
  "currency": "KGS"
}
```
- `GET /api/v1/admin/analytics/timeseries?from=...&to=...&granularity=HOUR|DAY` — Array of `{ bucketStart, tripsCompleted, tripsCancelled, revenueMinorUnits, avgCongestionRatio, avgEtaErrorSeconds }`.
- `GET /api/v1/admin/analytics/export?dataset=TRIPS|TELEMETRY&format=CSV|PARQUET&from=...&to=...` — Returns streaming file download (`Content-Disposition: attachment; filename="tulpar_trips_2026-12.parquet"`).

### 9.8 System Settings & Staff Management (`ADMIN` ONLY — returns `403` for `MANAGER`)
- `GET /api/v1/admin/settings` & `PATCH /api/v1/admin/settings`:
```json
{
  "commissionRatePercent": 3.0,
  "dispatchOfferTimeoutSeconds": 20,
  "quoteTtlSeconds": 300,
  "allowedKgPhonePrefixes": ["220","221","222","223","224","225","226","227","500","501","502","503","504","505","507","508","509","550","551","552","553","554","555","556","557","558","559","700","701","702","703","704","705","706","707","708","709","755","770","771","772","773","774","775","776","777","778","779","990","995","997","998","999"]
}
```
- `GET /api/v1/admin/staff`, `POST /api/v1/admin/staff` (`{ "email", "fullName", "role": "MANAGER" | "ADMIN", "temporaryPassword" }`), `PATCH /api/v1/admin/staff/{staffId}/status` (`{ "status": "ACTIVE" | "SUSPENDED" }`).

## 10. Group H — Real-Time WebSocket (STOMP) Contract

### 10.1 Connection & Authentication
- **Endpoint:** `wss://<host>/ws` (raw WebSocket preferred for mobile + web; SockJS disabled unless specifically required).
- **STOMP `CONNECT` Headers:**
  - Authenticated clients (`COMMUTER`, `DRIVER`): `Authorization: Bearer <accessToken>`
  - Public Share Trip viewer: `X-Share-Token: <token>` (grants subscribe access ONLY to `/topic/track/{token}`).
- **Heartbeats:** `10000,10000` (10s client/server).
- **Reconnect Protocol:** Exponential backoff (`1s, 2s, 4s, 8s, 15s, max 30s`). On every reconnect, client MUST re-subscribe and execute `GET /api/v1/trips/active` (or `GET /api/v1/trips/track/{token}`) to reconcile missed transitions.

### 10.2 Client → Server (`SEND`)
- **Destination:** `/app/driver/telemetry` (`DRIVER` role only, when `online == true`).
- **Cadence:** Every `3s` while moving (`> 5m`), every `15s` stationary.
```json
{
  "lat": 42.84510,
  "lng": 74.61420,
  "heading": 342.0,
  "speedKmh": 38.5,
  "accuracyMeters": 6.2,
  "recordedAt": "2026-12-18T14:38:12Z"
}
```

### 10.3 Server → Client (`SUBSCRIBE`)
1. **Driver Dispatch Offers** — `/user/queue/driver/offers` (`DRIVER` only):
```json
{
  "eventType": "DISPATCH_OFFER",
  "offerId": "dddddddd-dddd-4ddd-8ddd-dddddddddddd",
  "tripId": "77777777-7777-4777-8777-777777777777",
  "orderType": "SINGLE",
  "carClass": "COMFORT",
  "womenOnly": false,
  "lockedFareMinorUnits": 27500,
  "currency": "KGS",
  "pickupDistanceMeters": 920,
  "pickupEtaSeconds": 180,
  "tripDistanceMeters": 7840,
  "pickup": {
    "address": "Asanbay Residence — Gate 2",
    "barrierCode": "#7890",
    "lat": 42.81842,
    "lng": 74.62891
  },
  "stopsCount": 2,
  "expiresAt": "2026-12-18T14:31:20Z"
}
```
*(If an offer expires or is cancelled while open on screen, server pushes `{ "eventType": "DISPATCH_OFFER_CANCELLED", "offerId": "...", "reason": "TIMEOUT" | "COMMUTER_CANCELLED" }`.)*

2. **Active Trip Live Updates** — `/user/queue/trips/{tripId}` (Trip `COMMUTER` & Assigned `DRIVER`):
- State Change Event:
```json
{
  "eventType": "TRIP_STATUS_CHANGED",
  "tripId": "77777777-7777-4777-8777-777777777777",
  "previousStatus": "DRIVER_ARRIVED",
  "status": "IN_PROGRESS",
  "cancellationAllowed": true,
  "progressPercent": 0.0,
  "timestamp": "2026-12-18T14:36:10Z"
}
```
- Driver Telemetry Broadcast (throttled ~1–2s to commuter):
```json
{
  "eventType": "DRIVER_LOCATION_UPDATED",
  "tripId": "77777777-7777-4777-8777-777777777777",
  "lat": 42.84510,
  "lng": 74.61420,
  "heading": 342.0,
  "speedKmh": 38.5,
  "etaSeconds": 420,
  "coveredDistanceMeters": 3950,
  "progressPercent": 50.4,
  "cancellationAllowed": false,
  "timestamp": "2026-12-18T14:40:05Z"
}
```
- Payment Update Event:
```json
{
  "eventType": "PAYMENT_STATUS_CHANGED",
  "tripId": "77777777-7777-4777-8777-777777777777",
  "paymentId": "cccccccc-cccc-4ccc-8ccc-cccccccccccc",
  "paymentStatus": "PAID",
  "timestamp": "2026-12-18T14:53:00Z"
}
```

3. **Public Share Trip Stream** — `/topic/track/{token}` (Unauthenticated Viewer):
- While active: `{ "eventType": "TRACK_UPDATE", "status": "IN_PROGRESS", "lat": 42.85910, "lng": 74.60950, "heading": 350.0, "etaSeconds": 420, "progressPercent": 62.0, "timestamp": "..." }`.
- On completion or revocation: `{ "eventType": "TRACK_TERMINATED", "status": "COMPLETED" | "CANCELLED" | "REVOKED", "completedAt": "2026-12-18T14:51:30Z" }` (server closes subscription; zero coordinates sent).

## 11. Internal Service Boundary (Spring Boot → FastAPI Pricing Engine)

Not exposed publicly; used between the Spring Boot `pricing` module and Python FastAPI service:

`POST http://ml-simulator-python:8000/internal/v1/pricing/calculate`

Request:
```json
{
  "stops": [
    { "lat": 42.81842, "lng": 74.62891 },
    { "lat": 42.87592, "lng": 74.60371 }
  ],
  "carClasses": ["ECONOMY", "COMFORT", "BUSINESS", "MINIVAN"],
  "orderType": "SINGLE",
  "timestampUtc": "2026-12-18T14:30:00Z"
}
```

Response `200 OK`: Returns `pricingVersion`, `distanceMeters`, `freeFlowDurationSeconds`, `trafficAdjustedDurationSeconds`, `congestionRatio`, `congestionLevel`, `trafficSource`, `routePolyline`, and `estimates[]` per `carClass` in integer KGS minor units. Spring Boot owns persisting the quote (`quoteId`, `expiresAt`), checking nearby PostGIS drivers (`availableDriversNearby`), and enforcing business rules (`WOMEN`, `B2B_BATCH` org membership).
