# 01 — Product Context

- **Product:** Tulpar — hyper-local ride-hailing and B2B multi-stop delivery platform for Bishkek, Kyrgyzstan (`lat 42.75..42.98`, `lng 74.40..74.75`).
- **Actors & Strict Role Separation (1 account = 1 role):**
  - `COMMUTER`: books `SINGLE` (2 stops) and `B2B_BATCH` (3–4 stops, requires `Organization` membership) rides, uses `WOMEN` safety filter if `gender == FEMALE`, pays via `CASH`, `MOCK_QR`, or `ORGANIZATION_INVOICE`, manages `Share Trip` links, submits ratings/complaints.
  - `DRIVER`: onboards license & vehicle, verified by CRM staff (including `womenVerified` flag), streams GPS over STOMP, receives sequential `20s` offers, drives trip state machine, confirms cash payments, views append-only commission ledger.
  - `MANAGER` & `ADMIN`: authenticate separately on `/api/v1/admin/**` (`aud = tulpar-crm`). Manage driver verification, `EntryPoint` CRUD, B2B organizations/invoices, complaints/user blocking, force-cancel (`>= 50%`), audit logs, analytics/ML exports. `ADMIN` exclusively manages `system_settings` and staff accounts.
- **Localization:** Backend stores bilingual `en`/`ky` fields on `entry_points` (`nameEn`, `nameKy`, `driverInstructionsEn`, `driverInstructionsKy`), honors `Accept-Language: en|ky`, and emits stable `errorCode`s in RFC 7807 `ProblemDetail` payloads.
- **Excluded Scope:** No bidding/auctions, no `STEALTH`/"On the way home" driver modes, no modifications to legacy surge zones or `tulpar-platform/frontend-map/index.html`.
