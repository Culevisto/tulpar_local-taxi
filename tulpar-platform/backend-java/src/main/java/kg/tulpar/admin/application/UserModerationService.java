package kg.tulpar.admin.application;

import kg.tulpar.admin.domain.AuditContext;
import kg.tulpar.admin.domain.AuditedAction;
import kg.tulpar.common.api.CursorPage;
import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.common.domain.enums.AccountStatus;
import kg.tulpar.common.domain.enums.UserRole;
import kg.tulpar.identity.domain.AdminUserQueryPort;
import kg.tulpar.identity.domain.AuthTokenRevocationPort;
import kg.tulpar.identity.domain.UserModerationPort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class UserModerationService {

    private final UserModerationPort userModerationPort;
    private final AuthTokenRevocationPort tokenRevocationPort;
    private final AdminUserQueryPort adminUserQueryPort;

    public UserModerationService(
            UserModerationPort userModerationPort,
            AuthTokenRevocationPort tokenRevocationPort,
            AdminUserQueryPort adminUserQueryPort
    ) {
        this.userModerationPort = userModerationPort;
        this.tokenRevocationPort = tokenRevocationPort;
        this.adminUserQueryPort = adminUserQueryPort;
    }

    @Transactional(readOnly = true)
    public CursorPage<AdminUserQueryPort.AdminUserSummary> listUsers(
            UserRole role,
            AccountStatus status,
            String search,
            String cursor,
            Integer limit
    ) {
        return adminUserQueryPort.listUsers(role, status, search, cursor, limit);
    }

    @Transactional
    @AuditedAction(action = "BLOCK_USER", targetType = "USER")
    public void blockUser(UUID userId, String reason) {
        if (reason == null || reason.isBlank()) {
            throw new TulparException(ErrorCode.VALIDATION_ERROR, "Blocking reason is mandatory.");
        }
        userModerationPort.updateStatus(userId, AccountStatus.BLOCKED);
        tokenRevocationPort.revokeAllForUser(userId);
        AuditContext.set(userId, reason.trim(), null);
    }

    @Transactional
    @AuditedAction(action = "UNBLOCK_USER", targetType = "USER")
    public void unblockUser(UUID userId, String reason) {
        if (reason == null || reason.isBlank()) {
            throw new TulparException(ErrorCode.VALIDATION_ERROR, "Unblock reason is mandatory.");
        }
        userModerationPort.updateStatus(userId, AccountStatus.ACTIVE);
        AuditContext.set(userId, reason.trim(), null);
    }
}
