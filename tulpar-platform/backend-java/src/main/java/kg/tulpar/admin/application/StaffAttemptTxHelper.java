package kg.tulpar.admin.application;

import kg.tulpar.admin.infrastructure.persistence.StaffUserEntity;
import kg.tulpar.admin.infrastructure.persistence.StaffUserJpaRepository;
import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.common.domain.enums.AccountStatus;
import kg.tulpar.common.domain.enums.UserRole;
import kg.tulpar.identity.infrastructure.security.JwtTokenService;
import kg.tulpar.identity.infrastructure.security.SubjectStatusValidator;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

@Component
public class StaffAttemptTxHelper implements SubjectStatusValidator {

    public enum AuthOutcome {
        AUTHENTICATED,
        NOT_FOUND,
        BLOCKED,
        LOCKED,
        INVALID_PASSWORD
    }

    public record StaffAuthDecision(
            AuthOutcome outcome,
            StaffAuthService.StaffView staff,
            long lockWaitSeconds
    ) {
    }

    private final StaffUserJpaRepository staffRepo;
    private final PasswordEncoder passwordEncoder;
    private final TimeProvider timeProvider;

    public StaffAttemptTxHelper(
            StaffUserJpaRepository staffRepo,
            PasswordEncoder passwordEncoder,
            TimeProvider timeProvider
    ) {
        this.staffRepo = staffRepo;
        this.passwordEncoder = passwordEncoder;
        this.timeProvider = timeProvider;
    }

    /**
     * Locks and verifies staff credentials inside one transaction so failed attempt counts commit cleanly
     * without nested REQUIRES_NEW transactions.
     */
    @Transactional
    public StaffAuthDecision verifyAndRecordAttempt(String email, String rawPassword) {
        Instant now = timeProvider.now();
        var opt = staffRepo.findByEmailIgnoreCaseForUpdate(email.trim());
        if (opt.isEmpty()) {
            return new StaffAuthDecision(AuthOutcome.NOT_FOUND, null, 0L);
        }
        StaffUserEntity staff = opt.get();
        if (staff.getStatus() != AccountStatus.ACTIVE) {
            return new StaffAuthDecision(AuthOutcome.BLOCKED, null, 0L);
        }
        if (staff.isLocked(now)) {
            long waitSec = Math.max(1L, staff.getLockedUntil().getEpochSecond() - now.getEpochSecond());
            return new StaffAuthDecision(AuthOutcome.LOCKED, null, waitSec);
        }
        if (!passwordEncoder.matches(rawPassword, staff.getPasswordHash())) {
            staff.recordFailedLogin(now);
            staffRepo.save(staff);
            return new StaffAuthDecision(AuthOutcome.INVALID_PASSWORD, null, 0L);
        }
        staff.resetFailedLogins(now);
        staffRepo.save(staff);
        return new StaffAuthDecision(
                AuthOutcome.AUTHENTICATED,
                new StaffAuthService.StaffView(
                        staff.getId(), staff.getEmail(), staff.getFullName(),
                        staff.getRole(), staff.isMustChangePassword()
                ),
                0L
        );
    }

    @Transactional
    public void changePassword(UUID staffId, String currentPassword, String newPassword) {
        StaffUserEntity staff = staffRepo.findById(staffId)
                .orElseThrow(() -> new TulparException(ErrorCode.UNAUTHORIZED, "Staff account not found."));
        if (staff.getStatus() != AccountStatus.ACTIVE) {
            throw new TulparException(ErrorCode.ACCOUNT_BLOCKED, "Staff account is suspended.");
        }
        if (!passwordEncoder.matches(currentPassword, staff.getPasswordHash())) {
            throw new TulparException(
                    ErrorCode.INVALID_CREDENTIALS,
                    "Current password is incorrect.",
                    java.util.List.of(new kg.tulpar.common.domain.FieldValidationError(
                            "currentPassword", "INVALID_CREDENTIALS", "Current password is incorrect"))
            );
        }
        if (currentPassword.equals(newPassword)) {
            throw new TulparException(
                    ErrorCode.VALIDATION_ERROR,
                    "New password must differ from the current password.",
                    java.util.List.of(new kg.tulpar.common.domain.FieldValidationError(
                            "newPassword", "SAME_PASSWORD", "New password must differ from current password"))
            );
        }
        staff.changePassword(passwordEncoder.encode(newPassword), timeProvider.now());
        staffRepo.save(staff);
    }

    @Transactional(readOnly = true)
    public UserRole loadActiveRoleForRefresh(UUID staffId) {
        StaffUserEntity staff = staffRepo.findById(staffId)
                .orElseThrow(() -> new TulparException(ErrorCode.REFRESH_TOKEN_INVALID, "Staff user not found."));
        if (staff.getStatus() != AccountStatus.ACTIVE) {
            throw new TulparException(ErrorCode.ACCOUNT_BLOCKED, "Staff account is suspended.");
        }
        return staff.getRole();
    }

    @Override
    public boolean supports(String audience) {
        return JwtTokenService.AUDIENCE_CRM.equals(audience);
    }

    @Override
    public void validateActive(UUID subjectId, UserRole role) {
        StaffUserEntity staff = staffRepo.findById(subjectId)
                .orElseThrow(() -> new TulparException(ErrorCode.UNAUTHORIZED, "Staff account not found."));
        if (staff.getStatus() != AccountStatus.ACTIVE) {
            throw new TulparException(ErrorCode.ACCOUNT_BLOCKED, "Staff account is suspended.");
        }
    }
}
