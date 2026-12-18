# 06 — Module Specification (`kg.tulpar.*`)

| Module | Owns | Public Ports / Services Exposed | Allowed Module Dependencies |
|---|---|---|---|
| `common` | `Money`, `GeoPoint`, `PhoneNumber`, `ErrorCode`, `TulparException`, `ProblemDetailAdvice`, `CursorPage`, `Clock` | All shared value objects & helpers | None |
| `identity` | `users`, `otp_challenges`, `refresh_tokens`, `device_push_tokens`, JWT & phone validation | `UserQueryPort`, `AuthTokenRevocationPort`, `PhoneNumberValidator` | `common`, `notification` |
| `notification` | `SmsGateway`, `NotificationPort`, dev logging adapters | `SmsGateway`, `NotificationPort` | `common` |
| `geo` | `entry_points`, `ST_DWithin` queries, `/geo/search`, `/geo/reverse`, `/traffic/tiles` proxy | `EntryPointQueryPort`, `GeoService` | `common` |
| `organization` | `organizations`, `organization_members`, `organization_invoices` | `OrganizationMembershipPort`, `B2BInvoicePort` | `common`, `identity` |
| `driver` | `driver_profiles`, `vehicles`, verification & online/location state | `DriverDispatchQueryPort`, `DriverAvailabilityPort`, `DriverAdminPort` | `common`, `identity`, `geo` |
| `pricing` | `price_quotes`, FastAPI HTTP client | `PricingQuotePort` | `common`, `geo`, `driver`, `organization`, `identity` |
| `trip` | `trips`, `trip_stops`, `trip_events`, `trip_telemetry_points`, `dispatch_offers`, `idempotency_keys`, STOMP handlers | `TripQueryPort`, `TripAdminPort`, domain events | `common`, `pricing`, `driver`, `geo`, `identity`, `organization` |
| `payment` | `payments`, `driver_ledger_entries`, `PaymentGateway`, `MockQrPaymentGateway` | `PaymentQueryPort`, `DriverLedgerPort` | `common`, `trip`, `organization`, `identity` |
| `rating` | `ratings`, `complaints` | `RatingAdminPort`, `ComplaintQueryPort` | `common`, `trip`, `identity` |
| `sharing` | `trip_share_tokens`, public `/trips/track/{token}` & STOMP `/topic/track/{token}` | `ShareTripQueryPort` | `common`, `trip` |
| `analytics` | Read-only SQL views (`v_trip_analytics`, `v_ml_eta_training_features`), CSV/Parquet export | `AnalyticsQueryPort` | `common` |
| `admin` | `staff_users`, `system_settings`, `audit_logs`, `@AuditedAction` AOP, `/api/v1/admin/**` | `SystemSettingsPort`, `StaffAuthService` | `common`, `identity`, `driver`, `geo`, `organization`, `trip`, `payment`, `rating`, `analytics` |
