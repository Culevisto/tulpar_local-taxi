# 09 — Authentication & Authorization

- **Dual Security Filter Chains:**
  1. `@Order(1)` Staff CRM chain (`/api/v1/admin/**`): separate CORS allowlist (`crm.tulpar.kg` / configured CRM origin), requires JWT `aud == "tulpar-crm"`, roles `ADMIN` or `MANAGER`, plus `@PreAuthorize("hasRole('ADMIN')")` on `/settings/**` and `/staff/**`.
  2. `@Order(2)` Client/Public chain (`/api/v1/**`, `/ws`): permits `/api/v1/auth/**`, `/api/v1/trips/track/*`, `/actuator/health/**`, and OpenAPI routes (non-prod only); enforces `aud == "tulpar-client"` elsewhere.
- **Phone & OTP Hardening:**
  - Normalize spaces/dashes/parens; rewrite leading `0` or `996` to `+996`; validate `^\+996[0-9]{9}$`, `libphonenumber` (`KG`), and `system_settings.allowed_kg_prefixes`.
  - Generate 6-digit OTP via `SecureRandom`; store `HMAC-SHA256(pepper, otp)`; constant-time comparison (`MessageDigest.isEqual`).
  - Bucket4j in-memory rate limits: `1/60s` and `5/hour` per phone, `20/hour` per IP; staff login max `5` failures/`15m` per email+IP (`429 RATE_LIMIT_EXCEEDED` + `Retry-After`).
- **Refresh Token Rotation & Reuse Detection:**
  - 256-bit `SecureRandom` refresh token stored as SHA-256 hash with `family_id`. Refresh marks old token `revoked_at` and issues child in the same family. Presenting a revoked token revokes the entire `family_id` and returns `401 REFRESH_TOKEN_INVALID`.
- **STOMP Channel Authorization (`ChannelInterceptor`):**
  - `CONNECT`: validates `Authorization: Bearer` or `X-Share-Token`.
  - `SUBSCRIBE`: verifies `/user/queue/trips/{tripId}` participant ownership, `/topic/track/{token}` share-token match, `/user/queue/driver/offers` `DRIVER` role.
  - `SEND /app/driver/telemetry`: requires verified online `DRIVER`.
- **Audit AOP:** `@AuditedAction(action, targetType)` executes inside the service transaction so every state-changing CRM call appends to `audit_logs`.
