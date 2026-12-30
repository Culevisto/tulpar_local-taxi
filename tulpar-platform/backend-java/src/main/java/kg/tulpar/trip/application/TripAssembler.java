package kg.tulpar.trip.application;

import kg.tulpar.common.domain.RouteMetrics;
import kg.tulpar.common.domain.enums.PaymentStatus;
import kg.tulpar.driver.domain.DriverDispatchQueryPort;
import kg.tulpar.geo.domain.EntryPointQueryPort;
import kg.tulpar.identity.domain.UserQueryPort;
import kg.tulpar.organization.domain.OrganizationQueryPort;
import kg.tulpar.pricing.domain.PricingEngineClientPort;
import kg.tulpar.pricing.domain.PricingQuotePort;
import kg.tulpar.trip.domain.TripModels;
import kg.tulpar.trip.domain.TripPaymentSnapshotPort;
import kg.tulpar.trip.domain.TripRatingSnapshotPort;
import kg.tulpar.trip.domain.TripShareSnapshotPort;
import kg.tulpar.trip.domain.TripStateMachine;
import kg.tulpar.trip.infrastructure.persistence.TripJdbcRepository;
import kg.tulpar.trip.infrastructure.persistence.TripStopJdbcRepository;
import kg.tulpar.trip.infrastructure.persistence.TripTelemetryJdbcRepository;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Component
public class TripAssembler {

    private final UserQueryPort userQueryPort;
    private final DriverDispatchQueryPort driverDispatchPort;
    private final OrganizationQueryPort organizationQueryPort;
    private final TripPaymentSnapshotPort paymentSnapshotPort;
    private final TripShareSnapshotPort shareSnapshotPort;
    private final TripRatingSnapshotPort ratingSnapshotPort;
    private final TripTelemetryJdbcRepository telemetryRepo;
    private final PricingQuotePort pricingQuotePort;
    private final EntryPointQueryPort entryPointPort;

    public TripAssembler(
            UserQueryPort userQueryPort,
            DriverDispatchQueryPort driverDispatchPort,
            OrganizationQueryPort organizationQueryPort,
            TripPaymentSnapshotPort paymentSnapshotPort,
            TripShareSnapshotPort shareSnapshotPort,
            TripRatingSnapshotPort ratingSnapshotPort,
            TripTelemetryJdbcRepository telemetryRepo,
            PricingQuotePort pricingQuotePort,
            EntryPointQueryPort entryPointPort
    ) {
        this.userQueryPort = userQueryPort;
        this.driverDispatchPort = driverDispatchPort;
        this.organizationQueryPort = organizationQueryPort;
        this.paymentSnapshotPort = paymentSnapshotPort;
        this.shareSnapshotPort = shareSnapshotPort;
        this.ratingSnapshotPort = ratingSnapshotPort;
        this.telemetryRepo = telemetryRepo;
        this.pricingQuotePort = pricingQuotePort;
        this.entryPointPort = entryPointPort;
    }

