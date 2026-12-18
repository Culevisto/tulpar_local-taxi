# 11 — External Integrations

| Integration | Owner | Secret Handling | Cache / Timeout / Retry | Fallback Strategy |
|---|---|---|---|---|
| **TomTom Traffic API** (Flow Segment & Flow Tiles) | FastAPI (segments) + Java `geo` (tile proxy) | `TOMTOM_API_KEY` env var only (never sent to clients) | Segments `120s` cache, tiles `60s` Caffeine cache; `1.5s` connect, `2.5s` read, 1 retry on 5xx; Micrometer quota counter | Resilience4j / Python circuit breaker -> `TomTomTrafficProvider -> HistoricalProfileTrafficProvider -> SyntheticTrafficProvider`; tile proxy falls back to transparent/synthetic PNG with `X-Traffic-Source: SYNTHETIC_FALLBACK`. |
| **OSRM Router** | FastAPI | Self-hosted `osrm-backend` (`OSRM_URL`, optional Compose profile) | `60s` rounded-coord route cache, `2s` timeout, 1 retry | Falls back to Bishkek Manhattan road factor (`1.35x`) + encoded polyline if OSRM is unreachable (`502` only if strict routing required). |
| **Geocoding Proxy** (TomTom Search / Nominatim) | Java `geo` | `TOMTOM_API_KEY` or compliant Nominatim `User-Agent` | `10m` Caffeine cache, `2s` timeout, `1 req/s` limiter for Nominatim | Local `entry_points` prefix/spatial match fallback. |
| **SMS Gateway** | Java `notification` | `SmsGateway` port | `3s` timeout | `LoggingSmsGateway` in `dev`/`test` (startup fails if active in `prod`); `502` on real gateway failure. |
| **Payment Gateway** | Java `payment` | `PaymentGateway` port | — | `MockQrPaymentGateway` supporting `SUCCESS` / `FAILED` in non-prod QA flows. |
| **Push Notifications** | Java `notification` | `NotificationPort` | `@Async` post-commit | `LoggingNotificationAdapter` (FCM-ready); failures logged as warnings, never break trip transactions. |
