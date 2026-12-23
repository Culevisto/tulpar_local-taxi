package kg.tulpar.admin.application;

import kg.tulpar.common.domain.TimeProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

@Component
public class DataRetentionScheduler {

    private static final Logger log = LoggerFactory.getLogger(DataRetentionScheduler.class);
    private static final int TELEMETRY_RETENTION_DAYS = 90;
    private static final int OTP_RETENTION_HOURS = 24;
    private static final int REFRESH_TOKEN_PRUNE_DAYS = 37;
    private static final int BATCH_LIMIT = 5000;

    private final JdbcClient jdbcClient;
    private final TimeProvider timeProvider;

    public DataRetentionScheduler(JdbcClient jdbcClient, TimeProvider timeProvider) {
        this.jdbcClient = jdbcClient;
        this.timeProvider = timeProvider;
    }

    @Scheduled(cron = "0 15 3 * * *", zone = "Asia/Bishkek")
    @Transactional
    public void pruneExpiredOperationalData() {
        Instant now = timeProvider.now();

        int prunedTelemetry = jdbcClient.sql("""
                DELETE FROM trip_telemetry_points
                WHERE id IN (
                    SELECT id FROM trip_telemetry_points
                    WHERE recorded_at < :cutoff
                    LIMIT :batchLimit
                )
                """)
                .param("cutoff", Timestamp.from(now.minus(TELEMETRY_RETENTION_DAYS, ChronoUnit.DAYS)))
                .param("batchLimit", BATCH_LIMIT)
                .update();

        int prunedOtp = jdbcClient.sql("""
                DELETE FROM otp_challenges
                WHERE ctid IN (
                    SELECT ctid FROM otp_challenges
                    WHERE created_at < :cutoff
                    LIMIT :batchLimit
                )
                """)
                .param("cutoff", Timestamp.from(now.minus(OTP_RETENTION_HOURS, ChronoUnit.HOURS)))
                .param("batchLimit", BATCH_LIMIT)
                .update();

        int prunedIdempotency = jdbcClient.sql("""
                DELETE FROM idempotency_keys
                WHERE ctid IN (
                    SELECT ctid FROM idempotency_keys
                    WHERE expires_at < :now
                    LIMIT :batchLimit
                )
                """)
                .param("now", Timestamp.from(now))
                .param("batchLimit", BATCH_LIMIT)
                .update();

        int prunedTokens = jdbcClient.sql("""
                DELETE FROM refresh_tokens
                WHERE ctid IN (
                    SELECT ctid FROM refresh_tokens
                    WHERE expires_at < :cutoff
                    LIMIT :batchLimit
                )
                """)
                .param("cutoff", Timestamp.from(now.minus(REFRESH_TOKEN_PRUNE_DAYS, ChronoUnit.DAYS)))
                .param("batchLimit", BATCH_LIMIT)
                .update();

        if (prunedTelemetry + prunedOtp + prunedIdempotency + prunedTokens > 0) {
            log.info("Pruned retention batch: telemetry={}, otp={}, idempotency={}, refreshTokens={}",
                    prunedTelemetry, prunedOtp, prunedIdempotency, prunedTokens);
        }
    }
}
