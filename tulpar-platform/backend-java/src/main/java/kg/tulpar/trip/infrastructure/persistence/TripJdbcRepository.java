package kg.tulpar.trip.infrastructure.persistence;

import kg.tulpar.common.api.CursorCodec;
import kg.tulpar.common.api.CursorPage;
import kg.tulpar.common.api.PageInfo;
import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.GeoPoint;
import kg.tulpar.common.domain.Money;
import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.common.domain.enums.CarClass;
import kg.tulpar.common.domain.enums.OrderType;
import kg.tulpar.common.domain.enums.PaymentMethod;
import kg.tulpar.common.domain.enums.StopStatus;
import kg.tulpar.common.domain.enums.StopType;
import kg.tulpar.common.domain.enums.TrafficSource;
import kg.tulpar.common.domain.enums.TripStatus;
import kg.tulpar.trip.domain.TripAdminPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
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

    public record TripStopRow(
            UUID id,
            UUID tripId,
            int sequence,
            StopType stopType,
            StopStatus status,
            double lat,
            double lng,
            String address,
            UUID entryPointId,
            String barrierCodeSnapshot,
            String driverInstructionsSnapshot,
            String contactNote,
            Instant reachedAt,
            Instant completedAt
    ) {
    }

    public record OfferRow(
            UUID id,
            UUID tripId,
            UUID driverId,
            int sequenceNo,
            String status,
            Instant expiresAt,
            Instant respondedAt,
            Instant createdAt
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
    private final TimeProvider timeProvider;

    public TripJdbcRepository(JdbcClient jdbcClient, TimeProvider timeProvider) {
        this.jdbcClient = jdbcClient;
        this.timeProvider = timeProvider;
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

    @Transactional
    public void insertStops(List<TripStopRow> stops) {
        for (TripStopRow stop : stops) {
            jdbcClient.sql("""
                    INSERT INTO trip_stops (
                        id, trip_id, sequence, stop_type, status, location, address,
                        entry_point_id, barrier_code_snapshot, driver_instructions_snapshot, contact_note
                    ) VALUES (
                        :id, :tripId, :seq, :type, :status,
                        ST_SetSRID(ST_MakePoint(:lng, :lat), 4326)::geography,
                        :address, :entryPointId, :barrier, :instructions, :contactNote
                    )
                    """)
                    .param("id", stop.id())
                    .param("tripId", stop.tripId())
                    .param("seq", stop.sequence())
                    .param("type", stop.stopType().name())
                    .param("status", stop.status().name())
                    .param("lng", stop.lng())
                    .param("lat", stop.lat())
                    .param("address", stop.address())
                    .param("entryPointId", stop.entryPointId())
                    .param("barrier", stop.barrierCodeSnapshot())
                    .param("instructions", stop.driverInstructionsSnapshot())
                    .param("contactNote", stop.contactNote())
                    .update();
        }
    }

    @Transactional
    public void insertEvent(
            UUID tripId,
            String eventType,
            TripStatus fromStatus,
            TripStatus toStatus,
            UUID actorId,
            String actorRole,
            String metadataJson
    ) {
        jdbcClient.sql("""
                INSERT INTO trip_events (
                    id, trip_id, event_type, from_status, to_status, actor_id, actor_role, metadata, created_at
                ) VALUES (
                    :id, :tripId, :eventType, :fromStatus, :toStatus, :actorId, :actorRole,
                    CAST(:metadata AS jsonb), :createdAt
                )
                """)
                .param("id", UUID.randomUUID())
                .param("tripId", tripId)
                .param("eventType", eventType)
                .param("fromStatus", fromStatus != null ? fromStatus.name() : null)
                .param("toStatus", toStatus != null ? toStatus.name() : null)
                .param("actorId", actorId)
                .param("actorRole", actorRole)
                .param("metadata", metadataJson)
                .param("createdAt", Timestamp.from(timeProvider.now()))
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

    @Transactional(readOnly = true)
    public List<TripStopRow> findStopsByTripId(UUID tripId) {
        return jdbcClient.sql("""
                SELECT id, trip_id, sequence, stop_type, status,
                       ST_Y(location::geometry) AS lat, ST_X(location::geometry) AS lng,
                       address, entry_point_id, barrier_code_snapshot,
                       driver_instructions_snapshot, contact_note, reached_at, completed_at
                FROM trip_stops
                WHERE trip_id = :tripId
                ORDER BY sequence ASC
                """)
                .param("tripId", tripId)
                .query((rs, rowNum) -> mapStop(rs))
                .list();
    }

    @Transactional
    public int markStopCompleted(UUID tripId, UUID stopId, Instant now) {
        return jdbcClient.sql("""
                UPDATE trip_stops
                SET status = 'COMPLETED', reached_at = COALESCE(reached_at, :now), completed_at = :now
                WHERE trip_id = :tripId AND id = :stopId
                """)
                .param("now", Timestamp.from(now))
                .param("tripId", tripId)
                .param("stopId", stopId)
                .update();
    }

    @Transactional
    public void markAllStopsCompletedIfPending(UUID tripId, Instant now) {
        jdbcClient.sql("""
                UPDATE trip_stops
                SET status = 'COMPLETED', reached_at = COALESCE(reached_at, :now), completed_at = COALESCE(completed_at, :now)
                WHERE trip_id = :tripId AND status <> 'COMPLETED'
                """)
                .param("now", Timestamp.from(now))
                .param("tripId", tripId)
                .update();
    }

    @Transactional
    public void markFirstStopCompleted(UUID tripId, Instant now) {
        jdbcClient.sql("""
                UPDATE trip_stops
                SET status = 'COMPLETED', reached_at = COALESCE(reached_at, :now), completed_at = :now
                WHERE trip_id = :tripId AND sequence = 0
                """)
                .param("now", Timestamp.from(now))
                .param("tripId", tripId)
                .update();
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
    public Set<UUID> findExcludedDriversForTrip(UUID tripId) {
        List<UUID> ids = jdbcClient.sql("""
                SELECT driver_id FROM dispatch_offers WHERE trip_id = :tripId
                UNION
                SELECT driver_id FROM dispatch_offers WHERE status = 'PENDING'
                UNION
                SELECT driver_id FROM trips
                WHERE driver_id IS NOT NULL AND status NOT IN ('COMPLETED', 'CANCELLED', 'NO_DRIVER_FOUND')
                """)
                .param("tripId", tripId)
                .query(UUID.class)
                .list();
        return new HashSet<>(ids);
    }

    @Transactional(readOnly = true)
    public boolean hasPendingOfferForTrip(UUID tripId) {
        Boolean exists = jdbcClient.sql(
                        "SELECT EXISTS(SELECT 1 FROM dispatch_offers WHERE trip_id = :tripId AND status = 'PENDING')")
                .param("tripId", tripId)
                .query(Boolean.class)
                .single();
        return Boolean.TRUE.equals(exists);
    }

    @Transactional(readOnly = true)
    public int nextOfferSequence(UUID tripId) {
        Integer maxSeq = jdbcClient.sql("SELECT COALESCE(MAX(sequence_no), 0) FROM dispatch_offers WHERE trip_id = :tripId")
                .param("tripId", tripId)
                .query(Integer.class)
                .single();
        return (maxSeq != null ? maxSeq : 0) + 1;
    }

    @Transactional
    public void insertPendingOffer(UUID offerId, UUID tripId, UUID driverId, int seqNo, Instant expiresAt, Instant now) {
        jdbcClient.sql("""
                INSERT INTO dispatch_offers (id, trip_id, driver_id, sequence_no, status, expires_at, created_at)
                VALUES (:id, :tripId, :driverId, :seqNo, 'PENDING', :expiresAt, :createdAt)
                """)
                .param("id", offerId)
                .param("tripId", tripId)
                .param("driverId", driverId)
                .param("seqNo", seqNo)
                .param("expiresAt", Timestamp.from(expiresAt))
                .param("createdAt", Timestamp.from(now))
                .update();
    }

    @Transactional
    public Optional<OfferRow> findOfferByIdForUpdate(UUID tripId, UUID offerId) {
        return jdbcClient.sql("""
                SELECT id, trip_id, driver_id, sequence_no, status, expires_at, responded_at, created_at
                FROM dispatch_offers
                WHERE id = :offerId AND trip_id = :tripId
                FOR UPDATE
                """)
                .param("offerId", offerId)
                .param("tripId", tripId)
                .query((rs, rowNum) -> mapOffer(rs))
                .optional();
    }

    @Transactional(readOnly = true)
    public List<OfferRow> findExpiredPendingOffers(Instant now, int limit) {
        return jdbcClient.sql("""
                SELECT id, trip_id, driver_id, sequence_no, status, expires_at, responded_at, created_at
                FROM dispatch_offers
                WHERE status = 'PENDING' AND expires_at <= :now
                ORDER BY expires_at ASC
                LIMIT :limit
                """)
                .param("now", Timestamp.from(now))
                .param("limit", limit)
                .query((rs, rowNum) -> mapOffer(rs))
                .list();
    }

    @Transactional
    public List<OfferRow> cancelPendingOffersForTrip(UUID tripId, Instant now) {
        return jdbcClient.sql("""
                UPDATE dispatch_offers
                SET status = 'CANCELLED', responded_at = :now
                WHERE trip_id = :tripId AND status = 'PENDING'
                RETURNING id, trip_id, driver_id, sequence_no, status, expires_at, responded_at, created_at
                """)
                .param("now", Timestamp.from(now))
                .param("tripId", tripId)
                .query((rs, rowNum) -> mapOffer(rs))
                .list();
    }

    @Transactional
    public void updateOfferStatus(UUID offerId, String status, Instant now) {
        jdbcClient.sql("""
                UPDATE dispatch_offers SET status = :status, responded_at = :now WHERE id = :id
                """)
                .param("status", status)
                .param("now", Timestamp.from(now))
                .param("id", offerId)
                .update();
    }

    @Transactional
    public Optional<GeoPoint> findLastTelemetryPoint(UUID tripId) {
        return jdbcClient.sql("""
                SELECT ST_Y(location::geometry) AS lat, ST_X(location::geometry) AS lng
                FROM trip_telemetry_points
                WHERE trip_id = :tripId
                ORDER BY recorded_at DESC, id DESC
                LIMIT 1
                """)
                .param("tripId", tripId)
                .query((rs, rowNum) -> new GeoPoint(rs.getDouble("lat"), rs.getDouble("lng")))
                .optional();
    }

    @Transactional
    public int computeSegmentMeters(GeoPoint prev, GeoPoint next) {
        Double meters = jdbcClient.sql("""
                SELECT ST_Distance(
                    ST_SetSRID(ST_MakePoint(:lng1, :lat1), 4326)::geography,
                    ST_SetSRID(ST_MakePoint(:lng2, :lat2), 4326)::geography
                )
                """)
                .param("lng1", prev.lng())
                .param("lat1", prev.lat())
                .param("lng2", next.lng())
                .param("lat2", next.lat())
                .query(Double.class)
                .single();
        return meters != null ? (int) Math.round(meters) : 0;
    }

    @Transactional
    public int appendTelemetryAndAccumulateDistance(
            UUID tripId,
            UUID driverId,
            GeoPoint point,
            Double heading,
            Double speedKmh,
            Double accuracyM,
            Instant recordedAt,
            Instant receivedAt,
            int incrementMeters,
            int capMeters
    ) {
        jdbcClient.sql("""
                INSERT INTO trip_telemetry_points (
                    trip_id, driver_id, location, heading, speed_kmh, accuracy_m, recorded_at, received_at
                ) VALUES (
                    :tripId, :driverId, ST_SetSRID(ST_MakePoint(:lng, :lat), 4326)::geography,
                    :heading, :speedKmh, :accuracyM, :recordedAt, :receivedAt
                )
                """)
                .param("tripId", tripId)
                .param("driverId", driverId)
                .param("lng", point.lng())
                .param("lat", point.lat())
                .param("heading", heading)
                .param("speedKmh", speedKmh)
                .param("accuracyM", accuracyM)
                .param("recordedAt", Timestamp.from(recordedAt))
                .param("receivedAt", Timestamp.from(receivedAt))
                .update();

        Integer updatedCovered = jdbcClient.sql("""
                UPDATE trips
                SET covered_distance_meters = LEAST(:capMeters, covered_distance_meters + :incMeters)
                WHERE id = :tripId
                RETURNING covered_distance_meters
                """)
                .param("capMeters", capMeters)
                .param("incMeters", Math.max(0, incrementMeters))
                .param("tripId", tripId)
                .query(Integer.class)
                .single();
        return updatedCovered != null ? updatedCovered : 0;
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

    @Transactional(readOnly = true)
    public List<TripAdminPort.TripEventView> findEventsByTripId(UUID tripId) {
        return jdbcClient.sql("""
                SELECT id, event_type, from_status, to_status, actor_id, actor_role, metadata::text AS meta, created_at
                FROM trip_events
                WHERE trip_id = :tripId
                ORDER BY created_at ASC, id ASC
                """)
                .param("tripId", tripId)
                .query((rs, rowNum) -> new TripAdminPort.TripEventView(
                        rs.getObject("id", UUID.class),
                        rs.getString("event_type"),
                        rs.getString("from_status"),
                        rs.getString("to_status"),
                        rs.getObject("actor_id", UUID.class),
                        rs.getString("actor_role"),
                        rs.getString("meta"),
                        rs.getTimestamp("created_at").toInstant()
                ))
                .list();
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

        boolean hasNext = rows.size() > limit;
        List<SummaryRow> page = hasNext ? rows.subList(0, limit) : rows;
        String nextCursor = hasNext && !page.isEmpty()
                ? CursorCodec.encode(new CursorCodec.CursorToken(page.getLast().createdAt(), page.getLast().id()))
                : null;
        return new CursorPage<>(page, new PageInfo(nextCursor, hasNext, limit));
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

    private TripStopRow mapStop(ResultSet rs) throws SQLException {
        return new TripStopRow(
                rs.getObject("id", UUID.class),
                rs.getObject("trip_id", UUID.class),
                rs.getInt("sequence"),
                StopType.valueOf(rs.getString("stop_type")),
                StopStatus.valueOf(rs.getString("status")),
                rs.getDouble("lat"),
                rs.getDouble("lng"),
                rs.getString("address"),
                rs.getObject("entry_point_id", UUID.class),
                rs.getString("barrier_code_snapshot"),
                rs.getString("driver_instructions_snapshot"),
                rs.getString("contact_note"),
                ts(rs.getTimestamp("reached_at")),
                ts(rs.getTimestamp("completed_at"))
        );
    }

    private OfferRow mapOffer(ResultSet rs) throws SQLException {
        return new OfferRow(
                rs.getObject("id", UUID.class),
                rs.getObject("trip_id", UUID.class),
                rs.getObject("driver_id", UUID.class),
                rs.getInt("sequence_no"),
                rs.getString("status"),
                rs.getTimestamp("expires_at").toInstant(),
                ts(rs.getTimestamp("responded_at")),
                rs.getTimestamp("created_at").toInstant()
        );
    }

    private Instant ts(Timestamp value) {
        return value != null ? value.toInstant() : null;
    }
}
