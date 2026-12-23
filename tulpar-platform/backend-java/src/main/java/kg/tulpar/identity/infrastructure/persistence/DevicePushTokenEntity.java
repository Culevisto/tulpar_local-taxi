package kg.tulpar.identity.infrastructure.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import kg.tulpar.common.domain.enums.Platform;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "device_push_tokens")
public class DevicePushTokenEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "device_id", nullable = false, length = 128)
    private String deviceId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Platform platform;

    @Column(name = "push_token", nullable = false, columnDefinition = "text")
    private String pushToken;

    @Column(name = "app_version", length = 32)
    private String appVersion;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected DevicePushTokenEntity() {
    }

    public DevicePushTokenEntity(
            UUID userId,
            String deviceId,
            Platform platform,
            String pushToken,
            String appVersion,
            Instant updatedAt
    ) {
        this.userId = userId;
        this.deviceId = deviceId;
        this.platform = platform;
        this.pushToken = pushToken;
        this.appVersion = appVersion;
        this.updatedAt = updatedAt;
    }

    public void updateToken(Platform platform, String pushToken, String appVersion, Instant now) {
        this.platform = platform;
        this.pushToken = pushToken;
        this.appVersion = appVersion;
        this.updatedAt = now;
    }
}
