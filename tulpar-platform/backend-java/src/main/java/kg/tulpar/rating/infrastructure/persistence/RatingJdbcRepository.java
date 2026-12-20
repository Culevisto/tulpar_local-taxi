package kg.tulpar.rating.infrastructure.persistence;

import kg.tulpar.common.api.CursorCodec;
import kg.tulpar.common.api.CursorPage;
import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.common.domain.enums.ComplaintStatus;
import kg.tulpar.rating.domain.RatingAdminPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Repository
public class RatingJdbcRepository {

    public record RatingRow(
            UUID id,
            UUID tripId,
            UUID raterId,
            UUID rateeId,
            String direction,
            int score,
            String comment,
            Instant createdAt
    ) {
    }

    private final JdbcClient jdbcClient;
    private final TimeProvider timeProvider;

    public RatingJdbcRepository(JdbcClient jdbcClient, TimeProvider timeProvider) {
        this.jdbcClient = jdbcClient;
        this.timeProvider = timeProvider;
    }

    @Transactional
    public void insertRating(
            UUID id, UUID tripId, UUID raterId, UUID rateeId,
            String direction, int score, String comment, Instant createdAt
    ) {
        jdbcClient.sql("""
                INSERT INTO ratings (id, trip_id, rater_id, ratee_id, direction, score, comment, created_at)
                VALUES (:id, :tripId, :raterId, :rateeId, :direction, :score, :comment, :createdAt)
                """)
                .param("id", id)
                .param("tripId", tripId)
                .param("raterId", raterId)
                .param("rateeId", rateeId)
                .param("direction", direction)
                .param("score", score)
                .param("comment", comment)
                .param("createdAt", Timestamp.from(createdAt))
                .update();
    }

    @Transactional(readOnly = true)
    public boolean hasRated(UUID tripId, UUID raterId) {
        Integer found = jdbcClient.sql("""
                SELECT 1 FROM ratings WHERE trip_id = :tripId AND rater_id = :raterId LIMIT 1
                """)
                .param("tripId", tripId)
                .param("raterId", raterId)
                .query(Integer.class)
                .optional()
                .orElse(null);
        return found != null;
    }

    @Transactional(readOnly = true)
    public Set<UUID> findRatedTripIds(Collection<UUID> tripIds, UUID raterId) {
        if (tripIds == null || tripIds.isEmpty() || raterId == null) {
            return Set.of();
        }
        List<UUID> found = jdbcClient.sql("""
                SELECT trip_id FROM ratings
                WHERE rater_id = :raterId AND trip_id IN (:tripIds)
                """)
                .param("raterId", raterId)
                .param("tripIds", tripIds)
                .query(UUID.class)
                .list();
        return new HashSet<>(found);
    }

    @Transactional
    public void insertComplaint(
            UUID id, UUID tripId, UUID reporterId, UUID reportedUserId,
            String category, String description, Instant now
    ) {
        jdbcClient.sql("""
                INSERT INTO complaints (
                    id, trip_id, reporter_id, reported_user_id, category, description, status, created_at, updated_at
                ) VALUES (
                    :id, :tripId, :reporterId, :reportedUserId, :category, :description, 'OPEN', :now, :now
                )
                """)
                .param("id", id)
                .param("tripId", tripId)
                .param("reporterId", reporterId)
                .param("reportedUserId", reportedUserId)
                .param("category", category)
                .param("description", description)
                .param("now", Timestamp.from(now))
                .update();
    }

    @Transactional(readOnly = true)
    public Optional<RatingAdminPort.ComplaintView> findComplaintById(UUID id) {
        return jdbcClient.sql("""
                SELECT id, trip_id, reporter_id, reported_user_id, category, description, status,
                       resolution_note, resolved_by_staff_id, created_at, updated_at
                FROM complaints WHERE id = :id
                """)
                .param("id", id)
                .query(this::mapComplaint)
                .optional();
    }

