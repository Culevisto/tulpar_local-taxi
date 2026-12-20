package kg.tulpar.driver.infrastructure.persistence;

import kg.tulpar.common.api.CursorCodec;
import kg.tulpar.common.api.CursorPage;
import kg.tulpar.common.domain.GeoPoint;
import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.common.domain.enums.CarClass;
import kg.tulpar.common.domain.enums.DriverVerification;
import kg.tulpar.driver.domain.DriverDispatchQueryPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Repository
public class DriverJdbcRepository {

    public record DriverRow(
            UUID userId,
            String phone,
            String firstName,
            String lastName,
            int ratingSum,
            int ratingCount,
            DriverVerification verificationStatus,
            String rejectionReason,
            String licenseNumber,
            boolean womenVerified,
            boolean online,
            Double lat,
            Double lng,
            Double heading,
            Double speedKmh,
            Instant locationUpdatedAt,
            Instant createdAt,
            UUID vehicleId,
            String make,
            String model,
            Integer year,
            String color,
            String plateNumber,
            CarClass carClass,
            Boolean vehicleApproved
    ) {
        public double ratingAverage() {
            if (ratingCount == 0) {
                return 5.0;
            }
            return Math.round(((double) ratingSum / ratingCount) * 100.0) / 100.0;
        }

        public DriverDispatchQueryPort.VehicleSnapshot toVehicleSnapshot() {
            if (vehicleId == null) {
                return null;
            }
            return new DriverDispatchQueryPort.VehicleSnapshot(
                    vehicleId,
                    make,
                    model,
                    year != null ? year : 0,
                    color,
                    plateNumber,
                    carClass,
                    Boolean.TRUE.equals(vehicleApproved)
            );
        }
    }

    private static final String BASE_SELECT = """
            SELECT u.id AS user_id, u.phone, u.first_name, u.last_name, u.rating_sum, u.rating_count,
                   COALESCE(dp.verification_status, 'UNSUBMITTED') AS verification_status,
                   dp.rejection_reason, dp.license_number,
                   COALESCE(dp.women_verified, FALSE) AS women_verified,
                   COALESCE(dp.is_online, FALSE) AS is_online,
                   CASE WHEN dp.last_location IS NOT NULL THEN ST_Y(dp.last_location::geometry) END AS lat,
                   CASE WHEN dp.last_location IS NOT NULL THEN ST_X(dp.last_location::geometry) END AS lng,
                   dp.last_heading, dp.last_speed_kmh, dp.last_location_at,
                   COALESCE(dp.created_at, u.created_at) AS created_at,
                   v.id AS vehicle_id, v.make, v.model, v.year, v.color, v.plate_number, v.car_class, v.approved
            FROM users u
            LEFT JOIN driver_profiles dp ON dp.user_id = u.id
            LEFT JOIN vehicles v ON v.driver_user_id = u.id
            WHERE u.role = 'DRIVER'
            """;

    private final JdbcClient jdbcClient;
    private final TimeProvider timeProvider;

    public DriverJdbcRepository(JdbcClient jdbcClient, TimeProvider timeProvider) {
        this.jdbcClient = jdbcClient;
        this.timeProvider = timeProvider;
    }

    @Transactional(readOnly = true)
    public Optional<DriverRow> findDriverById(UUID userId) {
        return jdbcClient.sql(BASE_SELECT + " AND u.id = :userId")
                .param("userId", userId)
                .query((rs, rowNum) -> mapRow(rs))
                .optional();
    }

    @Transactional(readOnly = true)
    public boolean existsVehicleByPlateForOtherDriver(String plateNumber, UUID driverId) {
        Integer count = jdbcClient.sql(
                        "SELECT COUNT(*) FROM vehicles WHERE LOWER(plate_number) = LOWER(:plate) AND driver_user_id <> :driverId")
                .param("plate", plateNumber.trim())
                .param("driverId", driverId)
                .query(Integer.class)
                .single();
        return count != null && count > 0;
    }

