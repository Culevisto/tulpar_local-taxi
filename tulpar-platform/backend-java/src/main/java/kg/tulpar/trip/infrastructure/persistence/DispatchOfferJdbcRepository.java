package kg.tulpar.trip.infrastructure.persistence;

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
public class DispatchOfferJdbcRepository {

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

    private final JdbcClient jdbcClient;

    public DispatchOfferJdbcRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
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

    /**
     * Uses ON CONFLICT DO NOTHING so concurrent ux_offers_pending_driver races do not abort
     * the surrounding PostgreSQL transaction (SQLSTATE 25P02).
     */
    @Transactional
    public boolean insertPendingOfferIfNoConflict(
            UUID offerId,
            UUID tripId,
            UUID driverId,
            int seqNo,
            Instant expiresAt,
            Instant now
    ) {
        int inserted = jdbcClient.sql("""
                INSERT INTO dispatch_offers (id, trip_id, driver_id, sequence_no, status, expires_at, created_at)
                VALUES (:id, :tripId, :driverId, :seqNo, 'PENDING', :expiresAt, :createdAt)
                ON CONFLICT DO NOTHING
                """)
                .param("id", offerId)
                .param("tripId", tripId)
                .param("driverId", driverId)
                .param("seqNo", seqNo)
                .param("expiresAt", Timestamp.from(expiresAt))
                .param("createdAt", Timestamp.from(now))
                .update();
        return inserted > 0;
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

    @Transactional(readOnly = true)
    public List<UUID> findStrandedSearchingTripIds(Instant createdBefore, int limit) {
        return jdbcClient.sql("""
                SELECT t.id
                FROM trips t
                WHERE t.status = 'SEARCHING_DRIVER'
                  AND t.created_at <= :createdBefore
                  AND NOT EXISTS (
                      SELECT 1 FROM dispatch_offers o
                      WHERE o.trip_id = t.id AND o.status = 'PENDING'
                  )
                ORDER BY t.created_at ASC
                LIMIT :limit
                """)
                .param("createdBefore", Timestamp.from(createdBefore))
                .param("limit", limit)
                .query(UUID.class)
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

    @Transactional(readOnly = true)
    public Optional<OfferRow> findActivePendingOfferForDriver(UUID driverId, Instant now) {
        return jdbcClient.sql("""
                SELECT id, trip_id, driver_id, sequence_no, status, expires_at, responded_at, created_at
                FROM dispatch_offers
                WHERE driver_id = :driverId AND status = 'PENDING' AND expires_at > :now
                ORDER BY created_at DESC
                LIMIT 1
                """)
                .param("driverId", driverId)
                .param("now", Timestamp.from(now))
                .query((rs, rowNum) -> mapOffer(rs))
                .optional();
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

    private OfferRow mapOffer(ResultSet rs) throws SQLException {
        Timestamp responded = rs.getTimestamp("responded_at");
        return new OfferRow(
                rs.getObject("id", UUID.class),
                rs.getObject("trip_id", UUID.class),
                rs.getObject("driver_id", UUID.class),
                rs.getInt("sequence_no"),
                rs.getString("status"),
                rs.getTimestamp("expires_at").toInstant(),
                responded != null ? responded.toInstant() : null,
                rs.getTimestamp("created_at").toInstant()
        );
    }
}
