package kg.tulpar.payment.infrastructure.persistence;

import kg.tulpar.common.domain.Money;
import kg.tulpar.common.domain.enums.PaymentMethod;
import kg.tulpar.common.domain.enums.PaymentStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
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

    private final JdbcClient jdbcClient;

    public PaymentJdbcRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    /**
     * Serializes payment creation/settlement for a trip even before a row exists in {@code payments},
     * preventing duplicate ledger entries when confirming during an active IN_PROGRESS trip.
     */
    @Transactional
    public void lockTripPaymentScope(UUID tripId) {
        jdbcClient.sql("SELECT pg_advisory_xact_lock(hashtext('trip-payment'), hashtext(:tripId))")
                .param("tripId", tripId.toString())
                .query((rs, rowNum) -> Boolean.TRUE)
                .single();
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

    private PaymentRow mapPayment(ResultSet rs, int rowNum) throws SQLException {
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
}
