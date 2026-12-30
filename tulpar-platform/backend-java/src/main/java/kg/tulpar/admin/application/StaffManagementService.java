package kg.tulpar.admin.application;

import kg.tulpar.admin.domain.AuditContext;
import kg.tulpar.admin.domain.AuditedAction;
import kg.tulpar.admin.infrastructure.persistence.StaffUserEntity;
import kg.tulpar.admin.infrastructure.persistence.StaffUserJpaRepository;
import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.FieldValidationError;
import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.common.domain.enums.AccountStatus;
import kg.tulpar.common.domain.enums.UserRole;
import kg.tulpar.identity.application.RefreshTokenService;
import kg.tulpar.identity.infrastructure.persistence.RefreshTokenEntity;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class StaffManagementService {

    public record StaffSummary(
            UUID id,
            String email,
            String fullName,
            UserRole role,
            AccountStatus status,
            Instant createdAt
    ) {
    }

    private final StaffUserJpaRepository staffRepo;
    private final RefreshTokenService refreshTokenService;
    private final PasswordEncoder passwordEncoder;
    private final TimeProvider timeProvider;

    public StaffManagementService(
            StaffUserJpaRepository staffRepo,
            RefreshTokenService refreshTokenService,
            PasswordEncoder passwordEncoder,
            TimeProvider timeProvider
    ) {
        this.staffRepo = staffRepo;
        this.refreshTokenService = refreshTokenService;
        this.passwordEncoder = passwordEncoder;
        this.timeProvider = timeProvider;
    }

    @Transactional(readOnly = true)
    public List<StaffSummary> listStaff() {
        return staffRepo.findAll().stream()
                .map(s -> new StaffSummary(s.getId(), s.getEmail(), s.getFullName(), s.getRole(), s.getStatus(), s.getCreatedAt()))
                .toList();
    }

    @Transactional
    @AuditedAction(action = "CREATE_STAFF", targetType = "STAFF")
    public StaffSummary createStaff(String email, String fullName, UserRole role, String temporaryPassword) {
        if (role == null || !role.isStaff()) {
            throw new TulparException(
                    ErrorCode.VALIDATION_ERROR,
                    "Staff role must be ADMIN or MANAGER.",
                    List.of(new FieldValidationError("role", "VALIDATION_ERROR", "Must be ADMIN or MANAGER"))
            );
        }
        String normalizedEmail = email.trim().toLowerCase();
        if (staffRepo.findByEmailIgnoreCase(normalizedEmail).isPresent()) {
            throw new TulparException(
                    ErrorCode.VALIDATION_ERROR,
                    "Staff account with this email already exists.",
                    List.of(new FieldValidationError("email", "DUPLICATE_EMAIL", "Staff email is already registered"))
            );
        }
        Instant now = timeProvider.now();
        StaffUserEntity saved;
        try {
            StaffUserEntity entity = new StaffUserEntity(
                    normalizedEmail,
                    passwordEncoder.encode(temporaryPassword),
                    fullName.trim(),
                    role,
                    now
            );
            entity.markMustChangePassword();
            saved = staffRepo.saveAndFlush(entity);
        } catch (DataIntegrityViolationException ex) {
            throw new TulparException(
                    ErrorCode.VALIDATION_ERROR,
                    "Staff account with this email already exists.",
                    List.of(new FieldValidationError("email", "DUPLICATE_EMAIL", "Staff email is already registered"))
            );
        }
        AuditContext.set(saved.getId(), "Created staff account " + saved.getRole(), null);
        return new StaffSummary(saved.getId(), saved.getEmail(), saved.getFullName(), saved.getRole(), saved.getStatus(), saved.getCreatedAt());
    }

    @Transactional
    @AuditedAction(action = "UPDATE_STAFF_STATUS", targetType = "STAFF")
    public StaffSummary updateStaffStatus(UUID actorStaffId, UUID targetStaffId, AccountStatus newStatus) {
        if (newStatus != AccountStatus.ACTIVE && newStatus != AccountStatus.SUSPENDED) {
            throw new TulparException(ErrorCode.VALIDATION_ERROR, "Staff status must be ACTIVE or SUSPENDED.");
        }
        if (actorStaffId.equals(targetStaffId) && newStatus == AccountStatus.SUSPENDED) {
            throw new TulparException(ErrorCode.FORBIDDEN, "Cannot suspend own active ADMIN account.");
        }
        StaffUserEntity staff = staffRepo.findById(targetStaffId)
                .orElseThrow(() -> new TulparException(ErrorCode.RESOURCE_NOT_FOUND, "Staff member not found."));
        staff.updateStatus(newStatus, timeProvider.now());
        staffRepo.save(staff);
        if (newStatus == AccountStatus.SUSPENDED) {
            refreshTokenService.revokeAll(RefreshTokenEntity.SubjectType.STAFF, targetStaffId);
        }
        AuditContext.set(targetStaffId, "Set staff status to " + newStatus, null);
        return new StaffSummary(staff.getId(), staff.getEmail(), staff.getFullName(), staff.getRole(), staff.getStatus(), staff.getCreatedAt());
    }
}
