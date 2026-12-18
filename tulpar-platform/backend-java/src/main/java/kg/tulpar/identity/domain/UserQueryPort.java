package kg.tulpar.identity.domain;

import kg.tulpar.common.domain.enums.AccountStatus;
import kg.tulpar.common.domain.enums.Gender;
import kg.tulpar.common.domain.enums.UserRole;

import java.util.Optional;
import java.util.UUID;

public interface UserQueryPort {

    record UserSnapshot(
            UUID id,
            String phone,
            UserRole role,
            String firstName,
            String lastName,
            Gender gender,
            AccountStatus status,
            String preferredLocale,
            double ratingAverage,
            int ratingCount
    ) {
        public boolean isWomenOptionEligible() {
            return gender == Gender.FEMALE;
        }
    }

    Optional<UserSnapshot> findById(UUID userId);

    Optional<UserSnapshot> findByPhone(String e164Phone);

    void updateStatus(UUID userId, AccountStatus status);

    void addRating(UUID userId, int score);
}