    public TripModels.TripView toTripView(
            TripJdbcRepository.TripRow trip,
            List<TripStopJdbcRepository.TripStopRow> stopRows,
            UUID viewerUserId
    ) {
        boolean phoneVisible = trip.status().isPhoneVisible();
        boolean isTerminal = trip.status().isTerminal();

        TripModels.CommuterSummaryView commuterView = userQueryPort.findById(trip.commuterId())
                .map(c -> new TripModels.CommuterSummaryView(
                        c.id(),
                        c.firstName(),
                        c.ratingAverage(),
                        phoneVisible ? c.phone() : null
                ))
                .orElse(new TripModels.CommuterSummaryView(trip.commuterId(), null, 5.0, null));

        TripModels.TripDriverView driverView = trip.driverId() == null ? null :
                driverDispatchPort.getDriverSnapshot(trip.driverId())
                        .map(d -> new TripModels.TripDriverView(
                                d.id(),
                                d.firstName(),
                                d.ratingAverage(),
                                d.womenVerified(),
                                phoneVisible ? d.phone() : null,
                                d.vehicle() == null ? null : new TripModels.TripVehicleView(
                                        d.vehicle().make(),
                                        d.vehicle().model(),
                                        d.vehicle().color(),
                                        d.vehicle().plateNumber(),
                                        d.vehicle().carClass()
                                ),
                                // Privacy guard: stop exposing live driver GPS location once a trip finishes/cancels.
                                (isTerminal || d.lat() == null || d.lng() == null) ? null : new TripModels.TripLocationView(
                                        d.lat(), d.lng(), d.heading(), d.speedKmh(), d.locationUpdatedAt()
                                )
                        ))
                        .orElse(null);

        TripModels.TripOrganizationView orgView = trip.organizationId() == null ? null :
                organizationQueryPort.findById(trip.organizationId())
                        .map(o -> new TripModels.TripOrganizationView(o.id(), o.name()))
                        .orElse(null);

        String viewerLocale = viewerUserId == null ? "en" :
                userQueryPort.findById(viewerUserId)
                        .map(UserQueryPort.UserSnapshot::preferredLocale)
                        .orElse("en");
        boolean useKy = viewerLocale != null && viewerLocale.toLowerCase().startsWith("ky");
        Set<UUID> entryPointIds = useKy ? stopRows.stream()
                .map(TripStopJdbcRepository.TripStopRow::entryPointId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet()) : Set.of();
        Map<UUID, EntryPointQueryPort.EntryPointSnapshot> localizedEntries = entryPointIds.isEmpty()
                ? Map.of()
                : entryPointPort.findActiveByIds(entryPointIds);

        List<TripModels.TripStopView> stops = stopRows.stream()
                .map(s -> {
                    String instructions = s.driverInstructionsSnapshot();
                    if (useKy && s.entryPointId() != null) {
                        EntryPointQueryPort.EntryPointSnapshot ep = localizedEntries.get(s.entryPointId());
                        if (ep != null && ep.driverInstructionsKy() != null && !ep.driverInstructionsKy().isBlank()) {
                            instructions = ep.driverInstructionsKy();
                        }
                    }
                    return new TripModels.TripStopView(
                            s.id(),
                            s.sequence(),
                            s.stopType(),
                            s.status(),
                            s.lat(),
                            s.lng(),
                            s.address(),
                            s.barrierCodeSnapshot(),
                            instructions,
                            s.contactNote()
                    );
                })
                .toList();

        PaymentStatus paymentStatus = paymentSnapshotPort.findByTripId(trip.id())
                .map(TripPaymentSnapshotPort.PaymentSummary::status)
                .orElse(PaymentStatus.PENDING);

        TripModels.TripShareView shareView = isTerminal ? null :
                shareSnapshotPort.findActiveByTripId(trip.id())
                        .map(s -> new TripModels.TripShareView(s.active(), s.shareUrl(), s.expiresAt()))
                        .orElse(null);

        boolean myRatingSubmitted = viewerUserId != null
                && ratingSnapshotPort.hasSubmittedRating(trip.id(), viewerUserId);

        RouteMetrics metrics = new RouteMetrics(trip.plannedDistanceMeters(), trip.coveredDistanceMeters());
        boolean cancellationAllowed = TripStateMachine.isParticipantCancellationAllowed(
                trip.status(), trip.plannedDistanceMeters(), trip.coveredDistanceMeters());

        Double driverLat = (driverView != null && driverView.currentLocation() != null)
                ? driverView.currentLocation().lat() : null;
        Double driverLng = (driverView != null && driverView.currentLocation() != null)
                ? driverView.currentLocation().lng() : null;
        Integer etaSeconds = TripEtaEstimator.estimateEtaSeconds(trip, stopRows, driverLat, driverLng, telemetryRepo);
        PricingEngineClientPort.EngineBreakdown breakdown = pricingQuotePort.findBreakdownByQuoteId(trip.quoteId())
                .orElse(null);

        return new TripModels.TripView(
                trip.id(),
                trip.status(),
                trip.orderType(),
                trip.carClass(),
                trip.womenOnly(),
                trip.paymentMethod(),
                paymentStatus,
                trip.currency(),
                trip.lockedFareMinorUnits(),
                trip.plannedDistanceMeters(),
                trip.coveredDistanceMeters(),
                metrics.progressPercent(),
                cancellationAllowed,
                trip.trafficSource(),
                trip.routePolyline(),
                stops,
                commuterView,
                driverView,
                orgView,
                shareView,
                myRatingSubmitted,
                new TripModels.TripTimestampsView(
                        trip.createdAt(),
                        trip.assignedAt(),
                        trip.arrivedAt(),
                        trip.startedAt(),
                        trip.completedAt(),
                        trip.cancelledAt()
                ),
                trip.comment(),
                trip.cancelReason(),
                trip.cancelledByRole(),
                etaSeconds,
                breakdown
        );
    }

    public List<TripModels.TripSummaryView> toTripSummaryViews(
            List<TripJdbcRepository.SummaryRow> rows,
            UUID viewerUserId
    ) {
        if (rows.isEmpty()) {
            return List.of();
        }
        Set<UUID> ratedTripIds = viewerUserId != null
                ? ratingSnapshotPort.findRatedTripIds(rows.stream().map(TripJdbcRepository.SummaryRow::id).toList(), viewerUserId)
                : Set.of();
        return rows.stream()
                .map(row -> new TripModels.TripSummaryView(
                        row.id(),
                        row.status(),
                        row.orderType(),
                        row.carClass(),
                        row.lockedFareMinorUnits(),
                        row.currency(),
                        row.pickupAddress(),
                        row.finalDropoffAddress(),
                        row.createdAt(),
                        row.completedAt(),
                        ratedTripIds.contains(row.id())
                ))
                .toList();
    }

    public TripModels.TripSummaryView toTripSummaryView(
            TripJdbcRepository.SummaryRow row,
            UUID viewerUserId
    ) {
        boolean myRatingSubmitted = viewerUserId != null
                && ratingSnapshotPort.hasSubmittedRating(row.id(), viewerUserId);
        return new TripModels.TripSummaryView(
                row.id(),
                row.status(),
                row.orderType(),
                row.carClass(),
                row.lockedFareMinorUnits(),
                row.currency(),
                row.pickupAddress(),
                row.finalDropoffAddress(),
                row.createdAt(),
                row.completedAt(),
                myRatingSubmitted
        );
    }
}
