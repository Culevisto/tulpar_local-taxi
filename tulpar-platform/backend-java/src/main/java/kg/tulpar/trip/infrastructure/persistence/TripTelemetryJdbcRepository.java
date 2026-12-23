package kg.tulpar.trip.infrastructure.persistence;

import kg.tulpar.common.domain.GeoPoint;
import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.common.domain.enums.TripStatus;
import kg.tulpar.trip.domain.TripAdminPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class TripTelemetryJdbcRepository {

    private final JdbcClient jdbcClient;
    private final TimeProvider timeProvider;

    public TripTelemetryJdbcRepository(JdbcClient jdbcClient, TimeProvider timeProvider) {
        this.jdbcClient = jdbcClient;
        this.timeProvider = timeProvider;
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

    /**
     * Orders by server-authoritative {@code received_at DESC, id DESC} so spoofed client
     * {@code recordedAt} timestamps cannot alter distance accumulation order.
     */
    @Transactional(readOnly = true)
    public Optional<GeoPoint> findLastTelemetryPoint(UUID tripId) {
        return jdbcClient.sql("""
                SELECT ST_Y(location::geometry) AS lat, ST_X(location::geometry) AS lng
                FROM trip_telemetry_points
                WHERE trip_id = :tripId
                ORDER BY received_at DESC, id DESC
                LIMIT 1
                """)
                .param("tripId", tripId)
                .query((rs, rowNum) -> new GeoPoint(rs.getDouble("lat"), rs.getDouble("lng")))
                .optional();
    }

    @Transactional(readOnly = true)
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
}
