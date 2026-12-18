package kg.tulpar.trip.application;

import kg.tulpar.common.api.CursorPage;
import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.FieldValidationError;
import kg.tulpar.common.domain.GeoPoint;
import kg.tulpar.common.domain.RouteMetrics;
import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.common.domain.enums.OrderType;
import kg.tulpar.common.domain.enums.PaymentMethod;
import kg.tulpar.common.domain.enums.StopStatus;
import kg.tulpar.common.domain.enums.StopType;
import kg.tulpar.common.domain.enums.TripStatus;
import kg.tulpar.driver.domain.DriverAvailabilityPort;
import kg.tulpar.geo.domain.EntryPointQueryPort;
import kg.tulpar.identity.domain.UserQueryPort;
import kg.tulpar.organization.domain.OrganizationQueryPort;
import kg.tulpar.pricing.domain.PricingQuotePort;
import kg.tulpar.trip.domain.TripAdminPort;
import kg.tulpar.trip.domain.TripDefaultPortsConfig;
import kg.tulpar.trip.domain.TripModels;
import kg.tulpar.trip.domain.TripQueryPort;
import kg.tulpar.trip.domain.TripStateMachine;
import kg.tulpar.trip.domain.events.TripDomainEvents;
import kg.tulpar.trip.infrastructure.persistence.IdempotencyJdbcRepository;
import kg.tulpar.trip.infrastructure.persistence.TripJdbcRepository;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
public class TripLifecycleService implements TripQueryPort, TripAdminPort {

    private final TripJdbcRepository tripRepo;
    private final IdempotencyJdbcRepository idempotencyRepo;
    private final PricingQuotePort pricingQuotePort;
    private final UserQueryPort userQueryPort;
    private final OrganizationQueryPort organizationQueryPort;
    private final EntryPointQueryPort entryPointPort;
    private final DriverAvailabilityPort driverAvailabilityPort;
    private final TripDefaultPortsConfig.TripPaymentSnapshotPort paymentSnapshotPort;
    private final TripDefaultPortsConfig.TripRatingSnapshotPort ratingSnapshotPort;
    private final TripAssembler tripAssembler;
    private final ApplicationEventPublisher eventPublisher;
    private final TimeProvider timeProvider;

    public TripLifecycleService(
            TripJdbcRepository tripRepo,
            IdempotencyJdbcRepository idempotencyRepo,
            PricingQuotePort pricingQuotePort,
            UserQueryPort userQueryPort,
            OrganizationQueryPort organizationQueryPort,
            EntryPointQueryPort entryPointPort,
            DriverAvailabilityPort driverAvailabilityPort,
            TripDefaultPortsConfig.TripPaymentSnapshotPort paymentSnapshotPort,
            TripDefaultPortsConfig.TripRatingSnapshotPort ratingSnapshotPort,
            TripAssembler tripAssembler,
            ApplicationEventPublisher eventPublisher,
            TimeProvider timeProvider
    ) {
        this.tripRepo = tripRepo;
        this.idempotencyRepo = idempotencyRepo;
        this.pricingQuotePort = pricingQuotePort;
        this.userQueryPort = userQueryPort;
        this.organizationQueryPort = organizationQueryPort;
        this.entryPointPort = entryPointPort;
        this.driverAvailabilityPort = driverAvailabilityPort;
        this.paymentSnapshotPort = paymentSnapshotPort;
        this.ratingSnapshotPort = ratingSnapshotPort;
        this.tripAssembler = tripAssembler;
        this.eventPublisher = eventPublisher;
        this.timeProvider = timeProvider;
    }