    @Transactional
    public int updateComplaintStatus(UUID id, ComplaintStatus status, String note, UUID staffId) {
        return jdbcClient.sql("""
                UPDATE complaints
                SET status = :status,
                    resolution_note = :note,
                    resolved_by_staff_id = :staffId,
                    updated_at = :now
                WHERE id = :id
                """)
                .param("status", status.name())
                .param("note", note)
                .param("staffId", staffId)
                .param("now", Timestamp.from(timeProvider.now()))
                .param("id", id)
                .update();
    }

    @Transactional(readOnly = true)
    public List<RatingRow> findRatingsByTripId(UUID tripId) {
        return jdbcClient.sql("""
                SELECT id, trip_id, rater_id, ratee_id, direction, score, comment, created_at
                FROM ratings
                WHERE trip_id = :tripId
                ORDER BY created_at ASC
                """)
                .param("tripId", tripId)
                .query((rs, rowNum) -> new RatingRow(
                        rs.getObject("id", UUID.class),
                        rs.getObject("trip_id", UUID.class),
                        rs.getObject("rater_id", UUID.class),
                        rs.getObject("ratee_id", UUID.class),
                        rs.getString("direction"),
                        rs.getInt("score"),
                        rs.getString("comment"),
                        rs.getTimestamp("created_at").toInstant()
                ))
                .list();
    }

    @Transactional(readOnly = true)
    public List<RatingAdminPort.ComplaintView> findComplaintsByTripId(UUID tripId) {
        return jdbcClient.sql("""
                SELECT id, trip_id, reporter_id, reported_user_id, category, description, status,
                       resolution_note, resolved_by_staff_id, created_at, updated_at
                FROM complaints
                WHERE trip_id = :tripId
                ORDER BY created_at ASC
                """)
                .param("tripId", tripId)
                .query(this::mapComplaint)
                .list();
    }

    @Transactional(readOnly = true)
    public CursorPage<RatingAdminPort.ComplaintView> listComplaints(
            ComplaintStatus status, String cursor, Integer limit
    ) {
        int normalizedLimit = CursorCodec.normalizeLimit(limit);
        CursorCodec.CursorToken token = CursorCodec.decode(cursor);
        List<RatingAdminPort.ComplaintView> rows = jdbcClient.sql("""
                SELECT id, trip_id, reporter_id, reported_user_id, category, description, status,
                       resolution_note, resolved_by_staff_id, created_at, updated_at
                FROM complaints
                WHERE (CAST(:status AS varchar) IS NULL OR status = CAST(:status AS varchar))
                  AND (CAST(:cursorAt AS timestamptz) IS NULL OR (created_at < CAST(:cursorAt AS timestamptz)
                       OR (created_at = CAST(:cursorAt AS timestamptz) AND id < CAST(:cursorId AS uuid))))
                ORDER BY created_at DESC, id DESC
                LIMIT :limitPlusOne
                """)
                .param("status", status != null ? status.name() : null)
                .param("cursorAt", token != null ? Timestamp.from(token.createdAt()) : null)
                .param("cursorId", token != null ? token.id() : null)
                .param("limitPlusOne", normalizedLimit + 1)
                .query(this::mapComplaint)
                .list();

        return CursorPage.of(rows, normalizedLimit, c -> new CursorCodec.CursorToken(c.createdAt(), c.id()));
    }

    private RatingAdminPort.ComplaintView mapComplaint(java.sql.ResultSet rs, int rowNum) throws java.sql.SQLException {
        return new RatingAdminPort.ComplaintView(
                rs.getObject("id", UUID.class),
                rs.getObject("trip_id", UUID.class),
                rs.getObject("reporter_id", UUID.class),
                rs.getObject("reported_user_id", UUID.class),
                rs.getString("category"),
                rs.getString("description"),
                ComplaintStatus.valueOf(rs.getString("status")),
                rs.getString("resolution_note"),
                rs.getObject("resolved_by_staff_id", UUID.class),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant()
        );
    }
}
