package kg.tulpar.identity.application;

import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.FieldValidationError;
import kg.tulpar.common.domain.PhoneNumber;
import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.common.domain.enums.AccountStatus;
import kg.tulpar.common.domain.enums.Gender;
import kg.tulpar.common.domain.enums.UserRole;
import kg.tulpar.identity.domain.OtpHasher;
import kg.tulpar.identity.domain.PhoneValidationService;
import kg.tulpar.identity.infrastructure.persistence.OtpChallengeEntity;
import kg.tulpar.identity.infrastructure.persistence.OtpChallengeJpaRepository;
import kg.tulpar.identity.infrastructure.persistence.RefreshTokenEntity;
import kg.tulpar.identity.infrastructure.persistence.UserEntity;
import kg.tulpar.identity.infrastructure.persistence.UserJpaRepository;
import kg.tulpar.identity.infrastructure.security.JwtTokenService;
import kg.tulpar.identity.infrastructure.security.RateLimiterService;
import kg.tulpar.notification.domain.SmsGateway;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
public class AuthService {

    public static final int OTP_EXPIRES_SECONDS = 300;
    public static final int OTP_RESEND_COOLDOWN_SECONDS = 60;

    public record OtpRequestResult(
            String normalizedPhone,
            int expiresInSeconds,
            int resendCooldownSeconds,
            boolean isExistingUser
    ) {
    }

    public record AuthSessionResult(
            RefreshTokenService.TokenPair tokens,
            UserAccountService.UserView user
    ) {
    }

    private final PhoneValidationService phoneValidator;
    private final RateLimiterService rateLimiter;
    private final OtpHasher otpHasher;
    private final SmsGateway smsGateway;
    private final OtpChallengeJpaRepository otpRepo;
    private final OtpAttemptTxHelper otpAttemptTxHelper;
    private final UserJpaRepository userRepo;
    private final RefreshTokenService refreshTokenService;
    private final UserAccountService userAccountService;
    private final TimeProvider timeProvider;

    public AuthService(
            PhoneValidationService phoneValidator,
            RateLimiterService rateLimiter,
            OtpHasher otpHasher,
            SmsGateway smsGateway,
            OtpChallengeJpaRepository otpRepo,
            OtpAttemptTxHelper otpAttemptTxHelper,
            UserJpaRepository userRepo,
            RefreshTokenService refreshTokenService,
            UserAccountService userAccountService,
            TimeProvider timeProvider
    ) {
        this.phoneValidator = phoneValidator;
        this.rateLimiter = rateLimiter;
        this.otpHasher = otpHasher;
        this.smsGateway = smsGateway;
        this.otpRepo = otpRepo;
        this.otpAttemptTxHelper = otpAttemptTxHelper;
        this.userRepo = userRepo;
        this.refreshTokenService = refreshTokenService;
        this.userAccountService = userAccountService;
        this.timeProvider = timeProvider;
    }

    @Transactional
    public OtpRequestResult requestOtp(String rawPhone, UserRole intendedRole, String clientIp) {
        if (intendedRole != null && !intendedRole.isConsumerOrDriver()) {
            throw new TulparException(
                    ErrorCode.VALIDATION_ERROR,
                    "intendedRole must be COMMUTER or DRIVER.",
                    List.of(new FieldValidationError("intendedRole", "INVALID_ROLE", "Must be COMMUTER or DRIVER"))
            );
        }
        PhoneNumber normalized = phoneValidator.normalizeAndValidate(rawPhone);
        Optional<UserEntity> existingOpt = userRepo.findByPhone(normalized.e164());
        if (existingOpt.isPresent() && existingOpt.get().getStatus() != AccountStatus.ACTIVE) {
            throw new TulparException(ErrorCode.ACCOUNT_BLOCKED, "User account is suspended or blocked.");
        }

        rateLimiter.checkOtpRequestLimits(normalized.e164(), clientIp);

        Instant now = timeProvider.now();
        String code = otpHasher.generateSixDigitCode();
        String hash = otpHasher.hash(normalized.e164(), code);
        otpRepo.save(new OtpChallengeEntity(normalized.e164(), hash, now.plusSeconds(OTP_EXPIRES_SECONDS), now));
        smsGateway.sendOtp(normalized, code);

        return new OtpRequestResult(
                normalized.e164(),
                OTP_EXPIRES_SECONDS,
                OTP_RESEND_COOLDOWN_SECONDS,
                existingOpt.isPresent()
        );
    }

