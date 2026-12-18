package kg.tulpar.organization.domain;

import java.util.Optional;
import java.util.UUID;

public interface OrganizationQueryPort {

    record OrganizationSnapshot(UUID id, String name, boolean active) {
    }

    Optional<OrganizationSnapshot> findActiveOrganizationForUser(UUID userId);

    boolean isActiveMember(UUID userId, UUID organizationId);

    Optional<OrganizationSnapshot> findById(UUID organizationId);
}
