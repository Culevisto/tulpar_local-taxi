package kg.tulpar.admin.application;

import kg.tulpar.admin.domain.AuditContext;
import kg.tulpar.admin.domain.AuditedAction;
import kg.tulpar.common.api.CursorPage;
import kg.tulpar.organization.domain.OrganizationAdminPort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
public class AdminOrganizationService {

    private final OrganizationAdminPort orgAdminPort;

    public AdminOrganizationService(OrganizationAdminPort orgAdminPort) {
        this.orgAdminPort = orgAdminPort;
    }

    @Transactional(readOnly = true)
    public CursorPage<OrganizationAdminPort.OrganizationDetail> listOrganizations(
            String search, String cursor, Integer limit
    ) {
        return orgAdminPort.listOrganizations(search, cursor, limit);
    }

    @Transactional
    @AuditedAction(action = "CREATE_ORGANIZATION", targetType = "ORGANIZATION")
    public OrganizationAdminPort.OrganizationDetail createOrganization(
            String name, String taxId, String billingEmail, String contactPhone
    ) {
        var created = orgAdminPort.createOrganization(name, taxId, billingEmail, contactPhone);
        AuditContext.set(created.id(), "Created organization " + created.name(), null);
        return created;
    }

    @Transactional
    @AuditedAction(action = "UPDATE_ORGANIZATION", targetType = "ORGANIZATION")
    public OrganizationAdminPort.OrganizationDetail updateOrganization(
            UUID orgId, String name, String billingEmail, String contactPhone, Boolean active
    ) {
        AuditContext.set(orgId, "Updated organization details", null);
        return orgAdminPort.updateOrganization(orgId, name, billingEmail, contactPhone, active);
    }

    @Transactional(readOnly = true)
    public List<OrganizationAdminPort.OrganizationMemberView> listMembers(UUID orgId) {
        return orgAdminPort.listMembers(orgId);
    }

    @Transactional
    @AuditedAction(action = "ADD_ORGANIZATION_MEMBER", targetType = "ORGANIZATION")
    public OrganizationAdminPort.OrganizationMemberView addMemberByPhone(UUID orgId, String rawPhone) {
        var member = orgAdminPort.addMemberByPhone(orgId, rawPhone);
        AuditContext.set(orgId, "Added member " + member.userId(), null);
        return member;
    }

    @Transactional
    @AuditedAction(action = "REMOVE_ORGANIZATION_MEMBER", targetType = "ORGANIZATION")
    public void removeMember(UUID orgId, UUID userId) {
        orgAdminPort.removeMember(orgId, userId);
        AuditContext.set(orgId, "Removed member " + userId, null);
    }

    @Transactional(readOnly = true)
    public CursorPage<OrganizationAdminPort.OrganizationInvoicePeriodSummary> listInvoices(
            UUID orgId, String cursor, Integer limit
    ) {
        return orgAdminPort.listInvoices(orgId, cursor, limit);
    }
}
