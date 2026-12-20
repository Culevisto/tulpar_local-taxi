package kg.tulpar.trip.application;

import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.FieldValidationError;
import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.common.domain.enums.TripStatus;
import kg.tulpar.trip.domain.TripModels;
import kg.tulpar.trip.domain.TripStateMachine;
import kg.tulpar.trip.domain.events.TripDomainEvents;
import kg.tulpar.trip.infrastructure.persistence.DispatchOfferJdbcRepository;
import kg.tulpar.trip.infrastructure.persistence.TripJdbcRepository;
import kg.tulpar.trip.infrastructure.persistence.TripStopJdbcRepository;
import kg.tulpar.trip.infrastructure.persistence.TripTelemetryJdbcRepository;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class TripCancellationService {

    private final TripJdbcRepository tripRepo;
    private final TripStopJdbcRepository stopRepo;
    private final DispatchOfferJdbcRepository offerRepo;
    private final TripTelemetryJdbcRepository telemetryRepo;
    private final TripAssembler tripAssembler;
    private final ApplicationEventPublisher eventPublisher;
    private final TimeProvider timeProvider;

    public TripCancellationService(
            TripJdbcRepository tripRepo,
            TripStopJdbcRepository stopRepo,
            DispatchOfferJdbcRepository offerRepo,
            TripTelemetryJdbcRepository telemetryRepo,
            TripAssembler tripAssembler,
            ApplicationEventPublisher eventPublisher,
            TimeProvider timeProvider
    ) {
        this.tripRepo = tripRepo;
        this.stopRepo = stopRepo;
        this.offerRepo = offerRepo;
        this.telemetryRepo = telemetryRepo;
        this.tripAssembler = tripAssembler;
        this.eventPublisher = eventPublisher;
        this.timeProvider = timeProvider;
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

        String cleanReason = (reason != null && !reason.isBlank()) ? reason.trim() : "Cancelled by " + actorRole;
        String offerCancelReason = "DRIVER".equalsIgnoreCase(actorRole) ? "DRIVER_CANCELLED" : "COMMUTER_CANCELLED";
        return executeCancellation(trip, actorId, actorRole, actorId, "TRIP_CANCELLED", cleanReason, offerCancelReason);
    }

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
        String offerCancelReason = "FORCE_CANCELLED_BY_" + staffRole;
        return executeCancellation(
                trip, staffId, staffRole, null, "FORCE_CANCELLED", reason.trim(), offerCancelReason);
    }

    private TripModels.TripView executeCancellation(
            TripJdbcRepository.TripRow trip,
            UUID actorId,
            String actorRole,
            UUID viewerUserId,
            String eventType,
            String cancelReason,
            String offerCancelReason
    ) {
        UUID tripId = trip.id();
        Instant now = timeProvider.now();

        List<DispatchOfferJdbcRepository.OfferRow> cancelledOffers = offerRepo.cancelPendingOffersForTrip(tripId, now);
        tripRepo.markCancelled(tripId, trip.version(), cancelReason, actorRole, now);
        telemetryRepo.insertEvent(tripId, eventType, trip.status(), TripStatus.CANCELLED, actorId, actorRole, null);

        for (DispatchOfferJdbcRepository.OfferRow offer : cancelledOffers) {
            eventPublisher.publishEvent(new TripDomainEvents.DispatchOfferCancelledEvent(
                    offer.id(), tripId, offer.driverId(), offerCancelReason));
        }

        TripJdbcRepository.TripRow updated = tripRepo.findTripById(tripId).orElseThrow();
        TripModels.TripView view = tripAssembler.toTripView(updated, stopRepo.findStopsByTripId(tripId), viewerUserId);

        eventPublisher.publishEvent(new TripDomainEvents.TripStatusChangedEvent(
                tripId, trip.status(), TripStatus.CANCELLED, updated.commuterId(), updated.driverId(),
                false, view.progressPercent(), now));
        eventPublisher.publishEvent(new TripDomainEvents.TripCancelledEvent(
                tripId, updated.commuterId(), updated.driverId(), cancelReason, now));
        return view;
    }
}