    @Transactional
    public TripModels.TripView createTrip(
            UUID commuterId,
            UUID quoteId,
            PaymentMethod paymentMethod,
            String comment,
            String rawIdempotencyKey
    ) {
        UUID idempotencyKey = IdempotencyJdbcRepository.parseKey(rawIdempotencyKey);
        String cleanComment = (comment != null && !comment.isBlank()) ? comment.trim() : null;
        String requestHash = IdempotencyJdbcRepository.sha256Hex(
                "CREATE:" + quoteId + ":" + paymentMethod.name() + ":" + (cleanComment == null ? "" : cleanComment)
        );

        Optional<IdempotencyJdbcRepository.StoredIdempotencyRecord> existing =
                idempotencyRepo.findExistingForUpdate(commuterId, idempotencyKey, requestHash);
        if (existing.isPresent()) {
            return idempotencyRepo.deserialize(existing.get().responseBodyJson(), TripModels.TripView.class);
        }

        Instant now = timeProvider.now();
        PricingQuotePort.LockedQuoteSnapshot quote = pricingQuotePort.lockAndConsumeQuote(quoteId, commuterId, now);

        validateOrderBusinessRules(commuterId, quote, paymentMethod);

        UUID tripId = UUID.randomUUID();
        TripJdbcRepository.TripRow tripRow = new TripJdbcRepository.TripRow(
                tripId,
                quote.id(),
                commuterId,
                null,
                quote.organizationId(),
                TripStatus.SEARCHING_DRIVER,
                quote.orderType(),
                quote.carClass(),
                quote.womenOnly(),
                paymentMethod,
                quote.totalAmountMinorUnits(),
                quote.currency(),
                quote.distanceMeters(),
                0,
                quote.trafficDurationSeconds(),
                null,
                quote.trafficSource(),
                quote.routePolyline(),
                cleanComment,
                null,
                null,
                0L,
                now,
                null,
                null,
                null,
                null,
                null
        );

        try {
            tripRepo.insertTrip(tripRow);
        } catch (DataIntegrityViolationException ex) {
            throw new TulparException(
                    ErrorCode.ACTIVE_TRIP_ALREADY_EXISTS,
                    "Commuter already has an active ongoing trip."
            );
        }

        List<TripJdbcRepository.TripStopRow> stopRows = buildStopRows(tripId, quote.stops());
        tripRepo.insertStops(stopRows);
        tripRepo.insertEvent(
                tripId, "TRIP_CREATED", TripStatus.CREATED, TripStatus.SEARCHING_DRIVER,
                commuterId, "COMMUTER", null);

        TripModels.TripView view = tripAssembler.toTripView(tripRow, stopRows, commuterId);
        idempotencyRepo.save(commuterId, idempotencyKey, requestHash, 201, view);

        eventPublisher.publishEvent(new TripDomainEvents.TripCreatedEvent(tripId));
        return view;
    }

    @Transactional(readOnly = true)
    public Optional<TripModels.TripView> getActiveTrip(UUID userId) {
        return tripRepo.findActiveTripIdForUser(userId)
                .flatMap(id -> tripRepo.findTripById(id)
                        .map(t -> tripAssembler.toTripView(t, tripRepo.findStopsByTripId(id), userId)));
    }

    @Transactional(readOnly = true)
    public CursorPage<TripModels.TripSummaryView> listMyTrips(
            UUID userId, TripStatus status, String cursor, Integer limit
    ) {
        CursorPage<TripJdbcRepository.SummaryRow> page = tripRepo.listUserTrips(userId, status, cursor, limit);
        List<TripModels.TripSummaryView> mapped = page.items().stream()
                .map(r -> new TripModels.TripSummaryView(
                        r.id(), r.status(), r.orderType(), r.carClass(),
                        r.lockedFareMinorUnits(), r.currency(),
                        r.pickupAddress(), r.finalDropoffAddress(),
                        r.createdAt(), r.completedAt(),
                        ratingSnapshotPort.hasSubmittedRating(r.id(), userId)
                ))
                .toList();
        return new CursorPage<>(mapped, page.pageInfo());
    }