    @Transactional
    public void upsertProfileAndVehicle(
            UUID driverId,
            String licenseNumber,
            String make,
            String model,
            int year,
            String color,
            String plateNumber,
            CarClass carClass
    ) {
        Instant now = timeProvider.now();
        jdbcClient.sql("""
                INSERT INTO driver_profiles (
                    user_id, verification_status, rejection_reason, license_number,
                    women_verified, is_online, created_at, updated_at
                ) VALUES (
                    :userId, 'PENDING_VERIFICATION', NULL, :licenseNumber,
                    FALSE, FALSE, :now, :now
                )
                ON CONFLICT (user_id) DO UPDATE SET
                    verification_status = 'PENDING_VERIFICATION',
                    rejection_reason = NULL,
                    license_number = EXCLUDED.license_number,
                    is_online = FALSE,
                    updated_at = EXCLUDED.updated_at
                """)
                .param("userId", driverId)
                .param("licenseNumber", licenseNumber.trim())
                .param("now", Timestamp.from(now))
                .update();

        jdbcClient.sql("""
                INSERT INTO vehicles (
                    id, driver_user_id, make, model, year, color, plate_number, car_class, approved, created_at, updated_at
                ) VALUES (
                    :id, :driverId, :make, :model, :year, :color, :plateNumber, :carClass, FALSE, :now, :now
                )
                ON CONFLICT (driver_user_id) DO UPDATE SET
                    make = EXCLUDED.make,
                    model = EXCLUDED.model,
                    year = EXCLUDED.year,
                    color = EXCLUDED.color,
                    plate_number = EXCLUDED.plate_number,
                    car_class = EXCLUDED.car_class,
                    approved = FALSE,
                    updated_at = EXCLUDED.updated_at
                """)
                .param("id", UUID.randomUUID())
                .param("driverId", driverId)
                .param("make", make.trim())
                .param("model", model.trim())
                .param("year", year)
                .param("color", color.trim())
                .param("plateNumber", plateNumber.trim())
                .param("carClass", carClass.name())
                .param("now", Timestamp.from(now))
                .update();
    }

    @Transactional
    public Instant setAvailability(UUID driverId, boolean online, GeoPoint point) {
        Instant now = timeProvider.now();
        if (point != null) {
            jdbcClient.sql("""
                    UPDATE driver_profiles
                    SET is_online = :online,
                        last_location = ST_SetSRID(ST_MakePoint(:lng, :lat), 4326)::geography,
                        last_location_at = :now,
                        updated_at = :now
                    WHERE user_id = :driverId
                    """)
                    .param("online", online)
                    .param("lng", point.lng())
                    .param("lat", point.lat())
                    .param("now", Timestamp.from(now))
                    .param("driverId", driverId)
                    .update();
        } else {
            jdbcClient.sql("UPDATE driver_profiles SET is_online = :online, updated_at = :now WHERE user_id = :driverId")
                    .param("online", online)
                    .param("now", Timestamp.from(now))
                    .param("driverId", driverId)
                    .update();
        }
        return now;
    }

    @Transactional
    public void updateLocation(UUID driverId, GeoPoint point, Double heading, Double speedKmh) {
        Instant now = timeProvider.now();
        jdbcClient.sql("""
                UPDATE driver_profiles
                SET last_location = ST_SetSRID(ST_MakePoint(:lng, :lat), 4326)::geography,
                    last_heading = COALESCE(CAST(:heading AS real), last_heading),
                    last_speed_kmh = COALESCE(CAST(:speedKmh AS real), last_speed_kmh),
                    last_location_at = :now,
                    updated_at = :now
                WHERE user_id = :driverId
                """)
                .param("lng", point.lng())
                .param("lat", point.lat())
                .param("heading", heading)
                .param("speedKmh", speedKmh)
                .param("now", Timestamp.from(now))
                .param("driverId", driverId)
                .update();
    }

    @Transactional
    public void applyVerificationDecision(
            UUID driverId,
            DriverVerification status,
            String rejectionReason,
            boolean approveVehicle,
            Boolean womenVerified,
            boolean forceOffline
    ) {
        Instant now = timeProvider.now();
        jdbcClient.sql("""
                INSERT INTO driver_profiles (
                    user_id, verification_status, rejection_reason, women_verified, is_online, created_at, updated_at
                ) VALUES (
                    :driverId, :status, CAST(:reason AS text), COALESCE(CAST(:womenVerified AS boolean), FALSE), FALSE, :now, :now
                )
                ON CONFLICT (user_id) DO UPDATE SET
                    verification_status = EXCLUDED.verification_status,
                    rejection_reason = EXCLUDED.rejection_reason,
                    women_verified = COALESCE(CAST(:womenVerified AS boolean), driver_profiles.women_verified),
                    is_online = CASE WHEN :forceOffline THEN FALSE ELSE driver_profiles.is_online END,
                    updated_at = EXCLUDED.updated_at
                """)
                .param("driverId", driverId)
                .param("status", status.name())
                .param("reason", rejectionReason)
                .param("womenVerified", womenVerified)
                .param("forceOffline", forceOffline)
                .param("now", Timestamp.from(now))
                .update();

        if (status == DriverVerification.VERIFIED) {
            jdbcClient.sql("UPDATE vehicles SET approved = :approved, updated_at = :now WHERE driver_user_id = :driverId")
                    .param("approved", approveVehicle)
                    .param("now", Timestamp.from(now))
                    .param("driverId", driverId)
                    .update();
        }
    }

