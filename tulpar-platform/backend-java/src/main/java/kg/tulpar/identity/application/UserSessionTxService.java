package kg.tulpar.identity.application;

import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.FieldValidationError;
import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.common.domain.enums.AccountStatus;
import kg.tulpar.common.domain.enums.Gender;
import kg.tulpar.common.domain.enums.UserRole;
import kg.tulpar.identity.infrastructure.persistence.RefreshTokenEntity;
import kg.tulpar.identity.infrastructure.persistence.UserEntity;
import kg.tulpar.identity.infrastructure.persistence.UserJpaRepository;
import kg.tulpar.identity.infrastructure.security.JwtTokenService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

@Service
public class UserSessionTxService {

    private final UserJpaRepository userRepo;
    private final RefreshTokenService refreshTokenService;
    private final UserAccountService userAccountService;
    private final TimeProvider timeProvider;

    public UserSessionTxService(
            UserJpaRepository userRepo,
            RefreshTokenService refreshTokenService,
            UserAccountService userAccountService,
            TimeProvider timeProvider
    ) {
        this.userRepo = userRepo;
        this.refreshTokenService = refreshTokenService;
        this.userAccountService = userAccountService;
        this.timeProvider = timeProvider;
    }

    @Transactional(readOnly = true)
    public boolean checkActiveStatusAndExists(String phoneE164) {
        var existingOpt = userRepo.findByPhone(phoneE164);
        if (existingOpt.isPresent() && existingOpt.get().getStatus() != AccountStatus.ACTIVE) {
            throw new TulparException(ErrorCode.ACCOUNT_BLOCKED, "User account is suspended or blocked.");
        }
        return existingOpt.isPresent();
    }

    @Transactional
    public AuthService.AuthSessionResult completeSignIn(
            String phoneE164,
            UserRole requestedRole,
            String firstName,
            String lastName,
            Gender gender
    ) {
        Instant now = timeProvider.now();
        UserEntity user = userRepo.findByPhone(phoneE164)
                .map(existing -> {
                    if (existing.getStatus() != AccountStatus.ACTIVE) {
                        throw new TulparException(ErrorCode.ACCOUNT_BLOCKED, "User account is suspended or blocked.");
                    }
                    return existing;
                })
                .orElseGet(() -> createNewUser(phoneE164, requestedRole, firstName, lastName, gender, now));

        RefreshTokenService.TokenPair tokens = refreshTokenService.issueNewFamily(
                user.getId(),
                user.getRole(),
                RefreshTokenEntity.SubjectType.USER,
                JwtTokenService.AUDIENCE_CLIENT
        );
        return new AuthService.AuthSessionResult(tokens, userAccountService.toUserView(user));
    }

    @Transactional(readOnly = true)
    public UserRole loadActiveRoleForRefresh(java.util.UUID userId) {
        UserEntity user = userRepo.findById(userId)
                .orElseThrow(() -> new TulparException(ErrorCode.REFRESH_TOKEN_INVALID, "User not found."));
        if (user.getStatus() != AccountStatus.ACTIVE) {
            throw new TulparException(ErrorCode.ACCOUNT_BLOCKED, "User account is suspended or blocked.");
        }
        return user.getRole();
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
            throw new TulparException(
                    ErrorCode.VALIDATION_ERROR,
                    "New account registration requires role, firstName, and lastName.",
                    errors
            );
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
