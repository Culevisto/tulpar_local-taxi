package kg.tulpar.analytics.infrastructure.persistence;

import kg.tulpar.analytics.domain.AnalyticsQueryPort;
import kg.tulpar.common.domain.Money;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Repository
public class AnalyticsJdbcRepository {

    public record TripAnalyticsExportRow(
            UUID tripId,
            String orderType,
            String carClass,
            int stopsCount,
            double pickupLat,
            double pickupLng,
            double dropoffLat,
            double dropoffLng,
            int plannedDistanceMeters,
            int coveredDistanceMeters,
            int plannedEtaSeconds,
            int actualDurationSeconds,
            double congestionRatio,
            String congestionLevel,
            String trafficSource,
            int hourOfDayBishkek,
            int dayOfWeekBishkek,
            Instant createdAt,
            Instant completedAt
    ) {
    }

    public record TelemetryExportRow(
            long id,
            UUID tripId,
            double lat,
            double lng,
            Double heading,
            Double speedKmh,
            Double accuracyMeters,
            Instant recordedAt
    ) {
    }

    private final JdbcClient jdbcClient;

    public AnalyticsJdbcRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Transactional(readOnly = true)
    public AnalyticsQueryPort.SummaryView summarize(Instant from, Instant to) {
        long activeOnline = jdbcClient.sql("""
                SELECT COUNT(*) FROM driver_profiles
                WHERE is_online = TRUE AND verification_status = 'VERIFIED'
                """)
                .query(Long.class)
                .single();

        return jdbcClient.sql("""
                SELECT
                    COUNT(*)::BIGINT AS total_trips,
                    COUNT(*) FILTER (WHERE status = 'COMPLETED')::BIGINT AS completed_trips,
                    COUNT(*) FILTER (WHERE status = 'CANCELLED')::BIGINT AS cancelled_trips,
                    COUNT(*) FILTER (WHERE status = 'NO_DRIVER_FOUND')::BIGINT AS no_driver_trips,
                    COALESCE(SUM(CASE WHEN status = 'COMPLETED' THEN locked_fare_minor ELSE 0 END), 0)::BIGINT AS gmv,
                    COALESCE(SUM(CASE WHEN status = 'COMPLETED' THEN platform_commission_minor ELSE 0 END), 0)::BIGINT AS commission,
                    COALESCE(AVG(eta_error_seconds) FILTER (WHERE eta_error_seconds IS NOT NULL), 0.0)::DOUBLE PRECISION AS avg_eta_err
                FROM v_trip_analytics
                WHERE created_at >= :fromTs AND created_at <= :toTs
                """)
                .param("fromTs", Timestamp.from(from))
                .param("toTs", Timestamp.from(to))
                .query((rs, rowNum) -> {
                    long total = rs.getLong("total_trips");
                    long completed = rs.getLong("completed_trips");
                    double rate = total == 0 ? 0.0 : Math.round((completed * 10000.0) / total) / 100.0;
                    double avgEtaErr = Math.round(rs.getDouble("avg_eta_err") * 10.0) / 10.0;
                    return new AnalyticsQueryPort.SummaryView(
                            total,
                            completed,
                            rs.getLong("cancelled_trips"),
                            rs.getLong("no_driver_trips"),
                            rate,
                            rs.getLong("gmv"),
                            rs.getLong("commission"),
                            avgEtaErr,
                            activeOnline,
                            Money.CURRENCY_KGS
                    );
                })
                .single();
    }

