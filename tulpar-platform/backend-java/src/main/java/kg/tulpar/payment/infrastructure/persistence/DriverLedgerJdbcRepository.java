package kg.tulpar.payment.infrastructure.persistence;

import kg.tulpar.common.api.CursorCodec;
import kg.tulpar.common.api.CursorPage;
import kg.tulpar.common.domain.enums.LedgerEntryType;
import kg.tulpar.driver.domain.DriverFinanceLookupPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Repository
public class DriverLedgerJdbcRepository {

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
            long todayGrossFareMinorUnits,
            long todayCommissionMinorUnits,
            int todayCompletedTrips
    ) {
    }

    private final JdbcClient jdbcClient;

    public DriverLedgerJdbcRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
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
        Long sum = jdbcClient.sql(
                        "SELECT COALESCE(SUM(amount_minor), 0) FROM driver_ledger_entries WHERE driver_id = :driverId")
                .param("driverId", driverId)
                .query(Long.class)
                .single();
        return sum != null ? sum : 0L;
    }

    @Transactional(readOnly = true)
    public LedgerSummaryRow summarizeTodayDriverLedger(UUID driverId, Instant todayStartUtc) {
        return jdbcClient.sql("""
                SELECT
                    COALESCE(SUM(e.amount_minor), 0) AS current_balance,
                    COALESCE(SUM(CASE WHEN e.created_at >= :todayStart THEN e.amount_minor ELSE 0 END), 0) AS today_net,
                    COALESCE(SUM(CASE WHEN e.created_at >= :todayStart AND e.trip_fare_minor IS NOT NULL
                        THEN CASE WHEN e.entry_type = 'CASH_COMMISSION_DEBIT' THEN -e.amount_minor
                                  ELSE (e.trip_fare_minor - e.amount_minor) END
                        ELSE 0 END), 0) AS today_comm,
                    COALESCE((SELECT SUM(t.locked_fare_minor) FROM trips t
                              WHERE t.driver_id = :driverId AND t.status = 'COMPLETED' AND t.completed_at >= :todayStart), 0) AS today_gross_fare,
                    COALESCE((SELECT COUNT(*) FROM trips t
                              WHERE t.driver_id = :driverId AND t.status = 'COMPLETED' AND t.completed_at >= :todayStart), 0) AS today_trips
                FROM driver_ledger_entries e
                WHERE e.driver_id = :driverId
                """)
                .param("driverId", driverId)
                .param("todayStart", Timestamp.from(todayStartUtc))
                .query((rs, rowNum) -> new LedgerSummaryRow(
                        rs.getLong("current_balance"),
                        rs.getLong("today_net"),
                        rs.getLong("today_gross_fare"),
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

        return CursorPage.of(rows, normalizedLimit, r -> new CursorCodec.CursorToken(r.createdAt(), r.id()));
    }
}
