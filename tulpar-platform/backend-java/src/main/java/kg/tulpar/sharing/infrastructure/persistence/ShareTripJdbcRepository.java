package kg.tulpar.sharing.infrastructure.persistence;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

@Repository
public class ShareTripJdbcRepository {

    public record ShareTokenRow(
            UUID id,
            UUID tripId,
            String tokenHash,
            String tokenEncrypted,
            Instant expiresAt,
            Instant revokedAt,
            Instant createdAt
    ) {
        public boolean isActiveAt(Instant now) {
            return revokedAt == null && expiresAt.isAfter(now);
        }
    }

    private final JdbcClient jdbcClient;

    public ShareTripJdbcRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public static String sha256Hex(String rawToken) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(rawToken.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    @Transactional
    public void insertToken(
            UUID id, UUID tripId, String tokenHash, String tokenEncrypted, Instant expiresAt, Instant createdAt
    ) {
        jdbcClient.sql("""
                INSERT INTO trip_share_tokens (id, trip_id, token_hash, token_encrypted, expires_at, created_at)
                VALUES (:id, :tripId, :hash, :tokenEncrypted, :expiresAt, :createdAt)
                """)
                .param("id", id)
                .param("tripId", tripId)
                .param("hash", tokenHash)
                .param("tokenEncrypted", tokenEncrypted)
                .param("expiresAt", Timestamp.from(expiresAt))
                .param("createdAt", Timestamp.from(createdAt))
                .update();
    }

    @Transactional(readOnly = true)
    public Optional<ShareTokenRow> findByRawToken(String rawToken) {
        String hash = sha256Hex(rawToken);
        return jdbcClient.sql("""
                SELECT id, trip_id, token_hash, token_encrypted, expires_at, revoked_at, created_at
                FROM trip_share_tokens
                WHERE token_hash = :hash
                """)
                .param("hash", hash)
                .query(this::mapRow)
                .optional();
    }

    @Transactional(readOnly = true)
    public Optional<ShareTokenRow> findLatestActiveByTripId(UUID tripId, Instant now) {
        return jdbcClient.sql("""
                SELECT id, trip_id, token_hash, token_encrypted, expires_at, revoked_at, created_at
                FROM trip_share_tokens
                WHERE trip_id = :tripId AND revoked_at IS NULL AND expires_at > :now
                ORDER BY created_at DESC
                LIMIT 1
                """)
                .param("tripId", tripId)
                .param("now", Timestamp.from(now))
                .query(this::mapRow)
                .optional();
    }

    @Transactional
    public void revokeAllForTrip(UUID tripId, Instant now) {
        jdbcClient.sql("""
                UPDATE trip_share_tokens
                SET revoked_at = :now
                WHERE trip_id = :tripId AND revoked_at IS NULL
                """)
                .param("now", Timestamp.from(now))
                .param("tripId", tripId)
                .update();
    }

    private ShareTokenRow mapRow(java.sql.ResultSet rs, int rowNum) throws java.sql.SQLException {
        Timestamp revoked = rs.getTimestamp("revoked_at");
        return new ShareTokenRow(
                rs.getObject("id", UUID.class),
                rs.getObject("trip_id", UUID.class),
                rs.getString("token_hash"),
                rs.getString("token_encrypted"),
                rs.getTimestamp("expires_at").toInstant(),
                revoked != null ? revoked.toInstant() : null,
                rs.getTimestamp("created_at").toInstant()
        );
    }
}
