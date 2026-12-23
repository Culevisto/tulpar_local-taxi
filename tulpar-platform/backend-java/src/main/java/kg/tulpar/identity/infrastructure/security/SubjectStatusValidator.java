package kg.tulpar.identity.infrastructure.security;

import kg.tulpar.common.domain.enums.UserRole;

import java.util.UUID;

public interface SubjectStatusValidator {
    boolean supports(String audience);

    void validateActive(UUID subjectId, UserRole role);
}
