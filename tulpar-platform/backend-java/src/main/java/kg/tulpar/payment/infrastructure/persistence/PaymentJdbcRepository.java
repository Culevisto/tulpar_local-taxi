package kg.tulpar.payment.infrastructure.persistence;

import com.fasterxml.jackson.databind.ObjectMapper;
import kg.tulpar.common.api.CursorCodec;
import kg.tulpar.common.api.CursorPage;
import kg.tulpar.common.api.PageInfo;
import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.Money;
import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.common.domain.enums.LedgerEntryType;
import kg.tulpar.common.domain.enums.PaymentMethod;
import kg.tulpar.common.domain.enums.PaymentStatus;
import kg.tulpar.driver.domain.DriverFinanceLookupPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class PaymentJdbcRepository {

    public record PaymentRow(
            UUID id,
            UUID tripId,
            PaymentMethod method,
            PaymentStatus status,
            long amountMinorUnits,
            String currency,
            String providerRef,
            String qrPayload,
            Instant expiresAt,
            Instant paidAt,
            long version,
            Instant createdAt
    ) {
    }

    public record LedgerRow(
            UUID id,
            UUID driverId,
            UUID tripId,
            LedgerEntryType entryType,
            long amountMinorUnits,
            int commissionRateBps,
            Long tripFareMinorUnits,
            Instant createdAt
    ) {
        public double commissionRatePercent() {
            return commissionRateBps / 100.0;
        }
    }

    public record LedgerSummaryRow(
            long currentBalanceMinorUnits,
            long todayEarningsMinorUnits,
            long todayCommissionMinorUnits,
            int todayCompletedTrips
    ) {
    }

    public record CachedIdempotency(String requestHash, String responseBodyJson) {
    }

    private final JdbcClient jdbcClient;
    private final ObjectMapper objectMapper;
    private final TimeProvider timeProvider;

    public PaymentJdbcRepository(
            JdbcClient jdbcClient,
            ObjectMapper objectMapper,
            TimeProvider timeProvider
    ) {
        this.jdbcClient = jdbcClient;
        this.objectMapper = objectMapper;
        this.timeProvider = timeProvider;
    }

    public static UUID parseIdempotencyKey(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new TulparException(ErrorCode.VALIDATION_ERROR, "Missing required Idempotency-Key UUID header.");
        }
        try {
            return UUID.fromString(raw.trim());
        } catch (IllegalArgumentException ex) {
            throw new TulparException(ErrorCode.VALIDATION_ERROR, "Idempotency-Key must be a valid UUID.");
        }
    }

    public static String sha256Hex(String raw) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    @Transactional
    public Optional<CachedIdempotency> findIdempotencyForUpdate(UUID userId, UUID key, String expectedHash) {
        // Serialize concurrent requests sharing (userId, idempotency_key) even before any row exists.
        jdbcClient.sql("SELECT pg_advisory_xact_lock(hashtext(:userKey), hashtext(:idemKey))")
                .param("userKey", userId.toString())
                .param("idemKey", key.toString())
                .query((rs, rowNum) -> Boolean.TRUE)
                .single();

        Optional<CachedIdempotency> row = jdbcClient.sql("""
                SELECT request_hash, response_body::text AS body
                FROM idempotency_keys
                WHERE user_id = :userId AND idempotency_key = :key AND expires_at > :now
                FOR UPDATE
                """)
                .param("userId", userId)
                .param("key", key)
                .param("now", Timestamp.from(timeProvider.now()))
                .query((rs, rowNum) -> new CachedIdempotency(
                        rs.getString("request_hash"), rs.getString("body")))
                .optional();
        if (row.isPresent() && !row.get().requestHash().equals(expectedHash)) {
            throw new TulparException(
                    ErrorCode.IDEMPOTENCY_CONFLICT,
                    "Idempotency-Key already used with a different request payload."
            );
        }
        return row;
    }

    @Transactional
    public void saveIdempotency(UUID userId, UUID key, String requestHash, Object body) {
        Instant now = timeProvider.now();
        jdbcClient.sql("""
                INSERT INTO idempotency_keys (
                    user_id, idempotency_key, request_hash, response_status, response_body, expires_at, created_at
                ) VALUES (
                    :userId, :key, :hash, 200, CAST(:body AS jsonb), :expiresAt, :createdAt
                )
                ON CONFLICT (user_id, idempotency_key) DO UPDATE SET
                    request_hash = EXCLUDED.request_hash,
                    response_body = EXCLUDED.response_body,
                    expires_at = EXCLUDED.expires_at
                """)
                .param("userId", userId)
                .param("key", key)
                .param("hash", requestHash)
                .param("body", toJson(body))
                .param("expiresAt", Timestamp.from(now.plusSeconds(86_400)))
                .param("createdAt", Timestamp.from(now))
                .update();
    }

    public <T> T deserialize(String json, Class<T> type) {
        try {
            return objectMapper.readValue(json, type);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to deserialize cached response", ex);
        }
    }

    @Transactional(readOnly = true)
    public Optional<PaymentRow> findByTripId(UUID tripId) {
        return jdbcClient.sql("""
                SELECT id, trip_id, method, status, amount_minor, currency, provider_ref, qr_payload,
                       expires_at, paid_at, version, created_at
                FROM payments WHERE trip_id = :tripId
                """)
                .param("tripId", tripId)
                .query(this::mapPayment)
                .optional();
    }

    @Transactional
    public Optional<PaymentRow> findByTripIdForUpdate(UUID tripId) {
        return jdbcClient.sql("""
                SELECT id, trip_id, method, status, amount_minor, currency, provider_ref, qr_payload,
                       expires_at, paid_at, version, created_at
                FROM payments WHERE trip_id = :tripId FOR UPDATE
                """)
                .param("tripId", tripId)
                .query(this::mapPayment)
                .optional();
    }

    @Transactional
    public Optional<PaymentRow> findByIdForUpdate(UUID paymentId) {
        return jdbcClient.sql("""
                SELECT id, trip_id, method, status, amount_minor, currency, provider_ref, qr_payload,
                       expires_at, paid_at, version, created_at
                FROM payments WHERE id = :id FOR UPDATE
                """)
                .param("id", paymentId)
                .query(this::mapPayment)
                .optional();
    }

    @Transactional
    public void upsertPayment(PaymentRow row) {
        jdbcClient.sql("""
                INSERT INTO payments (
                    id, trip_id, method, status, amount_minor, currency, provider_ref, qr_payload,
                    expires_at, paid_at, version, created_at
                ) VALUES (
                    :id, :tripId, :method, :status, :amount, :currency, :providerRef, :qrPayload,
                    :expiresAt, :paidAt, 0, :createdAt
                )
                ON CONFLICT (trip_id) DO UPDATE SET
                    method = EXCLUDED.method,
                    status = EXCLUDED.status,
                    provider_ref = COALESCE(CAST(EXCLUDED.provider_ref AS varchar), payments.provider_ref),
                    qr_payload = COALESCE(CAST(EXCLUDED.qr_payload AS text), payments.qr_payload),
                    expires_at = COALESCE(CAST(EXCLUDED.expires_at AS timestamptz), payments.expires_at),
                    paid_at = COALESCE(CAST(EXCLUDED.paid_at AS timestamptz), payments.paid_at),
                    version = payments.version + 1
                """)
                .param("id", row.id())
                .param("tripId", row.tripId())
                .param("method", row.method().name())
                .param("status", row.status().name())
                .param("amount", row.amountMinorUnits())
                .param("currency", row.currency())
                .param("providerRef", row.providerRef())
                .param("qrPayload", row.qrPayload())
                .param("expiresAt", row.expiresAt() != null ? Timestamp.from(row.expiresAt()) : null)
                .param("paidAt", row.paidAt() != null ? Timestamp.from(row.paidAt()) : null)
                .param("createdAt", Timestamp.from(row.createdAt()))
                .update();
    }

    @Transactional
    public void insertPendingPaymentIfAbsent(UUID tripId, PaymentMethod method, long amountMinor, Instant now) {
        jdbcClient.sql("""
                INSERT INTO payments (id, trip_id, method, status, amount_minor, currency, created_at)
                VALUES (:id, :tripId, :method, 'PENDING', :amount, 'KGS', :now)
                ON CONFLICT (trip_id) DO NOTHING
                """)
                .param("id", UUID.randomUUID())
                .param("tripId", tripId)
                .param("method", method.name())
                .param("amount", amountMinor)
                .param("now", Timestamp.from(now))
                .update();
    }

    @Transactional
    public void insertLedgerEntry(
            UUID driverId,
            UUID tripId,
            LedgerEntryType entryType,
            long amountMinorUnits,
            int commissionRateBps,
            Long tripFareMinorUnits,
            Instant now
    ) {
        jdbcClient.sql("""
                INSERT INTO driver_ledger_entries (
                    id, driver_id, trip_id, entry_type, amount_minor, commission_rate_bps, trip_fare_minor, created_at
                ) VALUES (
                    :id, :driverId, :tripId, :entryType, :amountMinor, :bps, :fareMinor, :now
                )
                """)
                .param("id", UUID.randomUUID())
                .param("driverId", driverId)
                .param("tripId", tripId)
                .param("entryType", entryType.name())
                .param("amountMinor", amountMinorUnits)
                .param("bps", commissionRateBps)
                .param("fareMinor", tripFareMinorUnits)
                .param("now", Timestamp.from(now))
                .update();
    }

    @Transactional(readOnly = true)
    public long sumDriverBalance(UUID driverId) {
        Long sum = jdbcClient.sql("SELECT COALESCE(SUM(amount_minor), 0) FROM driver_ledger_entries WHERE driver_id = :driverId")
                .param("driverId", driverId)
                .query(Long.class)
                .single();
        return sum != null ? sum : 0L;
    }

    @Transactional(readOnly = true)
    public LedgerSummaryRow summarizeTodayDriverLedger(UUID driverId, Instant todayStartUtc) {
        long currentBalance = sumDriverBalance(driverId);
        return jdbcClient.sql("""
                SELECT
                    COALESCE(SUM(CASE WHEN e.created_at >= :todayStart THEN e.amount_minor ELSE 0 END), 0) AS today_net,
                    COALESCE(SUM(CASE WHEN e.created_at >= :todayStart AND e.trip_fare_minor IS NOT NULL
                        THEN CASE WHEN e.entry_type = 'CASH_COMMISSION_DEBIT' THEN -e.amount_minor
                                  ELSE (e.trip_fare_minor - e.amount_minor) END
                        ELSE 0 END), 0) AS today_comm,
                    COALESCE((SELECT COUNT(*) FROM trips t
                              WHERE t.driver_id = :driverId AND t.status = 'COMPLETED' AND t.completed_at >= :todayStart), 0) AS today_trips
                FROM driver_ledger_entries e
                WHERE e.driver_id = :driverId
                """)
                .param("driverId", driverId)
                .param("todayStart", Timestamp.from(todayStartUtc))
                .query((rs, rowNum) -> new LedgerSummaryRow(
                        currentBalance,
                        rs.getLong("today_net"),
                        rs.getLong("today_comm"),
                        rs.getInt("today_trips")
                ))
                .single();
    }

    @Transactional(readOnly = true)
    public List<DriverFinanceLookupPort.LedgerEntryPreview> recentLedgerPreviews(UUID driverId, int limit) {
        return jdbcClient.sql("""
                SELECT id, trip_id, entry_type, amount_minor, commission_rate_bps, trip_fare_minor, created_at
                FROM driver_ledger_entries
                WHERE driver_id = :driverId
                ORDER BY created_at DESC, id DESC
                LIMIT :limit
                """)
                .param("driverId", driverId)
                .param("limit", limit)
                .query((rs, rowNum) -> new DriverFinanceLookupPort.LedgerEntryPreview(
                        rs.getObject("id", UUID.class),
                        rs.getObject("trip_id", UUID.class),
                        rs.getString("entry_type"),
                        rs.getLong("amount_minor"),
                        rs.getInt("commission_rate_bps") / 100.0,
                        (Long) rs.getObject("trip_fare_minor"),
                        rs.getTimestamp("created_at").toInstant()
                ))
                .list();
    }

    @Transactional(readOnly = true)
    public CursorPage<LedgerRow> listDriverLedger(
            UUID driverId, Instant from, Instant to, String cursor, Integer limit
    ) {
        int normalizedLimit = CursorCodec.normalizeLimit(limit);
        CursorCodec.CursorToken token = CursorCodec.decode(cursor);
        List<LedgerRow> rows = jdbcClient.sql("""
                SELECT id, driver_id, trip_id, entry_type, amount_minor, commission_rate_bps, trip_fare_minor, created_at
                FROM driver_ledger_entries
                WHERE driver_id = :driverId
                  AND (CAST(:fromTs AS timestamptz) IS NULL OR created_at >= CAST(:fromTs AS timestamptz))
                  AND (CAST(:toTs AS timestamptz) IS NULL OR created_at <= CAST(:toTs AS timestamptz))
                  AND (CAST(:cursorAt AS timestamptz) IS NULL OR (created_at < CAST(:cursorAt AS timestamptz)
                       OR (created_at = CAST(:cursorAt AS timestamptz) AND id < CAST(:cursorId AS uuid))))
                ORDER BY created_at DESC, id DESC
                LIMIT :limitPlusOne
                """)
                .param("driverId", driverId)
                .param("fromTs", from != null ? Timestamp.from(from) : null)
                .param("toTs", to != null ? Timestamp.from(to) : null)
                .param("cursorAt", token != null ? Timestamp.from(token.createdAt()) : null)
                .param("cursorId", token != null ? token.id() : null)
                .param("limitPlusOne", normalizedLimit + 1)
                .query((rs, rowNum) -> new LedgerRow(
                        rs.getObject("id", UUID.class),
                        rs.getObject("driver_id", UUID.class),
                        rs.getObject("trip_id", UUID.class),
                        LedgerEntryType.valueOf(rs.getString("entry_type")),
                        rs.getLong("amount_minor"),
                        rs.getInt("commission_rate_bps"),
                        (Long) rs.getObject("trip_fare_minor"),
                        rs.getTimestamp("created_at").toInstant()
                ))
                .list();

        boolean hasNext = rows.size() > normalizedLimit;
        List<LedgerRow> page = hasNext ? rows.subList(0, normalizedLimit) : rows;
        String nextCursor = hasNext && !page.isEmpty()
                ? CursorCodec.encode(new CursorCodec.CursorToken(page.getLast().createdAt(), page.getLast().id()))
                : null;
        return new CursorPage<>(page, new PageInfo(nextCursor, hasNext, normalizedLimit));
    }

    private PaymentRow mapPayment(java.sql.ResultSet rs, int rowNum) throws java.sql.SQLException {
        Timestamp exp = rs.getTimestamp("expires_at");
        Timestamp paid = rs.getTimestamp("paid_at");
        return new PaymentRow(
                rs.getObject("id", UUID.class),
                rs.getObject("trip_id", UUID.class),
                PaymentMethod.valueOf(rs.getString("method")),
                PaymentStatus.valueOf(rs.getString("status")),
                rs.getLong("amount_minor"),
                rs.getString("currency") != null ? rs.getString("currency") : Money.CURRENCY_KGS,
                rs.getString("provider_ref"),
                rs.getString("qr_payload"),
                exp != null ? exp.toInstant() : null,
                paid != null ? paid.toInstant() : null,
                rs.getLong("version"),
                rs.getTimestamp("created_at").toInstant()
        );
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to serialize JSON", ex);
        }
    }
}