    @Transactional
    public void updateWomenVerified(UUID driverId, boolean womenVerified) {
        jdbcClient.sql("UPDATE driver_profiles SET women_verified = :womenVerified, updated_at = :now WHERE user_id = :driverId")
                .param("womenVerified", womenVerified)
                .param("now", Timestamp.from(timeProvider.now()))
                .param("driverId", driverId)
                .update();
    }

    private static final String AVAILABLE_CANDIDATE_CONDITIONS = """
            u.status = 'ACTIVE'
              AND dp.is_online = TRUE
              AND dp.verification_status = 'VERIFIED'
              AND v.approved = TRUE
              AND v.car_class = :carClass
              AND (:womenOnly = FALSE OR dp.women_verified = TRUE)
              AND dp.last_location IS NOT NULL
              AND NOT EXISTS (
                  SELECT 1 FROM trips t
                  WHERE t.driver_id = dp.user_id
                    AND t.status NOT IN ('COMPLETED', 'CANCELLED', 'NO_DRIVER_FOUND')
              )
              AND NOT EXISTS (
                  SELECT 1 FROM dispatch_offers o
                  WHERE o.driver_id = dp.user_id
                    AND o.status = 'PENDING'
              )
            """;

    @Transactional(readOnly = true)
    public int countNearbyVerifiedOnlineDrivers(GeoPoint pickup, CarClass carClass, boolean womenOnly, int radiusMeters) {
        String sql = """
                SELECT COUNT(*)
                FROM driver_profiles dp
                JOIN users u ON u.id = dp.user_id
                JOIN vehicles v ON v.driver_user_id = dp.user_id
                WHERE """ + "\n" + AVAILABLE_CANDIDATE_CONDITIONS + """
                  AND ST_DWithin(dp.last_location, ST_SetSRID(ST_MakePoint(:lng, :lat), 4326)::geography, :radius)
                """;
        Integer count = jdbcClient.sql(sql)
                .param("carClass", carClass.name())
                .param("womenOnly", womenOnly)
                .param("lng", pickup.lng())
                .param("lat", pickup.lat())
                .param("radius", radiusMeters)
                .query(Integer.class)
                .single();
        return count != null ? count : 0;
    }

    @Transactional(readOnly = true)
    public Optional<DriverDispatchQueryPort.CandidateDriver> findNearestCandidate(
            GeoPoint pickup,
            CarClass carClass,
            boolean womenOnly,
            Set<UUID> excludedDriverIds,
            int radiusMeters
    ) {
        boolean hasExcluded = excludedDriverIds != null && !excludedDriverIds.isEmpty();
        String excludedClause = hasExcluded ? "  AND dp.user_id NOT IN (:excluded)\n" : "";
        String sql = """
                SELECT dp.user_id,
                       ROUND(ST_Distance(dp.last_location, ST_SetSRID(ST_MakePoint(:lng, :lat), 4326)::geography))::int AS dist_m
                FROM driver_profiles dp
                JOIN users u ON u.id = dp.user_id
                JOIN vehicles v ON v.driver_user_id = dp.user_id
                WHERE """ + "\n" + AVAILABLE_CANDIDATE_CONDITIONS + excludedClause + """
                  AND ST_DWithin(dp.last_location, ST_SetSRID(ST_MakePoint(:lng, :lat), 4326)::geography, :radius)
                ORDER BY dist_m ASC
                LIMIT 1
                """;
        JdbcClient.StatementSpec spec = jdbcClient.sql(sql)
                .param("carClass", carClass.name())
                .param("womenOnly", womenOnly)
                .param("lng", pickup.lng())
                .param("lat", pickup.lat())
                .param("radius", radiusMeters);
        if (hasExcluded) {
            spec = spec.param("excluded", excludedDriverIds);
        }
        return spec.query((rs, rowNum) -> new DriverDispatchQueryPort.CandidateDriver(
                        rs.getObject("user_id", UUID.class),
                        rs.getInt("dist_m")
                ))
                .optional();
    }

