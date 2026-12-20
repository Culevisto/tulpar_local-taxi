package kg.tulpar.driver.infrastructure.persistence;

import kg.tulpar.common.domain.GeoPoint;
import kg.tulpar.common.domain.enums.CarClass;
import kg.tulpar.driver.domain.DriverDispatchQueryPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Repository
public class DriverDispatchJdbcRepository {

    private static final String BASE_AVAILABLE_CONDITIONS = """
            u.status = 'ACTIVE'
              AND dp.is_online = TRUE
              AND dp.verification_status = 'VERIFIED'
              AND v.approved = TRUE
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

    private final JdbcClient jdbcClient;

    public DriverDispatchJdbcRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Transactional(readOnly = true)
    public int countNearbyVerifiedOnlineDrivers(GeoPoint pickup, CarClass carClass, boolean womenOnly, int radiusMeters) {
        String sql = """
                SELECT COUNT(*)
                FROM driver_profiles dp
                JOIN users u ON u.id = dp.user_id
                JOIN vehicles v ON v.driver_user_id = dp.user_id
                WHERE """ + "\n" + BASE_AVAILABLE_CONDITIONS + """
                  AND v.car_class = :carClass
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
    public Map<CarClass, Integer> countNearbyVerifiedOnlineDriversByClass(
            GeoPoint pickup,
            boolean womenOnly,
            int radiusMeters
    ) {
        String sql = """
                SELECT v.car_class, COUNT(*)::int AS cnt
                FROM driver_profiles dp
                JOIN users u ON u.id = dp.user_id
                JOIN vehicles v ON v.driver_user_id = dp.user_id
                WHERE """ + "\n" + BASE_AVAILABLE_CONDITIONS + """
                  AND ST_DWithin(dp.last_location, ST_SetSRID(ST_MakePoint(:lng, :lat), 4326)::geography, :radius)
                GROUP BY v.car_class
                """;
        Map<CarClass, Integer> counts = new EnumMap<>(CarClass.class);
        jdbcClient.sql(sql)
                .param("womenOnly", womenOnly)
                .param("lng", pickup.lng())
                .param("lat", pickup.lat())
                .param("radius", radiusMeters)
                .query((rs, rowNum) -> {
                    counts.put(CarClass.valueOf(rs.getString("car_class")), rs.getInt("cnt"));
                    return null;
                })
                .list();
        return counts;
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
                WHERE """ + "\n" + BASE_AVAILABLE_CONDITIONS + excludedClause + """
                  AND v.car_class = :carClass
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
}
