package kg.tulpar.organization.application;

import kg.tulpar.identity.domain.UserOrganizationLookupPort;
import kg.tulpar.organization.domain.OrganizationQueryPort;
import kg.tulpar.organization.infrastructure.persistence.OrganizationJdbcRepository;
import kg.tulpar.organization.infrastructure.persistence.OrganizationMemberJdbcRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.UUID;

/**
 * Pure read-only organization membership query port with zero dependency on identity services.
 */
@Service
public class OrganizationMembershipQueryService implements
        OrganizationQueryPort,
        UserOrganizationLookupPort {

    private final OrganizationJdbcRepository orgRepo;
    private final OrganizationMemberJdbcRepository memberRepo;

    public OrganizationMembershipQueryService(
            OrganizationJdbcRepository orgRepo,
            OrganizationMemberJdbcRepository memberRepo
    ) {
        this.orgRepo = orgRepo;
        this.memberRepo = memberRepo;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<OrganizationSummary> findOrganizationForUser(UUID userId) {
        return memberRepo.findActiveForUser(userId)
                .map(o -> new OrganizationSummary(o.id(), o.name()));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<OrganizationSnapshot> findActiveOrganizationForUser(UUID userId) {
        return memberRepo.findActiveForUser(userId);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isActiveMember(UUID userId, UUID organizationId) {
        return memberRepo.isActiveMember(userId, organizationId);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<OrganizationSnapshot> findById(UUID organizationId) {
        return orgRepo.findById(organizationId);
    }
}