    @Transactional(readOnly = true)
    public List<AnalyticsQueryPort.TimeseriesPoint> timeseries(
            Instant from, Instant to, AnalyticsQueryPort.Granularity granularity
    ) {
        String truncUnit = granularity == AnalyticsQueryPort.Granularity.HOUR ? "hour" : "day";
        String sql = """
                SELECT
                    date_trunc('%s', created_at) AS bucket,
                    COUNT(*) FILTER (WHERE status = 'COMPLETED')::BIGINT AS completed_cnt,
                    COUNT(*) FILTER (WHERE status = 'CANCELLED')::BIGINT AS cancelled_cnt,
                    COALESCE(SUM(CASE WHEN status = 'COMPLETED' THEN locked_fare_minor ELSE 0 END), 0)::BIGINT AS rev_minor,
                    COALESCE(AVG(congestion_ratio), 1.0)::DOUBLE PRECISION AS avg_cong,
                    COALESCE(AVG(eta_error_seconds) FILTER (WHERE eta_error_seconds IS NOT NULL), 0.0)::DOUBLE PRECISION AS avg_err
                FROM v_trip_analytics
                WHERE created_at >= :fromTs AND created_at <= :toTs
                GROUP BY bucket
                ORDER BY bucket ASC
                """.formatted(truncUnit);

        return jdbcClient.sql(sql)
                .param("fromTs", Timestamp.from(from))
                .param("toTs", Timestamp.from(to))
                .query((rs, rowNum) -> new AnalyticsQueryPort.TimeseriesPoint(
                        rs.getTimestamp("bucket").toInstant(),
                        rs.getLong("completed_cnt"),
                        rs.getLong("cancelled_cnt"),
                        rs.getLong("rev_minor"),
                        Math.round(rs.getDouble("avg_cong") * 100.0) / 100.0,
                        Math.round(rs.getDouble("avg_err") * 10.0) / 10.0
                ))
                .list();
    }

    @Transactional(readOnly = true)
    public List<TripAnalyticsExportRow> fetchTripsForExport(Instant from, Instant to) {
        return jdbcClient.sql("""
                SELECT trip_id, order_type, car_class, stops_count,
                       pickup_lat, pickup_lng, dropoff_lat, dropoff_lng,
                       planned_distance_meters, covered_distance_meters,
                       planned_eta_seconds, actual_duration_seconds,
                       congestion_ratio, congestion_level, traffic_source,
                       hour_of_day_bishkek, day_of_week_bishkek,
                       created_at, completed_at
                FROM v_ml_eta_training_features
                WHERE created_at >= :fromTs AND created_at <= :toTs
                ORDER BY created_at ASC
                """)
                .param("fromTs", Timestamp.from(from))
                .param("toTs", Timestamp.from(to))
                .query((rs, rowNum) -> new TripAnalyticsExportRow(
                        rs.getObject("trip_id", UUID.class),
                        rs.getString("order_type"),
                        rs.getString("car_class"),
                        rs.getInt("stops_count"),
                        rs.getDouble("pickup_lat"),
                        rs.getDouble("pickup_lng"),
                        rs.getDouble("dropoff_lat"),
                        rs.getDouble("dropoff_lng"),
                        rs.getInt("planned_distance_meters"),
                        rs.getInt("covered_distance_meters"),
                        rs.getInt("planned_eta_seconds"),
                        rs.getInt("actual_duration_seconds"),
                        rs.getDouble("congestion_ratio"),
                        rs.getString("congestion_level"),
                        rs.getString("traffic_source"),
                        rs.getInt("hour_of_day_bishkek"),
                        rs.getInt("day_of_week_bishkek"),
                        rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("completed_at").toInstant()
                ))
                .list();
    }

    @Transactional(readOnly = true)
    public List<TelemetryExportRow> fetchTelemetryForExport(Instant from, Instant to) {
        return jdbcClient.sql("""
                SELECT id, trip_id,
                       ST_Y(location::geometry) AS lat,
                       ST_X(location::geometry) AS lng,
                       heading, speed_kmh, accuracy_m, recorded_at
                FROM trip_telemetry_points
                WHERE recorded_at >= :fromTs AND recorded_at <= :toTs
                ORDER BY recorded_at ASC, id ASC
                """)
                .param("fromTs", Timestamp.from(from))
                .param("toTs", Timestamp.from(to))
                .query((rs, rowNum) -> new TelemetryExportRow(
                        rs.getLong("id"),
                        rs.getObject("trip_id", UUID.class),
                        rs.getDouble("lat"),
                        rs.getDouble("lng"),
                        (Double) rs.getObject("heading", Double.class),
                        (Double) rs.getObject("speed_kmh", Double.class),
                        (Double) rs.getObject("accuracy_m", Double.class),
                        rs.getTimestamp("recorded_at").toInstant()
                ))
                .list();
    }
}
