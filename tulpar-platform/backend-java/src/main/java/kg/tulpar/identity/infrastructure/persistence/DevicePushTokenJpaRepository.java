package kg.tulpar.identity.infrastructure.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface DevicePushTokenJpaRepository extends JpaRepository<DevicePushTokenEntity, UUID> {

    Optional<DevicePushTokenEntity> findByUserIdAndDeviceId(UUID userId, String deviceId);

    void deleteByUserIdAndDeviceId(UUID userId, String deviceId);
}