    @Transactional
    public AuthSessionResult verifyOtp(
            String rawPhone,
            String otpCode,
            UserRole requestedRole,
            String firstName,
            String lastName,
            Gender gender
    ) {
        PhoneNumber normalized = phoneValidator.normalizeAndValidate(rawPhone);
        Instant now = timeProvider.now();

        OtpChallengeEntity challenge = otpRepo
                .findTopByPhoneAndConsumedAtIsNullOrderByCreatedAtDesc(normalized.e164())
                .orElseThrow(() -> new TulparException(ErrorCode.OTP_INVALID, "No active OTP challenge found."));

        if (challenge.isExpired(now)) {
            throw new TulparException(ErrorCode.OTP_EXPIRED, "OTP code has expired.");
        }
        if (challenge.isExhausted()) {
            throw new TulparException(ErrorCode.OTP_INVALID, "OTP attempt limit exceeded.");
        }
        if (!otpHasher.matches(normalized.e164(), otpCode, challenge.getCodeHash())) {
            otpAttemptTxHelper.recordFailedAttempt(challenge.getId());
            throw new TulparException(ErrorCode.OTP_INVALID, "Invalid 6-digit OTP code.");
        }

        challenge.markConsumed(now);
        otpRepo.save(challenge);

        UserEntity user = userRepo.findByPhone(normalized.e164())
                .map(existing -> {
                    if (existing.getStatus() != AccountStatus.ACTIVE) {
                        throw new TulparException(ErrorCode.ACCOUNT_BLOCKED, "User account is suspended or blocked.");
                    }
                    return existing;
                })
                .orElseGet(() -> createNewUser(normalized.e164(), requestedRole, firstName, lastName, gender, now));

        RefreshTokenService.TokenPair tokens = refreshTokenService.issueNewFamily(
                user.getId(),
                user.getRole(),
                RefreshTokenEntity.SubjectType.USER,
                JwtTokenService.AUDIENCE_CLIENT
        );
        return new AuthSessionResult(tokens, userAccountService.toUserView(user));
    }

    @Transactional
    public RefreshTokenService.TokenPair refreshClientToken(String rawRefreshToken) {
        return refreshTokenService.rotate(
                rawRefreshToken,
                RefreshTokenEntity.SubjectType.USER,
                JwtTokenService.AUDIENCE_CLIENT,
                userId -> {
                    UserEntity user = userRepo.findById(userId)
                            .orElseThrow(() -> new TulparException(ErrorCode.REFRESH_TOKEN_INVALID, "User not found."));
                    if (user.getStatus() != AccountStatus.ACTIVE) {
                        throw new TulparException(ErrorCode.ACCOUNT_BLOCKED, "User account is suspended or blocked.");
                    }
                    return user.getRole();
                }
        ).tokens();
    }

    @Transactional
    public void logoutClient(UUID userId, String rawRefreshToken, String deviceId) {
        refreshTokenService.revokeSingle(rawRefreshToken, userId, RefreshTokenEntity.SubjectType.USER);
        userAccountService.unregisterPushToken(userId, deviceId);
    }

    private UserEntity createNewUser(
            String phoneE164,
            UserRole requestedRole,
            String firstName,
            String lastName,
            Gender gender,
            Instant now
    ) {
        List<FieldValidationError> errors = new ArrayList<>();
        if (requestedRole == null || !requestedRole.isConsumerOrDriver()) {
            errors.add(new FieldValidationError("role", "VALIDATION_ERROR", "role must be COMMUTER or DRIVER"));
        }
        if (firstName == null || firstName.isBlank()) {
            errors.add(new FieldValidationError("firstName", "VALIDATION_ERROR", "firstName is required for signup"));
        }
        if (lastName == null || lastName.isBlank()) {
            errors.add(new FieldValidationError("lastName", "VALIDATION_ERROR", "lastName is required for signup"));
        }
        if (!errors.isEmpty()) {
            throw new TulparException(ErrorCode.VALIDATION_ERROR, "New account registration requires role, firstName, and lastName.", errors);
        }
        UserEntity created = new UserEntity(
                phoneE164,
                requestedRole,
                firstName.trim(),
                lastName.trim(),
                gender != null ? gender : Gender.UNSPECIFIED,
                now
        );
        return userRepo.save(created);
    }
}
