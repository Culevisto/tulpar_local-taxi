package kg.tulpar.identity.domain;

import java.util.UUID;

public interface AuthTokenRevocationPort {
    void revokeAllForUser(UUID userId);
}
