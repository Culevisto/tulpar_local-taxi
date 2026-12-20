package kg.tulpar.identity.infrastructure.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface RefreshTokenJpaRepository extends JpaRepository<RefreshTokenEntity, UUID> {

    Optional<RefreshTokenEntity> findByTokenHash(String tokenHash);

    @Query(value = "SELECT * FROM refresh_tokens WHERE token_hash = :tokenHash FOR UPDATE", nativeQuery = true)
    Optional<RefreshTokenEntity> findByTokenHashForUpdate(String tokenHash);

    @Modifying
    @Query("""
            update RefreshTokenEntity r
            set r.revokedAt = :now
            where r.familyId = :familyId and r.revokedAt is null
            """)
    int revokeFamily(UUID familyId, Instant now);

    @Modifying
    @Query("""
            update RefreshTokenEntity r
            set r.revokedAt = :now
            where r.subjectType = :subjectType and r.subjectId = :subjectId and r.revokedAt is null
            """)
    int revokeAllForSubject(RefreshTokenEntity.SubjectType subjectType, UUID subjectId, Instant now);
}
