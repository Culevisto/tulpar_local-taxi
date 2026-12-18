package kg.tulpar.admin.application;

import kg.tulpar.admin.infrastructure.persistence.StaffUserEntity;
import kg.tulpar.admin.infrastructure.persistence.StaffUserJpaRepository;
import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.common.domain.enums.AccountStatus;
import kg.tulpar.common.domain.enums.UserRole;
import kg.tulpar.identity.application.RefreshTokenService;
import kg.tulpar.identity.infrastructure.persistence.RefreshTokenEntity;
import kg.tulpar.identity.infrastructure.security.JwtTokenService;
import kg.tulpar.identity.infrastructure.security.RateLimiterService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

@Service
public class StaffAuthService {

    public record StaffView(UUID id, String email, String fullName, UserRole role) {
    }

    public record StaffLoginResult(RefreshTokenService.TokenPair tokens, StaffView staff) {
    }

    private final StaffUserJpaRepository staffRepo;
    private final StaffAttemptTxHelper staffAttemptHelper;
    private final PasswordEncoder passwordEncoder;
    private final RateLimiterService rateLimiter;
    private final RefreshTokenService refreshTokenService;
    private final TimeProvider timeProvider;

    public StaffAuthService(
            StaffUserJpaRepository staffRepo,
            StaffAttemptTxHelper staffAttemptHelper,
            PasswordEncoder passwordEncoder,
            RateLimiterService rateLimiter,
            RefreshTokenService refreshTokenService,
            TimeProvider timeProvider
    ) {
        this.staffRepo = staffRepo;
        this.staffAttemptHelper = staffAttemptHelper;
        this.passwordEncoder = passwordEncoder;
        this.rateLimiter = rateLimiter;
        this.refreshTokenService = refreshTokenService;
        this.timeProvider = timeProvider;
    }

    @Transactional
    public StaffLoginResult login(String email, String password, String clientIp) {
        rateLimiter.checkStaffLoginAttempt(email, clientIp);
        Instant now = timeProvider.now();

        StaffUserEntity staff = staffRepo.findByEmailIgnoreCase(email.trim())
                .orElseThrow(() -> new TulparException(ErrorCode.INVALID_CREDENTIALS, "Invalid staff credentials."));

        if (staff.getStatus() != AccountStatus.ACTIVE) {
            throw new TulparException(ErrorCode.ACCOUNT_BLOCKED, "Staff account is suspended.");
        }
        if (staff.isLocked(now)) {
            long waitSec = Math.max(1L, staff.getLockedUntil().getEpochSecond() - now.getEpochSecond());
            throw new TulparException(ErrorCode.RATE_LIMIT_EXCEEDED, "Staff account temporarily locked.", waitSec);
        }
        if (!passwordEncoder.matches(password, staff.getPasswordHash())) {
            staffAttemptHelper.recordFailedLogin(staff.getId());
            throw new TulparException(ErrorCode.INVALID_CREDENTIALS, "Invalid staff credentials.");
        }

        staff.resetFailedLogins(now);
        staffRepo.save(staff);
        rateLimiter.resetStaffLoginLimit(email, clientIp);

        RefreshTokenService.TokenPair tokens = refreshTokenService.issueNewFamily(
                staff.getId(),
                staff.getRole(),
                RefreshTokenEntity.SubjectType.STAFF,
                JwtTokenService.AUDIENCE_CRM
        );
        return new StaffLoginResult(
                tokens,
                new StaffView(staff.getId(), staff.getEmail(), staff.getFullName(), staff.getRole())
        );
    }

    @Transactional
    public RefreshTokenService.TokenPair refresh(String rawRefreshToken) {
        return refreshTokenService.rotate(
                rawRefreshToken,
                RefreshTokenEntity.SubjectType.STAFF,
                JwtTokenService.AUDIENCE_CRM,
                staffId -> {
                    StaffUserEntity staff = staffRepo.findById(staffId)
                            .orElseThrow(() -> new TulparException(ErrorCode.REFRESH_TOKEN_INVALID, "Staff user not found."));
                    if (staff.getStatus() != AccountStatus.ACTIVE) {
                        throw new TulparException(ErrorCode.ACCOUNT_BLOCKED, "Staff account is suspended.");
                    }
                    return staff.getRole();
                }
        ).tokens();
    }

    @Transactional
    public void logout(UUID staffId, String rawRefreshToken) {
        refreshTokenService.revokeSingle(rawRefreshToken, staffId, RefreshTokenEntity.SubjectType.STAFF);
    }
}
