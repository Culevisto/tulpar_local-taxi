package kg.tulpar.trip.application;

import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.RouteMetrics;
import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.common.domain.enums.TripStatus;
import kg.tulpar.common.infrastructure.persistence.IdempotencyJdbcStore;
import kg.tulpar.driver.domain.DriverAvailabilityPort;
import kg.tulpar.trip.domain.TripModels;
import kg.tulpar.trip.domain.events.TripDomainEvents;
import kg.tulpar.trip.infrastructure.persistence.DispatchOfferJdbcRepository;
import kg.tulpar.trip.infrastructure.persistence.TripJdbcRepository;
import kg.tulpar.trip.infrastructure.persistence.TripStopJdbcRepository;
import kg.tulpar.trip.infrastructure.persistence.TripTelemetryJdbcRepository;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
public class DispatchOfferResponseService {

    private final TripJdbcRepository tripRepo;
    private final TripStopJdbcRepository stopRepo;
    private final DispatchOfferJdbcRepository offerRepo;
    private final TripTelemetryJdbcRepository telemetryRepo;
    private final IdempotencyJdbcStore idempotencyStore;
    private final DriverAvailabilityPort driverAvailabilityPort;
    private final TripAssembler tripAssembler;
    private final DispatchOfferDispatcher offerDispatcher;
    private final ApplicationEventPublisher eventPublisher;
    private final TimeProvider timeProvider;

    public DispatchOfferResponseService(
            TripJdbcRepository tripRepo,
            TripStopJdbcRepository stopRepo,
            DispatchOfferJdbcRepository offerRepo,
            TripTelemetryJdbcRepository telemetryRepo,
            IdempotencyJdbcStore idempotencyStore,
            DriverAvailabilityPort driverAvailabilityPort,
            TripAssembler tripAssembler,
            DispatchOfferDispatcher offerDispatcher,
            ApplicationEventPublisher eventPublisher,
            TimeProvider timeProvider
    ) {
        this.tripRepo = tripRepo;
        this.stopRepo = stopRepo;
        this.offerRepo = offerRepo;
        this.telemetryRepo = telemetryRepo;
        this.idempotencyStore = idempotencyStore;
        this.driverAvailabilityPort = driverAvailabilityPort;
        this.tripAssembler = tripAssembler;
        this.offerDispatcher = offerDispatcher;
        this.eventPublisher = eventPublisher;
        this.timeProvider = timeProvider;
    }

    @Transactional
    public TripModels.TripView acceptOffer(
            UUID tripId,
            UUID offerId,
            UUID driverId,
            String rawIdempotencyKey
    ) {
        UUID key = IdempotencyJdbcStore.parseKey(rawIdempotencyKey);
        String requestHash = IdempotencyJdbcStore.sha256Hex("ACCEPT:" + tripId + ":" + offerId);

        Optional<IdempotencyJdbcStore.StoredRecord> cached =
                idempotencyStore.findExistingForUpdate(driverId, key, requestHash);
        if (cached.isPresent()) {
            return idempotencyStore.deserialize(cached.get().responseBodyJson(), TripModels.TripView.class);
        }

        if (!driverAvailabilityPort.isOnlineVerified(driverId)) {
            throw new TulparException(
                    ErrorCode.DRIVER_NOT_VERIFIED,
                    "Driver must be online and verified to accept a dispatch offer."
            );
        }

        // Strict lock order: trips FOR UPDATE -> dispatch_offers FOR UPDATE
        TripJdbcRepository.TripRow trip = tripRepo.findTripByIdForUpdate(tripId)
                .orElseThrow(() -> new TulparException(ErrorCode.RESOURCE_NOT_FOUND, "Trip not found."));
        DispatchOfferJdbcRepository.OfferRow offer = offerRepo.findOfferByIdForUpdate(tripId, offerId)
                .orElseThrow(() -> new TulparException(ErrorCode.OFFER_EXPIRED_OR_TAKEN, "Dispatch offer not found."));

        Instant now = timeProvider.now();
        if (trip.status() != TripStatus.SEARCHING_DRIVER
                || !offer.driverId().equals(driverId)
                || !"PENDING".equals(offer.status())
                || !offer.expiresAt().isAfter(now)) {
            throw new TulparException(
                    ErrorCode.OFFER_EXPIRED_OR_TAKEN,
                    "Dispatch offer has expired or has already been claimed."
            );
        }

        offerRepo.updateOfferStatus(offerId, "ACCEPTED", now);
        try {
            tripRepo.assignDriver(tripId, driverId, trip.version(), now);
        } catch (DataIntegrityViolationException ex) {
            throw new TulparException(
                    ErrorCode.ACTIVE_TRIP_ALREADY_EXISTS,
                    "Driver already has another active trip."
            );
        }

        telemetryRepo.insertEvent(
                tripId, "DRIVER_ASSIGNED", TripStatus.SEARCHING_DRIVER, TripStatus.DRIVER_ASSIGNED,
                driverId, "DRIVER", null);

        TripJdbcRepository.TripRow updatedTrip = tripRepo.findTripById(tripId).orElseThrow();
        List<TripStopJdbcRepository.TripStopRow> stops = stopRepo.findStopsByTripId(tripId);
        TripModels.TripView view = tripAssembler.toTripView(updatedTrip, stops, driverId);
        idempotencyStore.save(driverId, key, requestHash, 200, view);

        RouteMetrics metrics = new RouteMetrics(updatedTrip.plannedDistanceMeters(), updatedTrip.coveredDistanceMeters());
        eventPublisher.publishEvent(new TripDomainEvents.TripAssignedEvent(
                tripId, updatedTrip.commuterId(), driverId, now
        ));
        eventPublisher.publishEvent(new TripDomainEvents.TripStatusChangedEvent(
                tripId, TripStatus.SEARCHING_DRIVER, TripStatus.DRIVER_ASSIGNED,
                updatedTrip.commuterId(), driverId, true, metrics.progressPercent(), now
        ));
        return view;
    }

    @Transactional
    public void declineOffer(UUID tripId, UUID offerId, UUID driverId, String reason) {
        TripJdbcRepository.TripRow trip = tripRepo.findTripByIdForUpdate(tripId)
                .orElseThrow(() -> new TulparException(ErrorCode.RESOURCE_NOT_FOUND, "Trip not found."));
        DispatchOfferJdbcRepository.OfferRow offer = offerRepo.findOfferByIdForUpdate(tripId, offerId)
                .orElseThrow(() -> new TulparException(ErrorCode.OFFER_EXPIRED_OR_TAKEN, "Dispatch offer not found."));

        Instant now = timeProvider.now();
        if (!offer.driverId().equals(driverId) || !"PENDING".equals(offer.status())) {
            throw new TulparException(ErrorCode.OFFER_EXPIRED_OR_TAKEN, "Dispatch offer is no longer pending.");
        }

        offerRepo.updateOfferStatus(offerId, "DECLINED", now);
        telemetryRepo.insertEvent(tripId, "OFFER_DECLINED", trip.status(), trip.status(), driverId, "DRIVER", null);

        if (trip.status() == TripStatus.SEARCHING_DRIVER) {
            offerDispatcher.advanceDispatchLocked(trip, now);
        }
    }
}
