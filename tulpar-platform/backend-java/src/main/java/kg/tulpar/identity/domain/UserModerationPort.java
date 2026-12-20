package kg.tulpar.identity.domain;

import kg.tulpar.common.domain.enums.AccountStatus;

import java.util.UUID;

/**
 * Write-side user account state and rating update port (segregated from read-only {@link UserQueryPort}).
 */
public interface UserModerationPort {

    void updateStatus(UUID userId, AccountStatus status);

    void addRating(UUID userId, int score);
}
