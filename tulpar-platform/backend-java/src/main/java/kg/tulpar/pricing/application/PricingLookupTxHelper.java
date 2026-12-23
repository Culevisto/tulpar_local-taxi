package kg.tulpar.pricing.application;

import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.GeoPoint;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.common.domain.enums.CarClass;
import kg.tulpar.common.domain.enums.OrderType;
import kg.tulpar.driver.domain.DriverDispatchQueryPort;
import kg.tulpar.geo.domain.EntryPointQueryPort;
import kg.tulpar.identity.domain.UserQueryPort;
import kg.tulpar.organization.domain.OrganizationQueryPort;
import kg.tulpar.pricing.domain.PricingQuotePort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Executes all read-only quote eligibility, entry-point enrichment, and driver-supply lookups in a
 * single short transaction BEFORE calling the external Python pricing engine over HTTP.
 */
@Service
public class PricingLookupTxHelper {

    public static final int NEARBY_DRIVER_SEARCH_RADIUS_METERS = 5000;

    public record PreparedQuoteContext(
            UUID resolvedOrganizationId,
            List<PricingQuotePort.QuoteStopSnapshot> stopSnapshots,
            Map<CarClass, Integer> nearbyDriversByClass
    ) {
    }

    private final UserQueryPort userQueryPort;
    private final OrganizationQueryPort organizationQueryPort;
    private final EntryPointQueryPort entryPointQueryPort;
    private final DriverDispatchQueryPort driverDispatchQueryPort;

    public PricingLookupTxHelper(
            UserQueryPort userQueryPort,
            OrganizationQueryPort organizationQueryPort,
            EntryPointQueryPort entryPointQueryPort,
            DriverDispatchQueryPort driverDispatchQueryPort
    ) {
        this.userQueryPort = userQueryPort;
        this.organizationQueryPort = organizationQueryPort;
        this.entryPointQueryPort = entryPointQueryPort;
        this.driverDispatchQueryPort = driverDispatchQueryPort;
    }

    @Transactional(readOnly = true)
    public PreparedQuoteContext prepareContext(
            UUID commuterId,
            OrderType orderType,
            UUID organizationId,
            boolean womenOnly,
            List<PricingService.QuoteStopInput> orderedStops
    ) {
        UserQueryPort.UserSnapshot commuter = userQueryPort.findById(commuterId)
                .orElseThrow(() -> new TulparException(ErrorCode.RESOURCE_NOT_FOUND, "Commuter account not found."));

        if (womenOnly && !commuter.isWomenOptionEligible()) {
            throw new TulparException(
                    ErrorCode.WOMEN_OPTION_NOT_ELIGIBLE,
                    "The WOMEN safety option is restricted to female-registered accounts."
            );
        }

        UUID resolvedOrgId = validateAndResolveOrganization(commuterId, orderType, organizationId);
        List<PricingQuotePort.QuoteStopSnapshot> stopSnapshots = enrichStopsWithEntryPoints(orderedStops);
        GeoPoint pickup = new GeoPoint(stopSnapshots.getFirst().lat(), stopSnapshots.getFirst().lng());
        Map<CarClass, Integer> nearbyByClass = driverDispatchQueryPort.countNearbyVerifiedOnlineDriversByClass(
                pickup, womenOnly, NEARBY_DRIVER_SEARCH_RADIUS_METERS);

        return new PreparedQuoteContext(resolvedOrgId, stopSnapshots, nearbyByClass);
    }

    private UUID validateAndResolveOrganization(UUID commuterId, OrderType orderType, UUID organizationId) {
        if (orderType == OrderType.B2B_BATCH) {
            if (organizationId == null || !organizationQueryPort.isActiveMember(commuterId, organizationId)) {
                throw new TulparException(
                        ErrorCode.B2B_ORG_MEMBERSHIP_REQUIRED,
                        "Active B2B organization membership is required for B2B_BATCH orders."
                );
            }
            return organizationId;
        }
        return null;
    }

    private List<PricingQuotePort.QuoteStopSnapshot> enrichStopsWithEntryPoints(
            List<PricingService.QuoteStopInput> stops
    ) {
        Set<UUID> epIds = stops.stream()
                .map(PricingService.QuoteStopInput::entryPointId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Map<UUID, EntryPointQueryPort.EntryPointSnapshot> resolved = epIds.isEmpty()
                ? Map.of()
                : entryPointQueryPort.findActiveByIds(epIds);

        List<PricingQuotePort.QuoteStopSnapshot> snapshots = new ArrayList<>(stops.size());
        for (PricingService.QuoteStopInput s : stops) {
            String barrierSnapshot = null;
            if (s.entryPointId() != null) {
                EntryPointQueryPort.EntryPointSnapshot ep = resolved.get(s.entryPointId());
                if (ep == null) {
                    throw new TulparException(ErrorCode.RESOURCE_NOT_FOUND, "Referenced EntryPoint not found.");
                }
                barrierSnapshot = ep.barrierCode();
            }
            snapshots.add(new PricingQuotePort.QuoteStopSnapshot(
                    s.sequence(), s.type(), s.lat(), s.lng(), s.address().trim(), s.entryPointId(), barrierSnapshot
            ));
        }
        return snapshots;
    }
}
