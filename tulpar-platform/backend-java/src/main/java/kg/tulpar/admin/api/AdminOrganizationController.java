package kg.tulpar.admin.api;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import kg.tulpar.admin.application.AdminOrganizationService;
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

    private final AdminOrganizationService organizationService;

    public AdminOrganizationController(AdminOrganizationService organizationService) {
        this.organizationService = organizationService;
    }

    @GetMapping
    public CursorPage<OrganizationAdminPort.OrganizationDetail> listOrganizations(
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer limit
    ) {
        return organizationService.listOrganizations(search, cursor, limit);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public OrganizationAdminPort.OrganizationDetail createOrganization(
            @Valid @RequestBody CreateOrganizationRequest request
    ) {
        return organizationService.createOrganization(
                request.name(), request.taxId(), request.billingEmail(), request.contactPhone());
    }

    @PatchMapping("/{orgId}")
    public OrganizationAdminPort.OrganizationDetail updateOrganization(
            @PathVariable UUID orgId,
            @Valid @RequestBody UpdateOrganizationRequest request
    ) {
        return organizationService.updateOrganization(
                orgId, request.name(), request.billingEmail(), request.contactPhone(), request.active());
    }

    @GetMapping("/{orgId}/members")
    public List<OrganizationAdminPort.OrganizationMemberView> listMembers(@PathVariable UUID orgId) {
        return organizationService.listMembers(orgId);
    }

    @PostMapping("/{orgId}/members")
    @ResponseStatus(HttpStatus.CREATED)
    public OrganizationAdminPort.OrganizationMemberView addMember(
            @PathVariable UUID orgId,
            @Valid @RequestBody AddMemberRequest request
    ) {
        return organizationService.addMemberByPhone(orgId, request.phone());
    }

    @DeleteMapping("/{orgId}/members/{userId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeMember(@PathVariable UUID orgId, @PathVariable UUID userId) {
        organizationService.removeMember(orgId, userId);
    }

    @GetMapping("/{orgId}/invoices")
    public CursorPage<OrganizationAdminPort.OrganizationInvoicePeriodSummary> listInvoices(
            @PathVariable UUID orgId,
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer limit
    ) {
        return organizationService.listInvoices(orgId, cursor, limit);
    }
}
