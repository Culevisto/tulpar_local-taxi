package kg.tulpar.identity.infrastructure.security;

import kg.tulpar.common.domain.enums.UserRole;

import java.util.UUID;

public record AuthenticatedPrincipal(
        UUID subjectId,
        UserRole role,
        String audience
) {
}
