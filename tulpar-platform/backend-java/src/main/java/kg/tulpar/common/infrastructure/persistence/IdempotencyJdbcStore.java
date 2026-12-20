package kg.tulpar.common.infrastructure.persistence;

import com.fasterxml.jackson.databind.ObjectMapper;
import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.common.domain.TulparException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

/**
 * Shared advisory-locked idempotency key store backed by {@code idempotency_keys}.
 */
@Repository
public class IdempotencyJdbcStore {

    private static final Duration RETENTION = Duration.ofHours(24);

    public record StoredRecord(
            String requestHash,
            int responseStatus,
            String responseBodyJson
    ) {
    }

    private final JdbcClient jdbcClient;
    private final ObjectMapper objectMapper;
    private final TimeProvider timeProvider;

    public IdempotencyJdbcStore(
            JdbcClient jdbcClient,
            ObjectMapper objectMapper,
            TimeProvider timeProvider
    ) {
        this.jdbcClient = jdbcClient;
        this.objectMapper = objectMapper;
        this.timeProvider = timeProvider;
    }

    public static UUID parseKey(String rawKey) {
        if (rawKey == null || rawKey.isBlank()) {
            throw new TulparException(
                    ErrorCode.VALIDATION_ERROR,
                    "Missing required Idempotency-Key UUID header."
            );
        }
        try {
            return UUID.fromString(rawKey.trim());
        } catch (IllegalArgumentException ex) {
            throw new TulparException(
                    ErrorCode.VALIDATION_ERROR,
                    "Idempotency-Key must be a valid UUID."
            );
        }
    }

    public static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    @Transactional
    public Optional<StoredRecord> findExistingForUpdate(UUID userId, UUID key, String expectedHash) {
        // Serialize concurrent requests sharing (userId, idempotency_key) even before a row exists.
        jdbcClient.sql("SELECT pg_advisory_xact_lock(hashtext(:userKey), hashtext(:idemKey))")
                .param("userKey", userId.toString())
                .param("idemKey", key.toString())
                .query((rs, rowNum) -> Boolean.TRUE)
                .single();

        Optional<StoredRecord> existing = jdbcClient.sql("""
                SELECT request_hash, response_status, response_body::text AS body
                FROM idempotency_keys
                WHERE user_id = :userId AND idempotency_key = :key AND expires_at > :now
                FOR UPDATE
                """)
                .param("userId", userId)
                .param("key", key)
                .param("now", Timestamp.from(timeProvider.now()))
                .query((rs, rowNum) -> new StoredRecord(
                        rs.getString("request_hash"),
                        rs.getInt("response_status"),
                        rs.getString("body")
                ))
                .optional();

        if (existing.isPresent() && !existing.get().requestHash().equals(expectedHash)) {
            throw new TulparException(
                    ErrorCode.IDEMPOTENCY_CONFLICT,
                    "Idempotency-Key has already been used with a different request payload."
            );
        }
        return existing;
    }

    @Transactional
    public void save(UUID userId, UUID key, String requestHash, int responseStatus, Object responseBody) {
        Instant now = timeProvider.now();
        jdbcClient.sql("""
                INSERT INTO idempotency_keys (
                    user_id, idempotency_key, request_hash, response_status, response_body, expires_at, created_at
                ) VALUES (
                    :userId, :key, :hash, :status, CAST(:body AS jsonb), :expiresAt, :createdAt
                )
                ON CONFLICT (user_id, idempotency_key) DO UPDATE SET
                    request_hash = EXCLUDED.request_hash,
                    response_status = EXCLUDED.response_status,
                    response_body = EXCLUDED.response_body,
                    expires_at = EXCLUDED.expires_at
                """)
                .param("userId", userId)
                .param("key", key)
                .param("hash", requestHash)
                .param("status", responseStatus)
                .param("body", toJson(responseBody))
                .param("expiresAt", Timestamp.from(now.plus(RETENTION)))
                .param("createdAt", Timestamp.from(now))
                .update();
    }

    public <T> T deserialize(String json, Class<T> type) {
        try {
            return objectMapper.readValue(json, type);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to deserialize cached idempotency response", ex);
        }
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to serialize idempotency response", ex);
        }
    }
}
