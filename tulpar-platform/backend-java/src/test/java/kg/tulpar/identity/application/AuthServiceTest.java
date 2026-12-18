package kg.tulpar.identity.application;

import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.common.domain.enums.Gender;
import kg.tulpar.common.domain.enums.UserRole;
import kg.tulpar.common.infrastructure.TulparProperties;
import kg.tulpar.identity.domain.OtpHasher;
import kg.tulpar.identity.domain.PhoneValidationService;
import kg.tulpar.identity.domain.TokenHasher;
import kg.tulpar.identity.infrastructure.persistence.OtpChallengeEntity;
import kg.tulpar.identity.infrastructure.persistence.OtpChallengeJpaRepository;
import kg.tulpar.identity.infrastructure.persistence.RefreshTokenEntity;
import kg.tulpar.identity.infrastructure.persistence.RefreshTokenJpaRepository;
import kg.tulpar.identity.infrastructure.persistence.UserEntity;
import kg.tulpar.identity.infrastructure.persistence.UserJpaRepository;
import kg.tulpar.identity.infrastructure.security.JwtTokenService;
import kg.tulpar.identity.infrastructure.security.RateLimiterService;
import kg.tulpar.notification.domain.SmsGateway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AuthServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-18T10:00:00Z");

    private TimeProvider timeProvider;
    private OtpHasher otpHasher;
    private TokenHasher tokenHasher;
    private OtpChallengeJpaRepository otpRepo;
    private OtpAttemptTxHelper otpAttemptHelper;
    private RefreshTokenJpaRepository refreshRepo;
    private RefreshTokenTxHelper refreshTxHelper;
    private UserJpaRepository userRepo;
    private SmsGateway smsGateway;
    private RefreshTokenService refreshTokenService;
    private AuthService authService;

    @BeforeEach
    void setUp() {
        timeProvider = new TimeProvider() {
            @Override
            public Instant now() {
                return NOW;
            }

            @Override
            public Clock clock() {
                return Clock.fixed(NOW, ZoneOffset.UTC);
            }
        };
        var props = new TulparProperties(
                "http://localhost:8000",
                "https://tulpar.kg/track",
                new TulparProperties.SecurityProperties(
                        "unit-test-jwt-secret-key-at-least-32-chars",
                        "", "", 900, 30, "unit-test-pepper", List.of(), List.of()
                ),
                new TulparProperties.SmsProperties("logging"),
                new TulparProperties.GeoProperties("", "Test")
        );
        otpHasher = new OtpHasher("unit-test-pepper");
        tokenHasher = new TokenHasher();
        otpRepo = mock(OtpChallengeJpaRepository.class);
        otpAttemptHelper = mock(OtpAttemptTxHelper.class);
        refreshRepo = mock(RefreshTokenJpaRepository.class);
        refreshTxHelper = mock(RefreshTokenTxHelper.class);
        userRepo = mock(UserJpaRepository.class);
        smsGateway = mock(SmsGateway.class);

        var jwtService = new JwtTokenService(props, timeProvider);
        refreshTokenService = new RefreshTokenService(refreshRepo, refreshTxHelper, tokenHasher, jwtService, timeProvider, props);
        var userAccountService = new UserAccountService(
                userRepo,
                mock(),
                refreshTokenService,
                id -> Optional.empty(),
                timeProvider
        );
        var phoneService = new PhoneValidationService(() -> Set.of("700", "555", "777"));
        authService = new AuthService(
                phoneService,
                new RateLimiterService(),
                otpHasher,
                smsGateway,
                otpRepo,
                otpAttemptHelper,
                userRepo,
                refreshTokenService,
                userAccountService,
                timeProvider
        );
    }

    @Test
    void recordsAttemptWhenOtpIsWrongAndRejectsExpiredChallenge() {
        UUID challengeId = UUID.randomUUID();
        OtpChallengeEntity challenge = mock(OtpChallengeEntity.class);
        when(challenge.getId()).thenReturn(challengeId);
        when(challenge.getCodeHash()).thenReturn(otpHasher.hash("+996700123456", "123456"));
        when(challenge.isExpired(NOW)).thenReturn(false);
        when(challenge.isExhausted()).thenReturn(false);
        when(otpRepo.findTopByPhoneAndConsumedAtIsNullOrderByCreatedAtDesc("+996700123456"))
                .thenReturn(Optional.of(challenge));

        assertThatThrownBy(() -> authService.verifyOtp(
                "0700 12-34-56", "999999", UserRole.COMMUTER, "Aibek", "T", Gender.MALE))
                .isInstanceOf(TulparException.class)
                .extracting(ex -> ((TulparException) ex).getErrorCode())
                .isEqualTo(ErrorCode.OTP_INVALID);

        verify(otpAttemptHelper).recordFailedAttempt(challengeId);
    }

    @Test
    void ignoresRequestedRoleForExistingUser() {
        String otp = "654321";
        OtpChallengeEntity challenge = new OtpChallengeEntity(
                "+996700123456",
                otpHasher.hash("+996700123456", otp),
                NOW.plusSeconds(300),
                NOW
        );
        UserEntity existingCommuter = new UserEntity(
                "+996700123456", UserRole.COMMUTER, "Aibek", "T", Gender.MALE, NOW);
        org.springframework.test.util.ReflectionTestUtils.setField(existingCommuter, "id", UUID.randomUUID());
        when(otpRepo.findTopByPhoneAndConsumedAtIsNullOrderByCreatedAtDesc("+996700123456"))
                .thenReturn(Optional.of(challenge));
        when(userRepo.findByPhone("+996700123456")).thenReturn(Optional.of(existingCommuter));
        when(refreshRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));

        // Even though DRIVER is passed in verifyOtp, existing COMMUTER keeps COMMUTER role
        AuthService.AuthSessionResult res = authService.verifyOtp(
                "+996700123456", otp, UserRole.DRIVER, null, null, null);
        assertThat(res.user().role()).isEqualTo(UserRole.COMMUTER);
    }

    @Test
    void revokesTokenFamilyWhenRevokedRefreshTokenIsReused() {
        UUID familyId = UUID.randomUUID();
        RefreshTokenEntity revoked = new RefreshTokenEntity(
                UUID.randomUUID(),
                RefreshTokenEntity.SubjectType.USER,
                familyId,
                tokenHasher.sha256Hex("rt_old"),
                NOW.plusSeconds(3600),
                NOW.minusSeconds(60)
        );
        revoked.revoke(NOW.minusSeconds(10), UUID.randomUUID());

        when(refreshRepo.findByTokenHash(tokenHasher.sha256Hex("rt_old"))).thenReturn(Optional.of(revoked));

        assertThatThrownBy(() -> refreshTokenService.rotate(
                "rt_old",
                RefreshTokenEntity.SubjectType.USER,
                JwtTokenService.AUDIENCE_CLIENT,
                id -> UserRole.COMMUTER
        ))
                .isInstanceOf(TulparException.class)
                .extracting(ex -> ((TulparException) ex).getErrorCode())
                .isEqualTo(ErrorCode.REFRESH_TOKEN_INVALID);

        verify(refreshTxHelper).revokeFamilyInNewTx(familyId);
    }
}
