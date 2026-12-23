package kg.tulpar.identity.infrastructure.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface UserJpaRepository extends JpaRepository<UserEntity, UUID> {
    Optional<UserEntity> findByPhone(String phone);

    @Modifying
    @Query("""
            update UserEntity u
            set u.ratingSum = u.ratingSum + :score,
                u.ratingCount = u.ratingCount + 1,
                u.updatedAt = :now
            where u.id = :userId
            """)
    int incrementRatingAtomically(UUID userId, int score, Instant now);
}