    @Transactional(readOnly = true)
    public TripModels.TripView getTripForParticipant(UUID tripId, UUID userId) {
        TripJdbcRepository.TripRow trip = tripRepo.findTripById(tripId)
                .orElseThrow(() -> new TulparException(ErrorCode.RESOURCE_NOT_FOUND, "Trip not found."));
        if (!userId.equals(trip.commuterId()) && !userId.equals(trip.driverId())) {
            throw new TulparException(ErrorCode.FORBIDDEN, "You are not a participant of this trip.");
        }
        return tripAssembler.toTripView(trip, tripRepo.findStopsByTripId(tripId), userId);
    }

    @Transactional
    public TripModels.TripView cancelTrip(UUID tripId, UUID actorId, String actorRole, String reason) {
        TripJdbcRepository.TripRow trip = tripRepo.findTripByIdForUpdate(tripId)
                .orElseThrow(() -> new TulparException(ErrorCode.RESOURCE_NOT_FOUND, "Trip not found."));

        if (!actorId.equals(trip.commuterId()) && !actorId.equals(trip.driverId())) {
            throw new TulparException(ErrorCode.FORBIDDEN, "Only trip participants may cancel this trip.");
        }

        TripStateMachine.assertParticipantCanCancel(
                trip.status(), trip.plannedDistanceMeters(), trip.coveredDistanceMeters());

        Instant now = timeProvider.now();
        String cleanReason = (reason != null && !reason.isBlank()) ? reason.trim() : "Cancelled by " + actorRole;

        List<TripJdbcRepository.OfferRow> cancelledOffers = tripRepo.cancelPendingOffersForTrip(tripId, now);
        tripRepo.markCancelled(tripId, trip.version(), cleanReason, actorRole, now);
        tripRepo.insertEvent(tripId, "TRIP_CANCELLED", trip.status(), TripStatus.CANCELLED, actorId, actorRole, null);

        for (TripJdbcRepository.OfferRow offer : cancelledOffers) {
            eventPublisher.publishEvent(new TripDomainEvents.DispatchOfferCancelledEvent(
                    offer.id(), tripId, offer.driverId(), "COMMUTER_CANCELLED"));
        }

        TripJdbcRepository.TripRow updated = tripRepo.findTripById(tripId).orElseThrow();
        TripModels.TripView view = tripAssembler.toTripView(updated, tripRepo.findStopsByTripId(tripId), actorId);

        eventPublisher.publishEvent(new TripDomainEvents.TripStatusChangedEvent(
                tripId, trip.status(), TripStatus.CANCELLED, updated.commuterId(), updated.driverId(),
                false, view.progressPercent(), now));
        eventPublisher.publishEvent(new TripDomainEvents.TripCancelledEvent(
                tripId, updated.commuterId(), updated.driverId(), cleanReason, now));
        return view;
    }

