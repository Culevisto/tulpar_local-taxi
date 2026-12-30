package kg.tulpar.identity.domain;

import kg.tulpar.common.api.CursorPage;
import kg.tulpar.common.domain.enums.AccountStatus;
import kg.tulpar.common.domain.enums.Gender;
import kg.tulpar.common.domain.enums.UserRole;

import java.time.Instant;
import java.util.UUID;

public interface AdminUserQueryPort {

    record AdminUserSummary(
            UUID userId,
            String phone,
            UserRole role,
            String firstName,
            String lastName,
            Gender gender,
            AccountStatus status,
            double ratingAverage,
            int ratingCount,
            Instant createdAt
    ) {
    }

    CursorPage<AdminUserSummary> listUsers(
            UserRole role,
            AccountStatus status,
            String search,
            String cursor,
            Integer limit
    );
}
