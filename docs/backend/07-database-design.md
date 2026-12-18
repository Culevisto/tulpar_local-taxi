# 07 — Database Design (PostgreSQL 16 + PostGIS 3.4)

- **Schema Management:** Flyway exclusively (`spring.jpa.hibernate.ddl-auto=validate`). Dev seeds live in `classpath:db/seed/R__dev_seed_bishkek.sql` and run only under the `dev` profile.
- **Flyway Migration Plan:**
  - `V1__enable_postgis_and_settings.sql` (`postgis` extension, `system_settings` with default commission `300 bps`, `20s` offer timeout, `300s` quote TTL, allowed KG prefixes).
  - `V2__identity_and_staff.sql` (`users`, `otp_challenges`, `refresh_tokens`, `device_push_tokens`, `staff_users`, `audit_logs`).
  - `V3__drivers_vehicles_and_entry_points.sql` (`driver_profiles` with `FILLFACTOR=70`, `vehicles`, `entry_points`, GiST spatial indexes).
  - `V4__organizations_and_quotes.sql` (`organizations`, `organization_members`, `price_quotes`).
  - `V5__trips_stops_offers_and_telemetry.sql` (`trips`, `trip_stops`, `dispatch_offers`, `trip_events`, `trip_telemetry_points`, `idempotency_keys`, partial unique indexes `ux_trips_active_commuter`, `ux_trips_active_driver`, `ux_offers_pending_driver`).
  - `V6__payments_ledger_and_invoices.sql` (`payments`, `driver_ledger_entries`, `organization_invoices`).
  - `V7__sharing_ratings_complaints_and_audit.sql` (`trip_share_tokens`, `ratings`, `complaints`).
  - `V8__analytics_views.sql` (`v_trip_analytics`, `v_ml_eta_training_features`).
- **Critical SQL Invariants:**
  - Partial unique indexes guarantee max 1 active trip per commuter/driver and max 1 `PENDING` dispatch offer per driver.
  - GiST indexes on `driver_profiles(last_location)` and `entry_points(location)` accelerate `ST_DWithin`.
  - `driver_profiles` uses `FILLFACTOR=70` to allow PostgreSQL HOT updates during frequent GPS updates.
  - `trip_telemetry_points` records points only while a trip is active (`IN_PROGRESS`), pruned past 90 days.
