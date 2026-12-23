package kg.tulpar.identity.infrastructure.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface OtpChallengeJpaRepository extends JpaRepository<OtpChallengeEntity, UUID> {

    Optional<OtpChallengeEntity> findTopByPhoneAndConsumedAtIsNullOrderByCreatedAtDesc(String phone);

    @Query(value = """
            SELECT * FROM otp_challenges
            WHERE phone = :phone AND consumed_at IS NULL
            ORDER BY created_at DESC
            LIMIT 1
            FOR UPDATE
            """, nativeQuery = true)
    Optional<OtpChallengeEntity> findLatestUnconsumedForUpdate(String phone);

    @Modifying
    @Query("delete from OtpChallengeEntity o where o.createdAt < :cutoff")
    int deleteOlderThan(Instant cutoff);
}