    @Transactional
    public TripModels.TripView transitionStatusByDriver(
            UUID tripId, UUID driverId, TripStatus targetStatus, Double lat, Double lng
    ) {
        TripJdbcRepository.TripRow trip = tripRepo.findTripByIdForUpdate(tripId)
                .orElseThrow(() -> new TulparException(ErrorCode.RESOURCE_NOT_FOUND, "Trip not found."));

        if (!driverId.equals(trip.driverId())) {
            throw new TulparException(ErrorCode.FORBIDDEN, "Only the assigned driver can update trip status.");
        }
        TripStateMachine.validateDriverTransition(trip.status(), targetStatus);
        if (lat != null && lng != null) {
            driverAvailabilityPort.updateLocation(driverId, new GeoPoint(lat, lng).requireWithinBishkek(), null, null);
        }

        Instant now = timeProvider.now();
        if (targetStatus == TripStatus.IN_PROGRESS) {
            tripRepo.markFirstStopCompleted(tripId, now);
        }

        Integer actualDuration = null;
        if (targetStatus == TripStatus.COMPLETED) {
            List<TripJdbcRepository.TripStopRow> stops = tripRepo.findStopsByTripId(tripId);
            boolean hasIncompleteMiddle = stops.stream()
                    .anyMatch(s -> s.stopType() != StopType.PICKUP
                            && s.stopType() != StopType.DROPOFF
                            && s.status() != StopStatus.COMPLETED);
            if (hasIncompleteMiddle) {
                throw new TulparException(
                        ErrorCode.INVALID_TRIP_TRANSITION,
                        "All intermediate B2B waypoints must be completed before finishing the trip."
                );
            }
            tripRepo.markAllStopsCompletedIfPending(tripId, now);
            if (trip.startedAt() != null) {
                actualDuration = (int) Math.max(0, Duration.between(trip.startedAt(), now).getSeconds());
            }
        }

        tripRepo.transitionStatus(tripId, targetStatus, trip.version(), now, actualDuration);
        tripRepo.insertEvent(tripId, "STATUS_" + targetStatus.name(), trip.status(), targetStatus, driverId, "DRIVER", null);

        TripJdbcRepository.TripRow updated = tripRepo.findTripById(tripId).orElseThrow();
        TripModels.TripView view = tripAssembler.toTripView(updated, tripRepo.findStopsByTripId(tripId), driverId);

        eventPublisher.publishEvent(new TripDomainEvents.TripStatusChangedEvent(
                tripId, trip.status(), targetStatus, updated.commuterId(), driverId,
                view.cancellationAllowed(), view.progressPercent(), now));

        if (targetStatus == TripStatus.COMPLETED) {
            eventPublisher.publishEvent(new TripDomainEvents.TripCompletedEvent(
                    tripId, updated.commuterId(), driverId, updated.organizationId(),
                    updated.paymentMethod(), updated.lockedFareMinorUnits(), now));
        }
        return view;
    }

