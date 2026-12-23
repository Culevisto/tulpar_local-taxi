# 10 — Critical Business Workflows

1. **Idempotent Trip Creation (`POST /api/v1/trips`):**
   - Check `(user_id, idempotency_key)`: identical hash returns cached `201`; different payload throws `409 IDEMPOTENCY_CONFLICT`.
   - Lock `price_quotes FOR UPDATE`: verify `commuter_id`, `consumed_at IS NULL`, `expires_at > now()`, mark `consumed_at = now()`.
   - Insert `trips` (`SEARCHING_DRIVER`), `trip_stops`, initial `trip_events`, `idempotency_keys`; `ux_trips_active_commuter` maps conflict to `409 ACTIVE_TRIP_ALREADY_EXISTS`.
   - Publish `TripCreatedEvent` (`AFTER_COMMIT`) to trigger sequential dispatch.
2. **Race-Safe Sequential Dispatch (`20s` Timeout):**
   - PostGIS `ST_DWithin(last_location, pickup, 5000)` finds nearest verified, free, online driver matching `car_class`, `women_verified` (if `women_only`), with no active trip, no pending offer, and not already offered this trip.
   - Insert 1 `PENDING` `dispatch_offers` row (`ux_offers_pending_driver`, `expires_at = now + 20s`); push STOMP `/user/queue/driver/offers`.
   - Both `acceptOffer` and `expireTimedOutOffers` lock `trips FOR UPDATE` before `dispatch_offers FOR UPDATE` (`@Version` + consistent lock order).
3. **Telemetry Ingestion & 50% Cancellation Guard:**
   - Filter points with `accuracyMeters > 100` or implied speed `> 160 km/h`; update `driver_profiles.last_location`.
   - During `IN_PROGRESS`, accumulate PostGIS geodesic segment distance (ignoring `< 3m` jitter, capped at `1.5 * plannedDistanceMeters`), append `trip_telemetry_points`, compute `cancellationAllowed = (covered * 2 < planned)`, and broadcast throttled `1–2s` STOMP updates.
   - Participant cancellation locks `trips FOR UPDATE` and rejects if `covered_distance_meters * 2 >= planned_distance_meters` (`409 TRIP_CANCELLATION_THRESHOLD_EXCEEDED`).
4. **Completion, Payment & Commission Ledger:**
   - `commissionMinor = BigDecimal(tripFareMinor).multiply(bps).divide(10000, 0, HALF_UP)`.
   - `CASH` (`confirm-cash`) posts `CASH_COMMISSION_DEBIT` (`-commissionMinor`); `MOCK_QR` (`mock-confirm`) posts `QR_TRIP_CREDIT` (`+(tripFareMinor - commissionMinor)`); `B2B_BATCH` creates `organization_invoices` + `B2B_TRIP_CREDIT`. Emit `PAYMENT_STATUS_CHANGED` via STOMP.
