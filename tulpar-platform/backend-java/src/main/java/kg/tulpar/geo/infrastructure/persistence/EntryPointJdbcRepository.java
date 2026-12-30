package kg.tulpar.geo.infrastructure.persistence;

import kg.tulpar.common.api.CursorCodec;
import kg.tulpar.common.api.CursorPage;
import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.GeoPoint;
import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.geo.domain.EntryPointAdminPort;
import kg.tulpar.geo.domain.EntryPointQueryPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

@Repository
public class EntryPointJdbcRepository implements EntryPointQueryPort, EntryPointAdminPort {

    private static final String SELECT_COLS = """
            id, name_en, name_ky, address,
            ST_Y(location::geometry) AS lat,
            ST_X(location::geometry) AS lng,
            barrier_code, driver_instructions_en, driver_instructions_ky, created_at
            """;

    private final JdbcClient jdbcClient;
    private final TimeProvider timeProvider;

    public EntryPointJdbcRepository(JdbcClient jdbcClient, TimeProvider timeProvider) {
        this.jdbcClient = jdbcClient;
        this.timeProvider = timeProvider;
    }

    @Override
    @Transactional(readOnly = true)
    public List<NearbyEntryPoint> findNearby(GeoPoint point, int radiusMeters, String lang) {
        String sql = """
                SELECT id, name_en, name_ky, address,
                       ST_Y(location::geometry) AS lat,
                       ST_X(location::geometry) AS lng,
                       barrier_code, driver_instructions_en, driver_instructions_ky,
                       ROUND(ST_Distance(location, ST_SetSRID(ST_MakePoint(:lng, :lat), 4326)::geography))::int AS distance_meters
                FROM entry_points
                WHERE deleted_at IS NULL
                  AND ST_DWithin(location, ST_SetSRID(ST_MakePoint(:lng, :lat), 4326)::geography, :radius)
                ORDER BY distance_meters ASC
                LIMIT 25
                """;
        boolean isKy = "ky".equalsIgnoreCase(lang);
        return jdbcClient.sql(sql)
                .param("lat", point.lat())
                .param("lng", point.lng())
                .param("radius", radiusMeters)
                .query((rs, rowNum) -> new NearbyEntryPoint(
                        rs.getObject("id", UUID.class),
                        isKy ? rs.getString("name_ky") : rs.getString("name_en"),
                        rs.getString("address"),
                        rs.getDouble("lat"),
                        rs.getDouble("lng"),
                        rs.getString("barrier_code"),
                        isKy ? rs.getString("driver_instructions_ky") : rs.getString("driver_instructions_en"),
                        rs.getInt("distance_meters")
                ))
                .list();
    }

