package kg.tulpar.trip.infrastructure.persistence;

import kg.tulpar.common.domain.enums.StopStatus;
import kg.tulpar.common.domain.enums.StopType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Repository
public class TripStopJdbcRepository {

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

    private final JdbcClient jdbcClient;

    public TripStopJdbcRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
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

    private TripStopRow mapStop(ResultSet rs) throws SQLException {
        Timestamp reached = rs.getTimestamp("reached_at");
        Timestamp completed = rs.getTimestamp("completed_at");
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
                reached != null ? reached.toInstant() : null,
                completed != null ? completed.toInstant() : null
        );
    }
}
