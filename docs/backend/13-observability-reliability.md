# 13 — Observability & Reliability

- **Structured JSON Logging (`logback-spring.xml` + `logstash-logback-encoder`):**
  - Emits `timestamp`, `level`, `logger`, `traceId`, `requestId`, `userId`, `role`, `message`.
  - Custom redaction converter/filter masks `Authorization`, `otpCode`, `refreshToken`, `password`, and JWT bearer strings before log emission.
- **Health Probes (Spring Actuator):**
  - `/actuator/health/liveness` and `/actuator/health/readiness` (verifying PostgreSQL/PostGIS and FastAPI pricing service reachability).
- **Micrometer Prometheus Metrics (`/actuator/prometheus`):**
  - `tulpar.trips.created.total{orderType,carClass}`
  - `tulpar.dispatch.offer.outcome{result}` (`accepted` | `declined` | `expired`)
  - `tulpar.dispatch.assignment.duration` (timer)
  - `tulpar.traffic.provider.requests{provider,status}` & `tulpar.traffic.quota.used`
  - `tulpar.stomp.active.sessions`
  - `tulpar.eta.error.seconds` (distribution summary recorded on trip completion)
