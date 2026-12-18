package kg.tulpar.identity.application;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.common.domain.enums.AccountStatus;
import kg.tulpar.common.domain.enums.Platform;
import kg.tulpar.common.domain.enums.UserRole;
import kg.tulpar.identity.domain.AuthTokenRevocationPort;
import kg.tulpar.identity.domain.UserOrganizationLookupPort;
import kg.tulpar.identity.domain.UserQueryPort;
import kg.tulpar.identity.infrastructure.persistence.DevicePushTokenEntity;
import kg.tulpar.identity.infrastructure.persistence.DevicePushTokenJpaRepository;
import kg.tulpar.identity.infrastructure.persistence.RefreshTokenEntity;
import kg.tulpar.identity.infrastructure.persistence.UserEntity;
import kg.tulpar.identity.infrastructure.persistence.UserJpaRepository;
import kg.tulpar.identity.infrastructure.security.JwtTokenService;
import kg.tulpar.identity.infrastructure.security.SubjectStatusValidator;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Service
public class UserAccountService implements UserQueryPort, AuthTokenRevocationPort, SubjectStatusValidator {

    private final UserJpaRepository userRepo;
    private final DevicePushTokenJpaRepository pushTokenRepo;
    private final RefreshTokenService refreshTokenService;
    private final UserOrganizationLookupPort orgLookupPort;
    private final TimeProvider timeProvider;

    private final Cache<UUID, AccountStatus> activeStatusCache = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofSeconds(30))
            .maximumSize(20_000)
            .build();

    public UserAccountService(
            UserJpaRepository userRepo,
            DevicePushTokenJpaRepository pushTokenRepo,
            RefreshTokenService refreshTokenService,
            UserOrganizationLookupPort orgLookupPort,
            TimeProvider timeProvider
    ) {
        this.userRepo = userRepo;
        this.pushTokenRepo = pushTokenRepo;
        this.refreshTokenService = refreshTokenService;
        this.orgLookupPort = orgLookupPort;
        this.timeProvider = timeProvider;
    }

    @Override
    public boolean supports(String audience) {
        return JwtTokenService.AUDIENCE_CLIENT.equals(audience);
    }

    @Override
    public void validateActive(UUID subjectId, UserRole role) {
        AccountStatus status = activeStatusCache.get(subjectId, id ->
                userRepo.findById(id)
                        .map(UserEntity::getStatus)
                        .orElseThrow(() -> new TulparException(ErrorCode.UNAUTHORIZED, "User account not found."))
        );
        if (status != AccountStatus.ACTIVE) {
            throw new TulparException(ErrorCode.ACCOUNT_BLOCKED, "User account is suspended or blocked.");
        }
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<UserSnapshot> findById(UUID userId) {
        return userRepo.findById(userId).map(this::toSnapshot);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<UserSnapshot> findByPhone(String e164Phone) {
        return userRepo.findByPhone(e164Phone).map(this::toSnapshot);
    }

    @Override
    @Transactional
    public void updateStatus(UUID userId, AccountStatus status) {
        UserEntity user = userRepo.findById(userId)
                .orElseThrow(() -> new TulparException(ErrorCode.RESOURCE_NOT_FOUND, "User not found."));
        user.setStatus(status, timeProvider.now());
        userRepo.save(user);
        activeStatusCache.invalidate(userId);
        if (status != AccountStatus.ACTIVE) {
            refreshTokenService.revokeAll(RefreshTokenEntity.SubjectType.USER, userId);
        }
    }

    @Override
    @Transactional
    public void addRating(UUID userId, int score) {
        UserEntity user = userRepo.findById(userId)
                .orElseThrow(() -> new TulparException(ErrorCode.RESOURCE_NOT_FOUND, "User not found."));
        user.addRating(score, timeProvider.now());
        userRepo.save(user);
    }

    @Override
    @Transactional
    public void revokeAllForUser(UUID userId) {
        activeStatusCache.invalidate(userId);
        refreshTokenService.revokeAll(RefreshTokenEntity.SubjectType.USER, userId);
    }

    @Transactional(readOnly = true)
    public UserView getUserView(UUID userId) {
        UserEntity user = userRepo.findById(userId)
                .orElseThrow(() -> new TulparException(ErrorCode.RESOURCE_NOT_FOUND, "User not found."));
        return toUserView(user);
    }

    @Transactional
    public UserView updateProfile(UUID userId, String firstName, String lastName, String preferredLocale) {
        UserEntity user = userRepo.findById(userId)
                .orElseThrow(() -> new TulparException(ErrorCode.RESOURCE_NOT_FOUND, "User not found."));
        if (preferredLocale != null && !preferredLocale.equals("en") && !preferredLocale.equals("ky")) {
            throw new TulparException(ErrorCode.VALIDATION_ERROR, "preferredLocale must be 'en' or 'ky'.");
        }
        user.updateProfile(firstName, lastName, preferredLocale, timeProvider.now());
        userRepo.save(user);
        return toUserView(user);
    }

    @Transactional
    public void registerPushToken(
            UUID userId,
            String deviceId,
            Platform platform,
            String pushToken,
            String appVersion
    ) {
        Instant now = timeProvider.now();
        DevicePushTokenEntity entity = pushTokenRepo.findByUserIdAndDeviceId(userId, deviceId)
                .map(existing -> {
                    existing.updateToken(platform, pushToken, appVersion, now);
                    return existing;
                })
                .orElseGet(() -> new DevicePushTokenEntity(userId, deviceId, platform, pushToken, appVersion, now));
        pushTokenRepo.save(entity);
    }

    @Transactional
    public void unregisterPushToken(UUID userId, String deviceId) {
        if (deviceId != null && !deviceId.isBlank()) {
            pushTokenRepo.deleteByUserIdAndDeviceId(userId, deviceId);
        }
    }

    public UserView toUserView(UserEntity user) {
        var org = orgLookupPort.findOrganizationForUser(user.getId()).orElse(null);
        return new UserView(
                user.getId(),
                user.getPhone(),
                user.getRole(),
                user.getFirstName(),
                user.getLastName(),
                user.getGender(),
                user.getGender() == kg.tulpar.common.domain.enums.Gender.FEMALE,
                user.getStatus(),
                user.ratingAverage(),
                user.getRatingCount(),
                org
        );
    }

    private UserSnapshot toSnapshot(UserEntity user) {
        return new UserSnapshot(
                user.getId(),
                user.getPhone(),
                user.getRole(),
                user.getFirstName(),
                user.getLastName(),
                user.getGender(),
                user.getStatus(),
                user.getPreferredLocale(),
                user.ratingAverage(),
                user.getRatingCount()
        );
    }

    public record UserView(
            UUID id,
            String phone,
            UserRole role,
            String firstName,
            String lastName,
            kg.tulpar.common.domain.enums.Gender gender,
            boolean womenOptionEligible,
            AccountStatus status,
            double ratingAverage,
            int ratingCount,
            UserOrganizationLookupPort.OrganizationSummary organization
    ) {
    }
}
