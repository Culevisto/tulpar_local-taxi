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
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Component
public class StaffAttemptTxHelper implements SubjectStatusValidator {

    private final StaffUserJpaRepository staffRepo;
    private final TimeProvider timeProvider;

    public StaffAttemptTxHelper(StaffUserJpaRepository staffRepo, TimeProvider timeProvider) {
        this.staffRepo = staffRepo;
        this.timeProvider = timeProvider;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordFailedLogin(UUID staffId) {
        staffRepo.findById(staffId).ifPresent(staff -> {
            staff.recordFailedLogin(timeProvider.now());
            staffRepo.save(staff);
        });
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
