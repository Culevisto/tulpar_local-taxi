package kg.tulpar.trip.application;

import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.GeoPoint;
import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.common.domain.enums.OrderType;
import kg.tulpar.common.domain.enums.StopStatus;
import kg.tulpar.common.domain.enums.StopType;
import kg.tulpar.common.domain.enums.TripStatus;
import kg.tulpar.driver.domain.DriverAvailabilityPort;
import kg.tulpar.trip.domain.TripModels;
import kg.tulpar.trip.domain.TripStateMachine;
import kg.tulpar.trip.domain.events.TripDomainEvents;
import kg.tulpar.trip.infrastructure.persistence.TripJdbcRepository;
import kg.tulpar.trip.infrastructure.persistence.TripStopJdbcRepository;
import kg.tulpar.trip.infrastructure.persistence.TripTelemetryJdbcRepository;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class TripProgressionService {

    private final TripJdbcRepository tripRepo;
    private final TripStopJdbcRepository stopRepo;
    private final TripTelemetryJdbcRepository telemetryRepo;
    private final DriverAvailabilityPort driverAvailabilityPort;
    private final TripAssembler tripAssembler;
    private final ApplicationEventPublisher eventPublisher;
    private final TimeProvider timeProvider;

    public TripProgressionService(
            TripJdbcRepository tripRepo,
            TripStopJdbcRepository stopRepo,
            TripTelemetryJdbcRepository telemetryRepo,
            DriverAvailabilityPort driverAvailabilityPort,
            TripAssembler tripAssembler,
            ApplicationEventPublisher eventPublisher,
            TimeProvider timeProvider
    ) {
        this.tripRepo = tripRepo;
        this.stopRepo = stopRepo;
        this.telemetryRepo = telemetryRepo;
        this.driverAvailabilityPort = driverAvailabilityPort;
        this.tripAssembler = tripAssembler;
        this.eventPublisher = eventPublisher;
        this.timeProvider = timeProvider;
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
        requireVerifiedActiveDriver(driverId);

        TripStateMachine.validateDriverTransition(trip.status(), targetStatus);
        if (lat != null && lng != null) {
            driverAvailabilityPort.updateLocation(driverId, new GeoPoint(lat, lng).requireWithinBishkek(), null, null);
        }

        Instant now = timeProvider.now();
        if (targetStatus == TripStatus.IN_PROGRESS) {
            stopRepo.markFirstStopCompleted(tripId, now);
        }

        Integer actualDuration = null;
        if (targetStatus == TripStatus.COMPLETED) {
            List<TripStopJdbcRepository.TripStopRow> stops = stopRepo.findStopsByTripId(tripId);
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
            stopRepo.markAllStopsCompletedIfPending(tripId, now);
            if (trip.startedAt() != null) {
                actualDuration = (int) Math.max(0, Duration.between(trip.startedAt(), now).getSeconds());
            }
        }

        tripRepo.transitionStatus(tripId, targetStatus, trip.version(), now, actualDuration);
        telemetryRepo.insertEvent(tripId, "STATUS_" + targetStatus.name(), trip.status(), targetStatus, driverId, "DRIVER", null);

        TripJdbcRepository.TripRow updated = tripRepo.findTripById(tripId).orElseThrow();
        TripModels.TripView view = tripAssembler.toTripView(updated, stopRepo.findStopsByTripId(tripId), driverId);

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
        requireVerifiedActiveDriver(driverId);

        if (trip.status() != TripStatus.IN_PROGRESS || trip.orderType() != OrderType.B2B_BATCH) {
            throw new TulparException(
                    ErrorCode.INVALID_TRIP_TRANSITION,
                    "Stops can only be completed during an IN_PROGRESS B2B_BATCH trip."
            );
        }

        Instant now = timeProvider.now();
        int updated = stopRepo.markStopCompleted(tripId, stopId, now);
        if (updated == 0) {
            throw new TulparException(ErrorCode.RESOURCE_NOT_FOUND, "Trip stop not found.");
        }
        telemetryRepo.insertEvent(tripId, "STOP_COMPLETED", trip.status(), trip.status(), driverId, "DRIVER", null);

        TripJdbcRepository.TripRow refreshed = tripRepo.findTripById(tripId).orElseThrow();
        return tripAssembler.toTripView(refreshed, stopRepo.findStopsByTripId(tripId), driverId);
    }

    private void requireVerifiedActiveDriver(UUID driverId) {
        if (!driverAvailabilityPort.isVerifiedActive(driverId)) {
            throw new TulparException(
                    ErrorCode.DRIVER_NOT_VERIFIED,
                    "Driver account must be ACTIVE and VERIFIED to progress this trip."
            );
        }
    }
}
