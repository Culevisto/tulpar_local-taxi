package kg.tulpar.trip.infrastructure.persistence;

import kg.tulpar.common.api.CursorCodec;
import kg.tulpar.common.api.CursorPage;
import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.Money;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.common.domain.enums.CarClass;
import kg.tulpar.common.domain.enums.OrderType;
import kg.tulpar.common.domain.enums.PaymentMethod;
import kg.tulpar.common.domain.enums.TrafficSource;
import kg.tulpar.common.domain.enums.TripStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class TripJdbcRepository {

    public record TripRow(
            UUID id,
            UUID quoteId,
            UUID commuterId,
            UUID driverId,
            UUID organizationId,
            TripStatus status,
            OrderType orderType,
            CarClass carClass,
            boolean womenOnly,
            PaymentMethod paymentMethod,
            long lockedFareMinorUnits,
            String currency,
            int plannedDistanceMeters,
            int coveredDistanceMeters,
            int plannedEtaSeconds,
            Integer actualDurationSeconds,
            TrafficSource trafficSource,
            String routePolyline,
            String comment,
            String cancelReason,
            String cancelledByRole,
            long version,
            Instant createdAt,
            Instant assignedAt,
            Instant arrivedAt,
            Instant startedAt,
            Instant completedAt,
            Instant cancelledAt
    ) {
    }

    public record SummaryRow(
            UUID id,
            TripStatus status,
            OrderType orderType,
            CarClass carClass,
            long lockedFareMinorUnits,
            String currency,
            String pickupAddress,
            String finalDropoffAddress,
            Instant createdAt,
            Instant completedAt
    ) {
    }

    private static final String TRIP_SELECT = """
            SELECT id, quote_id, commuter_id, driver_id, organization_id, status, order_type, car_class,
                   women_only, payment_method, locked_fare_minor, currency, planned_distance_meters,
                   covered_distance_meters, planned_eta_seconds, actual_duration_seconds, traffic_source,
                   route_polyline, comment, cancel_reason, cancelled_by_role, version, created_at,
                   assigned_at, arrived_at, started_at, completed_at, cancelled_at
            FROM trips
            """;

    private final JdbcClient jdbcClient;

    public TripJdbcRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Transactional
    public void insertTrip(TripRow row) {
        jdbcClient.sql("""
                INSERT INTO trips (
                    id, quote_id, commuter_id, driver_id, organization_id, status, order_type, car_class,
                    women_only, payment_method, locked_fare_minor, currency, planned_distance_meters,
                    covered_distance_meters, planned_eta_seconds, traffic_source, route_polyline,
                    comment, version, created_at
                ) VALUES (
                    :id, :quoteId, :commuterId, :driverId, :orgId, :status, :orderType, :carClass,
                    :womenOnly, :paymentMethod, :fare, :currency, :plannedDist,
                    0, :plannedEta, :trafficSource, :polyline,
                    :comment, 0, :createdAt
                )
                """)
                .param("id", row.id())
                .param("quoteId", row.quoteId())
                .param("commuterId", row.commuterId())
                .param("driverId", row.driverId())
                .param("orgId", row.organizationId())
                .param("status", row.status().name())
                .param("orderType", row.orderType().name())
                .param("carClass", row.carClass().name())
                .param("womenOnly", row.womenOnly())
                .param("paymentMethod", row.paymentMethod().name())
                .param("fare", row.lockedFareMinorUnits())
                .param("currency", row.currency())
                .param("plannedDist", row.plannedDistanceMeters())
                .param("plannedEta", row.plannedEtaSeconds())
                .param("trafficSource", row.trafficSource().name())
                .param("polyline", row.routePolyline())
                .param("comment", row.comment())
                .param("createdAt", Timestamp.from(row.createdAt()))
                .update();
    }

    @Transactional(readOnly = true)
    public Optional<TripRow> findTripById(UUID tripId) {
        return jdbcClient.sql(TRIP_SELECT + " WHERE id = :id")
                .param("id", tripId)
                .query(this::mapTrip)
                .optional();
    }

    @Transactional
    public Optional<TripRow> findTripByIdForUpdate(UUID tripId) {
        return jdbcClient.sql(TRIP_SELECT + " WHERE id = :id FOR UPDATE")
                .param("id", tripId)
                .query(this::mapTrip)
                .optional();
    }

    @Transactional(readOnly = true)
    public Optional<UUID> findActiveTripIdForUser(UUID userId) {
        return jdbcClient.sql("""
                SELECT id FROM trips
                WHERE (commuter_id = :userId OR driver_id = :userId)
                  AND status NOT IN ('COMPLETED', 'CANCELLED', 'NO_DRIVER_FOUND')
                LIMIT 1
                """)
                .param("userId", userId)
                .query(UUID.class)
                .optional();
    }

    @Transactional
    public Optional<TripRow> findActiveTripForDriverForUpdate(UUID driverId) {
        return jdbcClient.sql(TRIP_SELECT + """
                WHERE driver_id = :driverId
                  AND status NOT IN ('COMPLETED', 'CANCELLED', 'NO_DRIVER_FOUND')
                LIMIT 1
                FOR UPDATE
                """)
                .param("driverId", driverId)
                .query(this::mapTrip)
                .optional();
    }

    @Transactional
    public void assignDriver(UUID tripId, UUID driverId, long expectedVersion, Instant now) {
        int updated = jdbcClient.sql("""
                UPDATE trips
                SET status = 'DRIVER_ASSIGNED',
                    driver_id = :driverId,
                    assigned_at = :now,
                    version = version + 1
                WHERE id = :tripId AND version = :version
                """)
                .param("driverId", driverId)
                .param("now", Timestamp.from(now))
                .param("tripId", tripId)
                .param("version", expectedVersion)
                .update();
        assertOptimisticUpdated(updated);
    }

    @Transactional
    public void transitionStatus(
            UUID tripId,
            TripStatus target,
            long expectedVersion,
            Instant now,
            Integer actualDurationSeconds
    ) {
        int updated = jdbcClient.sql("""
                UPDATE trips
                SET status = :status,
                    arrived_at = CASE WHEN :status = 'DRIVER_ARRIVED' THEN :now ELSE arrived_at END,
                    started_at = CASE WHEN :status = 'IN_PROGRESS' THEN :now ELSE started_at END,
                    completed_at = CASE WHEN :status = 'COMPLETED' THEN :now ELSE completed_at END,
                    actual_duration_seconds = COALESCE(CAST(:actualDuration AS integer), actual_duration_seconds),
                    version = version + 1
                WHERE id = :tripId AND version = :version
                """)
                .param("status", target.name())
                .param("now", Timestamp.from(now))
                .param("actualDuration", actualDurationSeconds)
                .param("tripId", tripId)
                .param("version", expectedVersion)
                .update();
        assertOptimisticUpdated(updated);
    }

    @Transactional
    public void markNoDriverFound(UUID tripId, long expectedVersion) {
        int updated = jdbcClient.sql("""
                UPDATE trips SET status = 'NO_DRIVER_FOUND', version = version + 1
                WHERE id = :tripId AND version = :version
                """)
                .param("tripId", tripId)
                .param("version", expectedVersion)
                .update();
        assertOptimisticUpdated(updated);
    }

    @Transactional
    public void markCancelled(
            UUID tripId,
            long expectedVersion,
            String reason,
            String actorRole,
            Instant now
    ) {
        int updated = jdbcClient.sql("""
                UPDATE trips
                SET status = 'CANCELLED',
                    cancel_reason = :reason,
                    cancelled_by_role = :actorRole,
                    cancelled_at = :now,
                    version = version + 1
                WHERE id = :tripId AND version = :version
                """)
                .param("reason", reason)
                .param("actorRole", actorRole)
                .param("now", Timestamp.from(now))
                .param("tripId", tripId)
                .param("version", expectedVersion)
                .update();
        assertOptimisticUpdated(updated);
    }

    @Transactional(readOnly = true)
    public CursorPage<SummaryRow> listUserTrips(UUID userId, TripStatus status, String cursor, Integer limit) {
        int normalizedLimit = CursorCodec.normalizeLimit(limit);
        CursorCodec.CursorToken token = CursorCodec.decode(cursor);
        String sql = """
                SELECT t.id, t.status, t.order_type, t.car_class, t.locked_fare_minor, t.currency,
                       p.address AS pickup_address, d.address AS final_dropoff_address,
                       t.created_at, t.completed_at
                FROM trips t
                LEFT JOIN trip_stops p ON p.trip_id = t.id AND p.sequence = 0
                LEFT JOIN LATERAL (
                    SELECT address FROM trip_stops s2 WHERE s2.trip_id = t.id ORDER BY sequence DESC LIMIT 1
                ) d ON TRUE
                WHERE (t.commuter_id = :userId OR t.driver_id = :userId)
                  AND (CAST(:status AS varchar) IS NULL OR t.status = CAST(:status AS varchar))
                  AND (CAST(:cursorAt AS timestamptz) IS NULL OR (t.created_at < CAST(:cursorAt AS timestamptz)
                       OR (t.created_at = CAST(:cursorAt AS timestamptz) AND t.id < CAST(:cursorId AS uuid))))
                ORDER BY t.created_at DESC, t.id DESC
                LIMIT :limitPlusOne
                """;
        return querySummaryPage(sql, userId, status, null, null, null, null, token, normalizedLimit);
    }

    @Transactional(readOnly = true)
    public CursorPage<SummaryRow> listAdminTrips(
            TripStatus status,
            OrderType orderType,
            Instant from,
            Instant to,
            String search,
            String cursor,
            Integer limit
    ) {
        int normalizedLimit = CursorCodec.normalizeLimit(limit);
        CursorCodec.CursorToken token = CursorCodec.decode(cursor);
        String pat = (search == null || search.isBlank()) ? null : "%" + search.trim() + "%";
        String sql = """
                SELECT t.id, t.status, t.order_type, t.car_class, t.locked_fare_minor, t.currency,
                       p.address AS pickup_address, d.address AS final_dropoff_address,
                       t.created_at, t.completed_at
                FROM trips t
                JOIN users c ON c.id = t.commuter_id
                LEFT JOIN users dr ON dr.id = t.driver_id
                LEFT JOIN trip_stops p ON p.trip_id = t.id AND p.sequence = 0
                LEFT JOIN LATERAL (
                    SELECT address FROM trip_stops s2 WHERE s2.trip_id = t.id ORDER BY sequence DESC LIMIT 1
                ) d ON TRUE
                WHERE (CAST(:status AS varchar) IS NULL OR t.status = CAST(:status AS varchar))
                  AND (CAST(:orderType AS varchar) IS NULL OR t.order_type = CAST(:orderType AS varchar))
                  AND (CAST(:fromTs AS timestamptz) IS NULL OR t.created_at >= CAST(:fromTs AS timestamptz))
                  AND (CAST(:toTs AS timestamptz) IS NULL OR t.created_at <= CAST(:toTs AS timestamptz))
                  AND (CAST(:pat AS varchar) IS NULL OR t.id::text ILIKE CAST(:pat AS varchar)
                       OR c.phone ILIKE CAST(:pat AS varchar) OR dr.phone ILIKE CAST(:pat AS varchar)
                       OR p.address ILIKE CAST(:pat AS varchar))
                  AND (CAST(:cursorAt AS timestamptz) IS NULL OR (t.created_at < CAST(:cursorAt AS timestamptz)
                       OR (t.created_at = CAST(:cursorAt AS timestamptz) AND t.id < CAST(:cursorId AS uuid))))
                ORDER BY t.created_at DESC, t.id DESC
                LIMIT :limitPlusOne
                """;
        return querySummaryPage(sql, null, status, orderType, from, to, pat, token, normalizedLimit);
    }

    private CursorPage<SummaryRow> querySummaryPage(
            String sql,
            UUID userId,
            TripStatus status,
            OrderType orderType,
            Instant from,
            Instant to,
            String pat,
            CursorCodec.CursorToken token,
            int limit
    ) {
        JdbcClient.StatementSpec spec = jdbcClient.sql(sql)
                .param("status", status != null ? status.name() : null)
                .param("cursorAt", token != null ? Timestamp.from(token.createdAt()) : null)
                .param("cursorId", token != null ? token.id() : null)
                .param("limitPlusOne", limit + 1);
        if (userId != null) {
            spec = spec.param("userId", userId);
        } else {
            spec = spec
                    .param("orderType", orderType != null ? orderType.name() : null)
                    .param("fromTs", from != null ? Timestamp.from(from) : null)
                    .param("toTs", to != null ? Timestamp.from(to) : null)
                    .param("pat", pat);
        }
        List<SummaryRow> rows = spec.query((rs, rowNum) -> {
            Timestamp completed = rs.getTimestamp("completed_at");
            return new SummaryRow(
                    rs.getObject("id", UUID.class),
                    TripStatus.valueOf(rs.getString("status")),
                    OrderType.valueOf(rs.getString("order_type")),
                    CarClass.valueOf(rs.getString("car_class")),
                    rs.getLong("locked_fare_minor"),
                    rs.getString("currency") != null ? rs.getString("currency") : Money.CURRENCY_KGS,
                    rs.getString("pickup_address"),
                    rs.getString("final_dropoff_address"),
                    rs.getTimestamp("created_at").toInstant(),
                    completed != null ? completed.toInstant() : null
            );
        }).list();

        return CursorPage.of(rows, limit, r -> new CursorCodec.CursorToken(r.createdAt(), r.id()));
    }

    private void assertOptimisticUpdated(int rows) {
        if (rows == 0) {
            throw new TulparException(
                    ErrorCode.INVALID_TRIP_TRANSITION,
                    "Trip state was updated concurrently; please retry."
            );
        }
    }

    private TripRow mapTrip(ResultSet rs, int rowNum) throws SQLException {
        return new TripRow(
                rs.getObject("id", UUID.class),
                rs.getObject("quote_id", UUID.class),
                rs.getObject("commuter_id", UUID.class),
                rs.getObject("driver_id", UUID.class),
                rs.getObject("organization_id", UUID.class),
                TripStatus.valueOf(rs.getString("status")),
                OrderType.valueOf(rs.getString("order_type")),
                CarClass.valueOf(rs.getString("car_class")),
                rs.getBoolean("women_only"),
                PaymentMethod.valueOf(rs.getString("payment_method")),
                rs.getLong("locked_fare_minor"),
                rs.getString("currency"),
                rs.getInt("planned_distance_meters"),
                rs.getInt("covered_distance_meters"),
                rs.getInt("planned_eta_seconds"),
                (Integer) rs.getObject("actual_duration_seconds"),
                TrafficSource.valueOf(rs.getString("traffic_source")),
                rs.getString("route_polyline"),
                rs.getString("comment"),
                rs.getString("cancel_reason"),
                rs.getString("cancelled_by_role"),
                rs.getLong("version"),
                rs.getTimestamp("created_at").toInstant(),
                ts(rs.getTimestamp("assigned_at")),
                ts(rs.getTimestamp("arrived_at")),
                ts(rs.getTimestamp("started_at")),
                ts(rs.getTimestamp("completed_at")),
                ts(rs.getTimestamp("cancelled_at"))
        );
    }

    private Instant ts(Timestamp value) {
        return value != null ? value.toInstant() : null;
    }
}
