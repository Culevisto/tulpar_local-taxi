package kg.tulpar.identity.application;

import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.FieldValidationError;
import kg.tulpar.common.domain.PhoneNumber;
import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.common.domain.enums.Gender;
import kg.tulpar.common.domain.enums.UserRole;
import kg.tulpar.identity.domain.OtpHasher;
import kg.tulpar.identity.domain.PhoneValidationService;
import kg.tulpar.identity.infrastructure.persistence.RefreshTokenEntity;
import kg.tulpar.identity.infrastructure.security.JwtTokenService;
import kg.tulpar.identity.infrastructure.security.RateLimiterService;
import kg.tulpar.notification.domain.SmsGateway;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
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
    private final OtpAttemptTxHelper otpChallengeTx;
    private final UserSessionTxService userSessionTx;
    private final RefreshTokenService refreshTokenService;
    private final UserAccountService userAccountService;
    private final TimeProvider timeProvider;

    public AuthService(
            PhoneValidationService phoneValidator,
            RateLimiterService rateLimiter,
            OtpHasher otpHasher,
            SmsGateway smsGateway,
            OtpAttemptTxHelper otpChallengeTx,
            UserSessionTxService userSessionTx,
            RefreshTokenService refreshTokenService,
            UserAccountService userAccountService,
            TimeProvider timeProvider
    ) {
        this.phoneValidator = phoneValidator;
        this.rateLimiter = rateLimiter;
        this.otpHasher = otpHasher;
        this.smsGateway = smsGateway;
        this.otpChallengeTx = otpChallengeTx;
        this.userSessionTx = userSessionTx;
        this.refreshTokenService = refreshTokenService;
        this.userAccountService = userAccountService;
        this.timeProvider = timeProvider;
    }

    public OtpRequestResult requestOtp(String rawPhone, UserRole intendedRole, String clientIp) {
        if (intendedRole != null && !intendedRole.isConsumerOrDriver()) {
            throw new TulparException(
                    ErrorCode.VALIDATION_ERROR,
                    "intendedRole must be COMMUTER or DRIVER.",
                    List.of(new FieldValidationError("intendedRole", "INVALID_ROLE", "Must be COMMUTER or DRIVER"))
            );
        }
        PhoneNumber normalized = phoneValidator.normalizeAndValidate(rawPhone);
        boolean isExistingUser = userSessionTx.checkActiveStatusAndExists(normalized.e164());

        rateLimiter.checkOtpRequestLimits(normalized.e164(), clientIp);

        Instant now = timeProvider.now();
        String code = otpHasher.generateSixDigitCode();
        String hash = otpHasher.hash(normalized.e164(), code);
        otpChallengeTx.saveChallenge(normalized.e164(), hash, now.plusSeconds(OTP_EXPIRES_SECONDS), now);

        // Execute SMS delivery outside DB transaction to avoid holding HikariCP connections across HTTP calls.
        smsGateway.sendOtp(normalized, code);

        return new OtpRequestResult(
                normalized.e164(),
                OTP_EXPIRES_SECONDS,
                OTP_RESEND_COOLDOWN_SECONDS,
                isExistingUser
        );
    }

    public AuthSessionResult verifyOtp(
            String rawPhone,
            String otpCode,
            UserRole requestedRole,
            String firstName,
            String lastName,
            Gender gender
    ) {
        PhoneNumber normalized = phoneValidator.normalizeAndValidate(rawPhone);
        OtpAttemptTxHelper.VerifyOutcome outcome = otpChallengeTx.verifyAndConsumeChallenge(normalized.e164(), otpCode);
        switch (outcome) {
            case NOT_FOUND -> throw new TulparException(ErrorCode.OTP_INVALID, "No active OTP challenge found.");
            case EXPIRED -> throw new TulparException(ErrorCode.OTP_EXPIRED, "OTP code has expired.");
            case EXHAUSTED -> throw new TulparException(ErrorCode.OTP_INVALID, "OTP attempt limit exceeded.");
            case INVALID_CODE -> throw new TulparException(ErrorCode.OTP_INVALID, "Invalid 6-digit OTP code.");
            case VERIFIED -> {
                return userSessionTx.completeSignIn(normalized.e164(), requestedRole, firstName, lastName, gender);
            }
        }
        throw new IllegalStateException("Unexpected OTP verification outcome");
    }

    public RefreshTokenService.TokenPair refreshClientToken(String rawRefreshToken) {
        return refreshTokenService.rotate(
                rawRefreshToken,
                RefreshTokenEntity.SubjectType.USER,
                JwtTokenService.AUDIENCE_CLIENT,
                userSessionTx::loadActiveRoleForRefresh
        ).tokens();
    }

    public void logoutClient(UUID userId, String rawRefreshToken, String deviceId) {
        refreshTokenService.revokeSingle(rawRefreshToken, userId, RefreshTokenEntity.SubjectType.USER);
        userAccountService.unregisterPushToken(userId, deviceId);
    }
}
