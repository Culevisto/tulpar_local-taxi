package kg.tulpar.admin.infrastructure.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface StaffUserJpaRepository extends JpaRepository<StaffUserEntity, UUID> {
    Optional<StaffUserEntity> findByEmailIgnoreCase(String email);
}
