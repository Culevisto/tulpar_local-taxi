package kg.tulpar.admin.application;

import kg.tulpar.admin.domain.AuditedAction;
import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.common.domain.enums.UserRole;
import kg.tulpar.identity.application.RefreshTokenService;
import kg.tulpar.identity.infrastructure.persistence.RefreshTokenEntity;
import kg.tulpar.identity.infrastructure.security.JwtTokenService;
import kg.tulpar.identity.infrastructure.security.RateLimiterService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class StaffAuthService {

    public record StaffView(UUID id, String email, String fullName, UserRole role, boolean mustChangePassword) {
        public StaffView(UUID id, String email, String fullName, UserRole role) {
            this(id, email, fullName, role, false);
        }
    }

    public record StaffLoginResult(RefreshTokenService.TokenPair tokens, StaffView staff) {
    }

    private final StaffAttemptTxHelper staffAttemptHelper;
    private final RateLimiterService rateLimiter;
    private final RefreshTokenService refreshTokenService;

    public StaffAuthService(
            StaffAttemptTxHelper staffAttemptHelper,
            RateLimiterService rateLimiter,
            RefreshTokenService refreshTokenService
    ) {
        this.staffAttemptHelper = staffAttemptHelper;
        this.rateLimiter = rateLimiter;
        this.refreshTokenService = refreshTokenService;
    }

    public StaffLoginResult login(String email, String password, String clientIp) {
        rateLimiter.checkStaffLoginAttempt(email, clientIp);
        StaffAttemptTxHelper.StaffAuthDecision decision =
                staffAttemptHelper.verifyAndRecordAttempt(email, password);
        switch (decision.outcome()) {
            case NOT_FOUND, INVALID_PASSWORD -> throw new TulparException(
                    ErrorCode.INVALID_CREDENTIALS, "Invalid staff credentials.");
            case BLOCKED -> throw new TulparException(
                    ErrorCode.ACCOUNT_BLOCKED, "Staff account is suspended.");
            case LOCKED -> throw new TulparException(
                    ErrorCode.RATE_LIMIT_EXCEEDED, "Staff account temporarily locked.", decision.lockWaitSeconds());
            case AUTHENTICATED -> {
                rateLimiter.resetStaffLoginLimit(email, clientIp);
                StaffView staff = decision.staff();
                RefreshTokenService.TokenPair tokens = refreshTokenService.issueNewFamily(
                        staff.id(),
                        staff.role(),
                        RefreshTokenEntity.SubjectType.STAFF,
                        JwtTokenService.AUDIENCE_CRM
                );
                return new StaffLoginResult(tokens, staff);
            }
        }
        throw new IllegalStateException("Unexpected staff login outcome");
    }

    public RefreshTokenService.TokenPair refresh(String rawRefreshToken) {
        return refreshTokenService.rotate(
                rawRefreshToken,
                RefreshTokenEntity.SubjectType.STAFF,
                JwtTokenService.AUDIENCE_CRM,
                staffAttemptHelper::loadActiveRoleForRefresh
        ).tokens();
    }

    @Transactional
    @AuditedAction(action = "STAFF_LOGOUT", targetType = "STAFF")
    public void logout(UUID staffId, String rawRefreshToken) {
        refreshTokenService.revokeSingle(rawRefreshToken, staffId, RefreshTokenEntity.SubjectType.STAFF);
    }

    @Transactional
    @AuditedAction(action = "CHANGE_STAFF_PASSWORD", targetType = "STAFF")
    public void changePassword(UUID staffId, String currentPassword, String newPassword) {
        staffAttemptHelper.changePassword(staffId, currentPassword, newPassword);
        refreshTokenService.revokeAll(RefreshTokenEntity.SubjectType.STAFF, staffId);
    }
}
