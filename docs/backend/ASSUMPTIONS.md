# Tulpar Backend Confirmed & Unconfirmed Assumptions

## Confirmed Scope & Invariants
1. **Target Geography:** Bishkek, Kyrgyzstan service bounding box (`lat` in `[42.75, 42.98]`, `lng` in `[74.40, 74.75]`).
2. **Roles & Account Isolation:** `COMMUTER`, `DRIVER`, `MANAGER`, `ADMIN`. Strictly one role per account. Staff authenticate separately on `/api/v1/admin/**` (`aud = tulpar-crm`); commuters and drivers authenticate via Kyrgyz phone + OTP (`aud = tulpar-client`).
3. **Money & Precision:** All monetary values are stored and transmitted as integer minor units (`BIGINT`, KGS tyiyn where `100 = 1.00 KGS`); commission rates are stored in basis points (`300 = 3.00%`) and rounded with `RoundingMode.HALF_UP`.
4. **Excluded Features:** No bidding/auctions, no `BIDDING` state, no counter-offers, no driver `STEALTH` / "On the way home" modes, and no modifications to legacy surge-zone UI (`tulpar-platform/frontend-map/index.html` stays untouched).
5. **Infrastructure:** PostgreSQL 16 + PostGIS 3.4, Caffeine + Bucket4j in-memory caches/rate limits, Spring `ApplicationEventPublisher`, and Spring built-in simple STOMP broker (no Kafka, no Redis).

## Recorded Operational Assumptions
1. **Scale Target:** Up to 500 concurrent online drivers (3s telemetry while moving, 15s stationary) and 100 concurrent active trips on a single-host Docker Compose deployment (4 vCPU / 8 GB RAM).
2. **Driver Verification (MVP):** Structured profile and vehicle fields (`PUT /api/v1/drivers/me/profile`) reviewed by CRM staff; binary document image storage is deferred unless object storage is added later.
3. **B2B Batching:** A commuter may belong to at most 1 active `Organization` in MVP; `B2B_BATCH` trips require 3–4 stops and `paymentMethod = ORGANIZATION_INVOICE`, generating an `organization_invoices` record on trip completion.
4. **WOMEN Safety Option:** Available only when `commuter.gender == FEMALE` (`womenOptionEligible == true`) and matches only drivers with CRM-verified `women_verified == true`.
5. **Default Timings & Retention:**
   - Locked quote TTL: `300s` (5 minutes), configurable by `ADMIN`.
   - Sequential dispatch offer timeout: `20s`, configurable by `ADMIN`.
   - Default platform commission: `3.0%` (`300 bps`), configurable by `ADMIN`.
   - Share Trip token TTL: expires 4 hours post-trip completion (or upon explicit revocation).
   - Raw `trip_telemetry_points` retention: `90 days` (pruned in batches); aggregated trip analytics retained indefinitely.
6. **Notification & SMS Ports:** Dev/test profiles use `LoggingSmsGateway` (fails startup if accidentally activated in `prod`) and `LoggingNotificationAdapter` (FCM-ready `NotificationPort` abstraction).
7. **Java Runtime Target:** Maven compiles Java 21 bytecode (`<maven.compiler.release>21</maven.compiler.release>`), without Lombok in production modules so compilation succeeds cleanly on both JDK 21 and JDK 27.
