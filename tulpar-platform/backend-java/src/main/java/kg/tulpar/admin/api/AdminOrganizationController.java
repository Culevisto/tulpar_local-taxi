package kg.tulpar.admin.api;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import kg.tulpar.admin.domain.AuditContext;
import kg.tulpar.admin.domain.AuditedAction;
import kg.tulpar.common.api.CursorPage;
import kg.tulpar.organization.domain.OrganizationAdminPort;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/organizations")
@PreAuthorize("hasAnyRole('ADMIN', 'MANAGER')")
public class AdminOrganizationController {

    public record CreateOrganizationRequest(
            @NotBlank @Size(max = 160) String name,
            @Size(max = 32) String taxId,
            @NotBlank @Email @Size(max = 160) String billingEmail,
            @Size(max = 20) String contactPhone
    ) {
    }

    public record UpdateOrganizationRequest(
            @Size(max = 160) String name,
            @Email @Size(max = 160) String billingEmail,
            @Size(max = 20) String contactPhone,
            Boolean active
    ) {
    }

    public record AddMemberRequest(@NotBlank String phone) {
    }

    private final OrganizationAdminPort orgAdminPort;

    public AdminOrganizationController(OrganizationAdminPort orgAdminPort) {
        this.orgAdminPort = orgAdminPort;
    }

    @GetMapping
    public CursorPage<OrganizationAdminPort.OrganizationDetail> listOrganizations(
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer limit
    ) {
        return orgAdminPort.listOrganizations(search, cursor, limit);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @AuditedAction(action = "CREATE_ORGANIZATION", targetType = "ORGANIZATION")
    public OrganizationAdminPort.OrganizationDetail createOrganization(
            @Valid @RequestBody CreateOrganizationRequest request
    ) {
        var created = orgAdminPort.createOrganization(
                request.name(), request.taxId(), request.billingEmail(), request.contactPhone());
        AuditContext.set(created.id(), "Created organization " + created.name(), null);
        return created;
    }

    @PatchMapping("/{orgId}")
    @AuditedAction(action = "UPDATE_ORGANIZATION", targetType = "ORGANIZATION")
    public OrganizationAdminPort.OrganizationDetail updateOrganization(
            @PathVariable UUID orgId,
            @Valid @RequestBody UpdateOrganizationRequest request
    ) {
        AuditContext.set(orgId, "Updated organization details", null);
        return orgAdminPort.updateOrganization(
                orgId, request.name(), request.billingEmail(), request.contactPhone(), request.active());
    }

    @GetMapping("/{orgId}/members")
    public List<OrganizationAdminPort.OrganizationMemberView> listMembers(@PathVariable UUID orgId) {
        return orgAdminPort.listMembers(orgId);
    }

    @PostMapping("/{orgId}/members")
    @ResponseStatus(HttpStatus.CREATED)
    @AuditedAction(action = "ADD_ORGANIZATION_MEMBER", targetType = "ORGANIZATION")
    public OrganizationAdminPort.OrganizationMemberView addMember(
            @PathVariable UUID orgId,
            @Valid @RequestBody AddMemberRequest request
    ) {
        var member = orgAdminPort.addMemberByPhone(orgId, request.phone());
        AuditContext.set(orgId, "Added member " + member.userId(), null);
        return member;
    }

    @DeleteMapping("/{orgId}/members/{userId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @AuditedAction(action = "REMOVE_ORGANIZATION_MEMBER", targetType = "ORGANIZATION")
    public void removeMember(@PathVariable UUID orgId, @PathVariable UUID userId) {
        orgAdminPort.removeMember(orgId, userId);
        AuditContext.set(orgId, "Removed member " + userId, null);
    }

    @GetMapping("/{orgId}/invoices")
    public CursorPage<OrganizationAdminPort.OrganizationInvoicePeriodSummary> listInvoices(
            @PathVariable UUID orgId,
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer limit
    ) {
        return orgAdminPort.listInvoices(orgId, cursor, limit);
    }
}