    @Override
    @Transactional(readOnly = true)
    public List<EntryPointSnapshot> findMatchingByQuery(String query, int limit) {
        String pattern = "%" + query.trim() + "%";
        String sql = "SELECT " + SELECT_COLS + """
                FROM entry_points
                WHERE deleted_at IS NULL
                  AND (name_en ILIKE :pat OR name_ky ILIKE :pat OR address ILIKE :pat)
                ORDER BY name_en ASC
                LIMIT :limit
                """;
        return jdbcClient.sql(sql)
                .param("pat", pattern)
                .param("limit", limit)
                .query((rs, rowNum) -> mapSnapshot(rs))
                .list();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<EntryPointSnapshot> findActiveById(UUID entryPointId) {
        String sql = "SELECT " + SELECT_COLS + " FROM entry_points WHERE id = :id AND deleted_at IS NULL";
        return jdbcClient.sql(sql)
                .param("id", entryPointId)
                .query((rs, rowNum) -> mapSnapshot(rs))
                .optional();
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, EntryPointSnapshot> findActiveByIds(Collection<UUID> ids) {
        if (ids == null || ids.isEmpty()) {
            return Map.of();
        }
        String sql = "SELECT " + SELECT_COLS + " FROM entry_points WHERE id IN (:ids) AND deleted_at IS NULL";
        return jdbcClient.sql(sql)
                .param("ids", ids)
                .query((rs, rowNum) -> mapSnapshot(rs))
                .list()
                .stream()
                .collect(Collectors.toMap(EntryPointSnapshot::id, s -> s));
    }

    @Override
    @Transactional(readOnly = true)
    public CursorPage<EntryPointSnapshot> listAdminEntryPoints(String search, String cursor, Integer limit) {
        int normalizedLimit = CursorCodec.normalizeLimit(limit);
        CursorCodec.CursorToken token = CursorCodec.decode(cursor);
        String pat = (search == null || search.isBlank()) ? null : "%" + search.trim() + "%";

        String sql = "SELECT " + SELECT_COLS + """
                FROM entry_points
                WHERE deleted_at IS NULL
                  AND (CAST(:pat AS varchar) IS NULL OR name_en ILIKE CAST(:pat AS varchar)
                       OR name_ky ILIKE CAST(:pat AS varchar) OR address ILIKE CAST(:pat AS varchar)
                       OR barrier_code ILIKE CAST(:pat AS varchar))
                  AND (CAST(:cursorAt AS timestamptz) IS NULL OR (created_at < CAST(:cursorAt AS timestamptz)
                       OR (created_at = CAST(:cursorAt AS timestamptz) AND id < CAST(:cursorId AS uuid))))
                ORDER BY created_at DESC, id DESC
                LIMIT :limitPlusOne
                """;
        List<EntryPointSnapshot> rows = jdbcClient.sql(sql)
                .param("pat", pat)
                .param("cursorAt", token != null ? Timestamp.from(token.createdAt()) : null)
                .param("cursorId", token != null ? token.id() : null)
                .param("limitPlusOne", normalizedLimit + 1)
                .query((rs, rowNum) -> mapSnapshot(rs))
                .list();
        return CursorPage.of(rows, normalizedLimit, ep -> new CursorCodec.CursorToken(ep.createdAt(), ep.id()));
    }

    @Override
    @Transactional
    public EntryPointSnapshot createEntryPoint(EntryPointUpsertCommand cmd) {
        new GeoPoint(cmd.lat(), cmd.lng()).requireWithinBishkek();
        UUID id = UUID.randomUUID();
        Instant now = timeProvider.now();
        String sql = """
                INSERT INTO entry_points (
                    id, name_en, name_ky, address, location, barrier_code,
                    driver_instructions_en, driver_instructions_ky, created_at, updated_at
                ) VALUES (
                    :id, :nameEn, :nameKy, :address,
                    ST_SetSRID(ST_MakePoint(:lng, :lat), 4326)::geography,
                    :barrierCode, :instrEn, :instrKy, :now, :now
                )
                """;
        jdbcClient.sql(sql)
                .param("id", id)
                .param("nameEn", cmd.nameEn())
                .param("nameKy", cmd.nameKy())
                .param("address", cmd.address())
                .param("lng", cmd.lng())
                .param("lat", cmd.lat())
                .param("barrierCode", cmd.barrierCode())
                .param("instrEn", cmd.driverInstructionsEn())
                .param("instrKy", cmd.driverInstructionsKy())
                .param("now", Timestamp.from(now))
                .update();
        return findActiveById(id).orElseThrow();
    }

    @Override
    @Transactional
    public EntryPointSnapshot updateEntryPoint(UUID id, EntryPointUpsertCommand cmd) {
        EntryPointSnapshot existing = findActiveById(id)
                .orElseThrow(() -> new TulparException(ErrorCode.RESOURCE_NOT_FOUND, "EntryPoint not found."));
        double lat = cmd.lat();
        double lng = cmd.lng();
        new GeoPoint(lat, lng).requireWithinBishkek();
        Instant now = timeProvider.now();
        String sql = """
                UPDATE entry_points
                SET name_en = COALESCE(CAST(:nameEn AS varchar), name_en),
                    name_ky = COALESCE(CAST(:nameKy AS varchar), name_ky),
                    address = COALESCE(CAST(:address AS varchar), address),
                    location = ST_SetSRID(ST_MakePoint(:lng, :lat), 4326)::geography,
                    barrier_code = CAST(:barrierCode AS varchar),
                    driver_instructions_en = CAST(:instrEn AS text),
                    driver_instructions_ky = CAST(:instrKy AS text),
                    updated_at = :now
                WHERE id = :id AND deleted_at IS NULL
                """;
        jdbcClient.sql(sql)
                .param("id", id)
                .param("nameEn", cmd.nameEn() != null ? cmd.nameEn() : existing.nameEn())
                .param("nameKy", cmd.nameKy() != null ? cmd.nameKy() : existing.nameKy())
                .param("address", cmd.address() != null ? cmd.address() : existing.address())
                .param("lat", lat)
                .param("lng", lng)
                .param("barrierCode", cmd.barrierCode())
                .param("instrEn", cmd.driverInstructionsEn())
                .param("instrKy", cmd.driverInstructionsKy())
                .param("now", Timestamp.from(now))
                .update();
        return findActiveById(id).orElseThrow();
    }

    @Override
    @Transactional
    public void softDeleteEntryPoint(UUID id) {
        int updated = jdbcClient.sql(
                        "UPDATE entry_points SET deleted_at = :now, updated_at = :now WHERE id = :id AND deleted_at IS NULL")
                .param("id", id)
                .param("now", Timestamp.from(timeProvider.now()))
                .update();
        if (updated == 0) {
            throw new TulparException(ErrorCode.RESOURCE_NOT_FOUND, "EntryPoint not found.");
        }
    }

    private EntryPointSnapshot mapSnapshot(ResultSet rs) throws SQLException {
        return new EntryPointSnapshot(
                rs.getObject("id", UUID.class),
                rs.getString("name_en"),
                rs.getString("name_ky"),
                rs.getString("address"),
                rs.getDouble("lat"),
                rs.getDouble("lng"),
                rs.getString("barrier_code"),
                rs.getString("driver_instructions_en"),
                rs.getString("driver_instructions_ky"),
                rs.getTimestamp("created_at").toInstant()
        );
    }
}