    @Transactional
    public TripModels.TripView completeStopByDriver(UUID tripId, UUID stopId, UUID driverId) {
        TripJdbcRepository.TripRow trip = tripRepo.findTripByIdForUpdate(tripId)
                .orElseThrow(() -> new TulparException(ErrorCode.RESOURCE_NOT_FOUND, "Trip not found."));

        if (!driverId.equals(trip.driverId())) {
            throw new TulparException(ErrorCode.FORBIDDEN, "Only the assigned driver can complete stops.");
        }
        if (trip.status() != TripStatus.IN_PROGRESS || trip.orderType() != OrderType.B2B_BATCH) {
            throw new TulparException(
                    ErrorCode.INVALID_TRIP_TRANSITION,
                    "Stops can only be completed during an IN_PROGRESS B2B_BATCH trip."
            );
        }

        Instant now = timeProvider.now();
        int updated = tripRepo.markStopCompleted(tripId, stopId, now);
        if (updated == 0) {
            throw new TulparException(ErrorCode.RESOURCE_NOT_FOUND, "Trip stop not found.");
        }
        tripRepo.insertEvent(tripId, "STOP_COMPLETED", trip.status(), trip.status(), driverId, "DRIVER", null);

        TripJdbcRepository.TripRow refreshed = tripRepo.findTripById(tripId).orElseThrow();
        return tripAssembler.toTripView(refreshed, tripRepo.findStopsByTripId(tripId), driverId);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<TripAuthorizationSnapshot> findAuthorizationSnapshot(UUID tripId) {
        return tripRepo.findTripById(tripId).map(t -> new TripAuthorizationSnapshot(
                t.id(), t.commuterId(), t.driverId(), t.organizationId(),
                t.status(), t.orderType(), t.carClass(), t.paymentMethod(),
                t.lockedFareMinorUnits(), t.currency(),
                t.plannedDistanceMeters(), t.coveredDistanceMeters(), t.plannedEtaSeconds(),
                t.startedAt(), t.completedAt()
        ));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<PublicTrackSnapshot> findPublicTrackSnapshot(UUID tripId) {
        return tripRepo.findTripById(tripId).map(t -> {
            List<TripJdbcRepository.TripStopRow> stops = tripRepo.findStopsByTripId(tripId);
            TripModels.TripView view = tripAssembler.toTripView(t, stops, null);
            RouteMetrics metrics = new RouteMetrics(t.plannedDistanceMeters(), t.coveredDistanceMeters());
            int remainingEta = t.status().isTerminal() ? 0 : Math.max(60,
                    (int) Math.round(t.plannedEtaSeconds() * Math.max(0.0, 1.0 - metrics.progressPercent() / 100.0)));
            String pickupAddr = stops.isEmpty() ? null : stops.getFirst().address();
            String dropoffAddr = stops.isEmpty() ? null : stops.getLast().address();
            return new PublicTrackSnapshot(
                    t.id(),
                    t.status(),
                    view.driver() != null ? view.driver().firstName() : null,
                    view.driver() != null ? view.driver().vehicle() : null,
                    pickupAddr,
                    dropoffAddr,
                    t.status().isTerminal() || view.driver() == null ? null : view.driver().currentLocation(),
                    t.coveredDistanceMeters(),
                    t.plannedDistanceMeters(),
                    remainingEta,
                    metrics.progressPercent(),
                    t.status().isTerminal() ? null : t.routePolyline(),
                    t.completedAt()
            );
        });
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isParticipantInTrip(UUID tripId, UUID userId) {
        return tripRepo.findTripById(tripId)
                .map(t -> userId.equals(t.commuterId()) || userId.equals(t.driverId()))
                .orElse(false);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<UUID> findActiveTripIdForUser(UUID userId) {
        return tripRepo.findActiveTripIdForUser(userId);
    }

    @Override
    @Transactional(readOnly = true)
    public CursorPage<TripModels.TripSummaryView> listTrips(
            TripStatus status, OrderType orderType, Instant from, Instant to,
            String search, String cursor, Integer limit
    ) {
        CursorPage<TripJdbcRepository.SummaryRow> page =
                tripRepo.listAdminTrips(status, orderType, from, to, search, cursor, limit);
        List<TripModels.TripSummaryView> items = page.items().stream()
                .map(r -> new TripModels.TripSummaryView(
                        r.id(), r.status(), r.orderType(), r.carClass(),
                        r.lockedFareMinorUnits(), r.currency(),
                        r.pickupAddress(), r.finalDropoffAddress(),
                        r.createdAt(), r.completedAt(), false))
                .toList();
        return new CursorPage<>(items, page.pageInfo());
    }

    @Override
    @Transactional(readOnly = true)
    public TripAdminDetail getTripDetail(UUID tripId) {
        TripJdbcRepository.TripRow trip = tripRepo.findTripById(tripId)
                .orElseThrow(() -> new TulparException(ErrorCode.RESOURCE_NOT_FOUND, "Trip not found."));
        TripModels.TripView view = tripAssembler.toTripView(trip, tripRepo.findStopsByTripId(tripId), null);
        return new TripAdminDetail(
                view,
                tripRepo.findEventsByTripId(tripId),
                paymentSnapshotPort.findDetailByTripId(tripId).orElse(null),
                ratingSnapshotPort.findRatingsByTripId(tripId),
                ratingSnapshotPort.findComplaintsByTripId(tripId)
        );
    }

    @Override
    @Transactional
    public TripModels.TripView forceCancelTrip(UUID tripId, UUID staffId, String staffRole, String reason) {
        if (reason == null || reason.trim().length() < 10) {
            throw new TulparException(
                    ErrorCode.VALIDATION_ERROR,
                    "Force-cancel reason must be at least 10 characters.",
                    List.of(new FieldValidationError("reason", "MIN_LENGTH", "Minimum 10 characters required"))
            );
        }
        TripJdbcRepository.TripRow trip = tripRepo.findTripByIdForUpdate(tripId)
                .orElseThrow(() -> new TulparException(ErrorCode.RESOURCE_NOT_FOUND, "Trip not found."));

        TripStateMachine.assertStaffCanForceCancel(trip.status());
        Instant now = timeProvider.now();
        String cleanReason = reason.trim();

        List<TripJdbcRepository.OfferRow> cancelledOffers = tripRepo.cancelPendingOffersForTrip(tripId, now);
        tripRepo.markCancelled(tripId, trip.version(), cleanReason, staffRole, now);
        tripRepo.insertEvent(tripId, "FORCE_CANCELLED", trip.status(), TripStatus.CANCELLED, staffId, staffRole, null);

        for (TripJdbcRepository.OfferRow offer : cancelledOffers) {
            eventPublisher.publishEvent(new TripDomainEvents.DispatchOfferCancelledEvent(
                    offer.id(), tripId, offer.driverId(), "COMMUTER_CANCELLED"));
        }

        TripJdbcRepository.TripRow updated = tripRepo.findTripById(tripId).orElseThrow();
        TripModels.TripView view = tripAssembler.toTripView(updated, tripRepo.findStopsByTripId(tripId), null);

        eventPublisher.publishEvent(new TripDomainEvents.TripStatusChangedEvent(
                tripId, trip.status(), TripStatus.CANCELLED, updated.commuterId(), updated.driverId(),
                false, view.progressPercent(), now));
        eventPublisher.publishEvent(new TripDomainEvents.TripCancelledEvent(
                tripId, updated.commuterId(), updated.driverId(), cleanReason, now));
        return view;
    }

    private void validateOrderBusinessRules(
            UUID commuterId,
            PricingQuotePort.LockedQuoteSnapshot quote,
            PaymentMethod paymentMethod
    ) {
        if (quote.womenOnly()) {
            var user = userQueryPort.findById(commuterId)
                    .orElseThrow(() -> new TulparException(ErrorCode.RESOURCE_NOT_FOUND, "Commuter not found."));
            if (!user.isWomenOptionEligible()) {
                throw new TulparException(
                        ErrorCode.WOMEN_OPTION_NOT_ELIGIBLE,
                        "WOMEN safety option requires a female commuter account."
                );
            }
        }
        if (quote.orderType() == OrderType.B2B_BATCH) {
            if (paymentMethod != PaymentMethod.ORGANIZATION_INVOICE) {
                throw new TulparException(
                        ErrorCode.VALIDATION_ERROR,
                        "B2B_BATCH trips require paymentMethod ORGANIZATION_INVOICE."
                );
            }
            if (quote.organizationId() == null
                    || !organizationQueryPort.isActiveMember(commuterId, quote.organizationId())) {
                throw new TulparException(
                        ErrorCode.B2B_ORG_MEMBERSHIP_REQUIRED,
                        "Active B2B organization membership is required."
                );
            }
        } else if (paymentMethod == PaymentMethod.ORGANIZATION_INVOICE) {
            throw new TulparException(
                    ErrorCode.VALIDATION_ERROR,
                    "ORGANIZATION_INVOICE payment is restricted to B2B_BATCH orders."
            );
        }
    }

    private List<TripJdbcRepository.TripStopRow> buildStopRows(
            UUID tripId,
            List<PricingQuotePort.QuoteStopSnapshot> quoteStops
    ) {
        List<TripJdbcRepository.TripStopRow> rows = new ArrayList<>(quoteStops.size());
        for (PricingQuotePort.QuoteStopSnapshot s : quoteStops) {
            String instructions = null;
            if (s.entryPointId() != null) {
                instructions = entryPointPort.findActiveById(s.entryPointId())
                        .map(EntryPointQueryPort.EntryPointSnapshot::driverInstructionsEn)
                        .orElse(null);
            }
            rows.add(new TripJdbcRepository.TripStopRow(
                    UUID.randomUUID(),
                    tripId,
                    s.sequence(),
                    s.type(),
                    StopStatus.PENDING,
                    s.lat(),
                    s.lng(),
                    s.address(),
                    s.entryPointId(),
                    s.barrierCodeSnapshot(),
                    instructions,
                    null,
                    null,
                    null
            ));
        }
        return rows;
    }
}
