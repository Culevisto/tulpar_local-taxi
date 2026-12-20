package kg.tulpar.admin.infrastructure.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Optional;
import java.util.UUID;

public interface StaffUserJpaRepository extends JpaRepository<StaffUserEntity, UUID> {
    Optional<StaffUserEntity> findByEmailIgnoreCase(String email);

    @Query(value = "SELECT * FROM staff_users WHERE LOWER(email) = LOWER(:email) LIMIT 1 FOR UPDATE", nativeQuery = true)
    Optional<StaffUserEntity> findByEmailIgnoreCaseForUpdate(String email);
}
