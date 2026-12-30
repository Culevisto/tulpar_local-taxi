package kg.tulpar.organization.domain;

import kg.tulpar.common.api.CursorPage;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public interface OrganizationAdminPort {

    record OrganizationDetail(
            UUID id,
            String name,
            String taxId,
            String billingEmail,
            String contactPhone,
            boolean active,
            Instant createdAt
    ) {
    }

    record OrganizationMemberView(
            UUID userId,
            String phone,
            String firstName,
            String lastName,
            Instant addedAt
    ) {
    }

    record OrganizationInvoicePeriodSummary(
            UUID invoiceId,
            UUID tripId,
            LocalDate periodStart,
            LocalDate periodEnd,
            int tripCount,
            long totalAmountMinorUnits,
            String status
    ) {
    }

    CursorPage<OrganizationDetail> listOrganizations(String search, String cursor, Integer limit);

    OrganizationDetail createOrganization(String name, String taxId, String billingEmail, String contactPhone);

    OrganizationDetail updateOrganization(UUID orgId, String name, String billingEmail, String contactPhone, Boolean active);

    List<OrganizationMemberView> listMembers(UUID orgId);

    OrganizationMemberView addMemberByPhone(UUID orgId, String rawPhone);

    void removeMember(UUID orgId, UUID userId);

    CursorPage<OrganizationInvoicePeriodSummary> listInvoices(UUID orgId, String cursor, Integer limit);
}