    @Transactional(readOnly = true)
    public CursorPage<DriverRow> listDrivers(
            DriverVerification status,
            Boolean womenVerified,
            String search,
            String cursor,
            Integer limit
    ) {
        int normalizedLimit = CursorCodec.normalizeLimit(limit);
        CursorCodec.CursorToken token = CursorCodec.decode(cursor);
        String pat = (search == null || search.isBlank()) ? null : "%" + search.trim() + "%";
        String sql = BASE_SELECT + """
                  AND (CAST(:status AS varchar) IS NULL OR COALESCE(dp.verification_status, 'UNSUBMITTED') = CAST(:status AS varchar))
                  AND (CAST(:womenVerified AS boolean) IS NULL OR COALESCE(dp.women_verified, FALSE) = CAST(:womenVerified AS boolean))
                  AND (CAST(:pat AS varchar) IS NULL OR u.phone ILIKE CAST(:pat AS varchar)
                       OR u.first_name ILIKE CAST(:pat AS varchar) OR u.last_name ILIKE CAST(:pat AS varchar)
                       OR v.plate_number ILIKE CAST(:pat AS varchar))
                  AND (CAST(:cursorAt AS timestamptz) IS NULL OR (COALESCE(dp.created_at, u.created_at) < CAST(:cursorAt AS timestamptz)
                       OR (COALESCE(dp.created_at, u.created_at) = CAST(:cursorAt AS timestamptz) AND u.id < CAST(:cursorId AS uuid))))
                ORDER BY COALESCE(dp.created_at, u.created_at) DESC, u.id DESC
                LIMIT :limitPlusOne
                """;
        List<DriverRow> rows = jdbcClient.sql(sql)
                .param("status", status != null ? status.name() : null)
                .param("womenVerified", womenVerified)
                .param("pat", pat)
                .param("cursorAt", token != null ? Timestamp.from(token.createdAt()) : null)
                .param("cursorId", token != null ? token.id() : null)
                .param("limitPlusOne", normalizedLimit + 1)
                .query((rs, rowNum) -> mapRow(rs))
                .list();
        return CursorPage.of(rows, normalizedLimit, r -> new CursorCodec.CursorToken(r.createdAt(), r.userId()));
    }

    private DriverRow mapRow(ResultSet rs) throws SQLException {
        UUID vehicleId = rs.getObject("vehicle_id", UUID.class);
        String carClassRaw = rs.getString("car_class");
        Integer year = (Integer) rs.getObject("year");
        Boolean approved = (Boolean) rs.getObject("approved");
        Timestamp locAt = rs.getTimestamp("last_location_at");
        Double lat = rs.getObject("lat") != null ? rs.getDouble("lat") : null;
        Double lng = rs.getObject("lng") != null ? rs.getDouble("lng") : null;
        Double heading = rs.getObject("last_heading") != null ? rs.getDouble("last_heading") : null;
        Double speed = rs.getObject("last_speed_kmh") != null ? rs.getDouble("last_speed_kmh") : null;

        return new DriverRow(
                rs.getObject("user_id", UUID.class),
                rs.getString("phone"),
                rs.getString("first_name"),
                rs.getString("last_name"),
                rs.getInt("rating_sum"),
                rs.getInt("rating_count"),
                DriverVerification.valueOf(rs.getString("verification_status")),
                rs.getString("rejection_reason"),
                rs.getString("license_number"),
                rs.getBoolean("women_verified"),
                rs.getBoolean("is_online"),
                lat,
                lng,
                heading,
                speed,
                locAt != null ? locAt.toInstant() : null,
                rs.getTimestamp("created_at").toInstant(),
                vehicleId,
                rs.getString("make"),
                rs.getString("model"),
                year,
                rs.getString("color"),
                rs.getString("plate_number"),
                carClassRaw != null ? CarClass.valueOf(carClassRaw) : null,
                approved
        );
    }
}
