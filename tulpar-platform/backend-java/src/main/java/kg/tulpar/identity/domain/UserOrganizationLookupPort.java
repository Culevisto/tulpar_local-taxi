package kg.tulpar.identity.domain;

import java.util.Optional;
import java.util.UUID;

public interface UserOrganizationLookupPort {

    record OrganizationSummary(UUID id, String name) {
    }

    Optional<OrganizationSummary> findOrganizationForUser(UUID userId);
}
