package kg.tulpar.identity.infrastructure.persistence;

import kg.tulpar.common.domain.enums.Platform;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface DevicePushTokenJpaRepository extends JpaRepository<DevicePushTokenEntity, UUID> {

    Optional<DevicePushTokenEntity> findByUserIdAndDeviceId(UUID userId, String deviceId);

    void deleteByUserIdAndDeviceId(UUID userId, String deviceId);

    @Modifying
    @Query(value = """
            INSERT INTO device_push_tokens (id, user_id, device_id, platform, push_token, app_version, updated_at)
            VALUES (:id, :userId, :deviceId, :platform, :pushToken, :appVersion, :updatedAt)
            ON CONFLICT (user_id, device_id) DO UPDATE SET
                platform = EXCLUDED.platform,
                push_token = EXCLUDED.push_token,
                app_version = EXCLUDED.app_version,
                updated_at = EXCLUDED.updated_at
            """, nativeQuery = true)
    int upsertPushToken(
            UUID id,
            UUID userId,
            String deviceId,
            String platform,
            String pushToken,
            String appVersion,
            Instant updatedAt
    );
}
