package kg.tulpar.organization.domain;

import java.time.Instant;
import java.util.UUID;

public interface OrganizationInvoicePort {

    void recordTripInvoice(UUID organizationId, UUID tripId, long amountMinorUnits, Instant billedAt);
}
