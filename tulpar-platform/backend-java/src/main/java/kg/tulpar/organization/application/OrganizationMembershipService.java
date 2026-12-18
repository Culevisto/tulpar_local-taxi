package kg.tulpar.organization.application;

import kg.tulpar.common.api.CursorPage;
import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.FieldValidationError;
import kg.tulpar.common.domain.PhoneNumber;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.identity.domain.UserOrganizationLookupPort;
import kg.tulpar.identity.domain.UserQueryPort;
import kg.tulpar.organization.domain.OrganizationAdminPort;
import kg.tulpar.organization.domain.OrganizationInvoicePort;
import kg.tulpar.organization.domain.OrganizationQueryPort;
import kg.tulpar.organization.infrastructure.persistence.OrganizationJdbcRepository;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
@Primary
public class OrganizationMembershipService implements
        OrganizationQueryPort,
        UserOrganizationLookupPort,
        OrganizationAdminPort,
        OrganizationInvoicePort {

    private final OrganizationJdbcRepository orgRepo;
    private final UserQueryPort userQueryPort;

    public OrganizationMembershipService(OrganizationJdbcRepository orgRepo, UserQueryPort userQueryPort) {
        this.orgRepo = orgRepo;
        this.userQueryPort = userQueryPort;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<OrganizationSummary> findOrganizationForUser(UUID userId) {
        return orgRepo.findActiveForUser(userId)
                .map(o -> new OrganizationSummary(o.id(), o.name()));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<OrganizationSnapshot> findActiveOrganizationForUser(UUID userId) {
        return orgRepo.findActiveForUser(userId);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isActiveMember(UUID userId, UUID organizationId) {
        return orgRepo.isActiveMember(userId, organizationId);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<OrganizationSnapshot> findById(UUID organizationId) {
        return orgRepo.findById(organizationId);
    }

    @Override
    @Transactional(readOnly = true)
    public CursorPage<OrganizationDetail> listOrganizations(String search, String cursor, Integer limit) {
        return orgRepo.listOrganizations(search, cursor, limit);
    }

    @Override
    @Transactional
    public OrganizationDetail createOrganization(String name, String taxId, String billingEmail, String contactPhone) {
        String normalizedContact = (contactPhone != null && !contactPhone.isBlank())
                ? PhoneNumber.normalize(contactPhone).e164()
                : null;
        try {
            UUID id = orgRepo.insertOrganization(
                    name.trim(),
                    taxId != null ? taxId.trim() : null,
                    billingEmail.trim(),
                    normalizedContact
            );
            return orgRepo.findDetailById(id).orElseThrow();
        } catch (DataIntegrityViolationException ex) {
            throw new TulparException(
                    ErrorCode.VALIDATION_ERROR,
                    "Organization with the same Tax ID already exists.",
                    List.of(new FieldValidationError("taxId", "DUPLICATE_TAX_ID", "Duplicate Tax ID"))
            );
        }
    }

    @Override
    @Transactional
    public OrganizationDetail updateOrganization(
            UUID orgId, String name, String billingEmail, String contactPhone, Boolean active
    ) {
        String normalizedContact = (contactPhone != null && !contactPhone.isBlank())
                ? PhoneNumber.normalize(contactPhone).e164()
                : null;
        int updated = orgRepo.updateOrganization(
                orgId,
                name != null ? name.trim() : null,
                billingEmail != null ? billingEmail.trim() : null,
                normalizedContact,
                active
        );
        if (updated == 0) {
            throw new TulparException(ErrorCode.RESOURCE_NOT_FOUND, "Organization not found.");
        }
        return orgRepo.findDetailById(orgId).orElseThrow();
    }

    @Override
    @Transactional(readOnly = true)
    public List<OrganizationMemberView> listMembers(UUID orgId) {
        requireOrg(orgId);
        return orgRepo.listMembers(orgId);
    }

    @Override
    @Transactional
    public OrganizationMemberView addMemberByPhone(UUID orgId, String rawPhone) {
        requireOrg(orgId);
        String e164 = PhoneNumber.normalize(rawPhone).e164();
        UserQueryPort.UserSnapshot user = userQueryPort.findByPhone(e164)
                .orElseThrow(() -> new TulparException(ErrorCode.RESOURCE_NOT_FOUND, "User not found for phone " + e164));
        try {
            orgRepo.addMember(orgId, user.id());
        } catch (DataIntegrityViolationException ex) {
            throw new TulparException(
                    ErrorCode.VALIDATION_ERROR,
                    "User already belongs to an organization.",
                    List.of(new FieldValidationError("phone", "ALREADY_MEMBER", "User is already in an organization"))
            );
        }
        return orgRepo.listMembers(orgId).stream()
                .filter(m -> m.userId().equals(user.id()))
                .findFirst()
                .orElseThrow();
    }

    @Override
    @Transactional
    public void removeMember(UUID orgId, UUID userId) {
        requireOrg(orgId);
        int deleted = orgRepo.removeMember(orgId, userId);
        if (deleted == 0) {
            throw new TulparException(ErrorCode.RESOURCE_NOT_FOUND, "Organization member not found.");
        }
    }

    @Override
    @Transactional
    public void recordTripInvoice(UUID organizationId, UUID tripId, long amountMinorUnits, Instant billedAt) {
        orgRepo.recordTripInvoice(organizationId, tripId, amountMinorUnits, billedAt);
    }

    @Override
    @Transactional(readOnly = true)
    public CursorPage<OrganizationInvoicePeriodSummary> listInvoices(UUID orgId, String cursor, Integer limit) {
        requireOrg(orgId);
        return orgRepo.listInvoices(orgId, cursor, limit);
    }

    private void requireOrg(UUID orgId) {
        orgRepo.findById(orgId)
                .orElseThrow(() -> new TulparException(ErrorCode.RESOURCE_NOT_FOUND, "Organization not found."));
    }
}
