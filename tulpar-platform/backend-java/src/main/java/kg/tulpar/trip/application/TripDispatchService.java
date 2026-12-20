package kg.tulpar.trip.application;

import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.GeoPoint;
import kg.tulpar.common.domain.RouteMetrics;
import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.common.domain.enums.TripStatus;
import kg.tulpar.driver.domain.DriverAvailabilityPort;
import kg.tulpar.driver.domain.DriverDispatchQueryPort;
import kg.tulpar.trip.domain.DispatchSettingsPort;
import kg.tulpar.trip.domain.TripModels;
import kg.tulpar.trip.domain.events.TripDomainEvents;
import kg.tulpar.trip.infrastructure.persistence.IdempotencyJdbcRepository;
import kg.tulpar.trip.infrastructure.persistence.TripJdbcRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Service
public class TripDispatchService {

    private static final Logger log = LoggerFactory.getLogger(TripDispatchService.class);
    private static final int DISPATCH_RADIUS_METERS = 5000;
    private static final double ASSUMED_CITY_SPEED_MPS = 7.5;
    private static final int MAX_CANDIDATE_ATTEMPTS = 15;

    private final TripJdbcRepository tripRepo;
    private final IdempotencyJdbcRepository idempotencyRepo;
    private final DriverDispatchQueryPort driverDispatchPort;
    private final DriverAvailabilityPort driverAvailabilityPort;
    private final DispatchSettingsPort dispatchSettingsPort;
    private final TripAssembler tripAssembler;
    private final ApplicationEventPublisher eventPublisher;
    private final TimeProvider timeProvider;

    public TripDispatchService(
            TripJdbcRepository tripRepo,
            IdempotencyJdbcRepository idempotencyRepo,
            DriverDispatchQueryPort driverDispatchPort,
            DriverAvailabilityPort driverAvailabilityPort,
            DispatchSettingsPort dispatchSettingsPort,
            TripAssembler tripAssembler,
            ApplicationEventPublisher eventPublisher,
            TimeProvider timeProvider
    ) {
        this.tripRepo = tripRepo;
        this.idempotencyRepo = idempotencyRepo;
        this.driverDispatchPort = driverDispatchPort;
        this.driverAvailabilityPort = driverAvailabilityPort;
        this.dispatchSettingsPort = dispatchSettingsPort;
        this.tripAssembler = tripAssembler;
        this.eventPublisher = eventPublisher;
        this.timeProvider = timeProvider;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void onTripCreated(TripDomainEvents.TripCreatedEvent event) {
        try {
            dispatchNextOffer(event.tripId());
        } catch (RuntimeException ex) {
            log.error("Initial dispatch failed for trip {}: {}", event.tripId(), ex.getMessage(), ex);
        }
    }

    @Transactional
    public void dispatchNextOffer(UUID tripId) {
        TripJdbcRepository.TripRow trip = tripRepo.findTripByIdForUpdate(tripId).orElse(null);
        if (trip == null || trip.status() != TripStatus.SEARCHING_DRIVER || tripRepo.hasPendingOfferForTrip(tripId)) {
            return;
        }
        advanceDispatchLocked(trip, timeProvider.now());
    }

    @Transactional
    public TripModels.TripView acceptOffer(
            UUID tripId,
            UUID offerId,
            UUID driverId,
            String rawIdempotencyKey
    ) {
        UUID key = IdempotencyJdbcRepository.parseKey(rawIdempotencyKey);
        String requestHash = IdempotencyJdbcRepository.sha256Hex("ACCEPT:" + tripId + ":" + offerId);

        Optional<IdempotencyJdbcRepository.StoredIdempotencyRecord> cached =
                idempotencyRepo.findExistingForUpdate(driverId, key, requestHash);
        if (cached.isPresent()) {
            return idempotencyRepo.deserialize(cached.get().responseBodyJson(), TripModels.TripView.class);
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
        TripJdbcRepository.OfferRow offer = tripRepo.findOfferByIdForUpdate(tripId, offerId)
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

        tripRepo.updateOfferStatus(offerId, "ACCEPTED", now);
        try {
            tripRepo.assignDriver(tripId, driverId, trip.version(), now);
        } catch (DataIntegrityViolationException ex) {
            throw new TulparException(
                    ErrorCode.ACTIVE_TRIP_ALREADY_EXISTS,
                    "Driver already has another active trip."
            );
        }

        tripRepo.insertEvent(
                tripId, "DRIVER_ASSIGNED", TripStatus.SEARCHING_DRIVER, TripStatus.DRIVER_ASSIGNED,
                driverId, "DRIVER", null);

        TripJdbcRepository.TripRow updatedTrip = tripRepo.findTripById(tripId).orElseThrow();
        List<TripJdbcRepository.TripStopRow> stops = tripRepo.findStopsByTripId(tripId);
        TripModels.TripView view = tripAssembler.toTripView(updatedTrip, stops, driverId);
        idempotencyRepo.save(driverId, key, requestHash, 200, view);

        RouteMetrics metrics = new RouteMetrics(updatedTrip.plannedDistanceMeters(), updatedTrip.coveredDistanceMeters());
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
        TripJdbcRepository.OfferRow offer = tripRepo.findOfferByIdForUpdate(tripId, offerId)
                .orElseThrow(() -> new TulparException(ErrorCode.OFFER_EXPIRED_OR_TAKEN, "Dispatch offer not found."));

        Instant now = timeProvider.now();
        if (!offer.driverId().equals(driverId) || !"PENDING".equals(offer.status())) {
            throw new TulparException(ErrorCode.OFFER_EXPIRED_OR_TAKEN, "Dispatch offer is no longer pending.");
        }

        tripRepo.updateOfferStatus(offerId, "DECLINED", now);
        tripRepo.insertEvent(tripId, "OFFER_DECLINED", trip.status(), trip.status(), driverId, "DRIVER", null);

        if (trip.status() == TripStatus.SEARCHING_DRIVER) {
            advanceDispatchLocked(trip, now);
        }
    }

    @Scheduled(fixedDelay = 1000)
    public void scanAndExpireTimedOutOffers() {
        List<TripJdbcRepository.OfferRow> expired = tripRepo.findExpiredPendingOffers(timeProvider.now(), 25);
        for (TripJdbcRepository.OfferRow row : expired) {
            try {
                expireOfferAndAdvance(row.tripId(), row.id());
            } catch (RuntimeException ex) {
                log.warn("Error expiring offer {} on trip {}: {}", row.id(), row.tripId(), ex.getMessage());
            }
        }
    }

    @Transactional
    public void expireOfferAndAdvance(UUID tripId, UUID offerId) {
        TripJdbcRepository.TripRow trip = tripRepo.findTripByIdForUpdate(tripId).orElse(null);
        TripJdbcRepository.OfferRow offer = tripRepo.findOfferByIdForUpdate(tripId, offerId).orElse(null);
        if (trip == null || offer == null || !"PENDING".equals(offer.status())) {
            return;
        }
        Instant now = timeProvider.now();
        if (offer.expiresAt().isAfter(now)) {
            return;
        }
        tripRepo.updateOfferStatus(offerId, "EXPIRED", now);
        tripRepo.insertEvent(tripId, "OFFER_EXPIRED", trip.status(), trip.status(), offer.driverId(), "SYSTEM", null);
        eventPublisher.publishEvent(new TripDomainEvents.DispatchOfferCancelledEvent(
                offerId, tripId, offer.driverId(), "TIMEOUT"));

        if (trip.status() == TripStatus.SEARCHING_DRIVER) {
            advanceDispatchLocked(trip, now);
        }
    }

    private void advanceDispatchLocked(TripJdbcRepository.TripRow trip, Instant now) {
        List<TripJdbcRepository.TripStopRow> stops = tripRepo.findStopsByTripId(trip.id());
        if (stops.isEmpty()) {
            return;
        }
        TripJdbcRepository.TripStopRow pickupStop = stops.getFirst();
        GeoPoint pickup = new GeoPoint(pickupStop.lat(), pickupStop.lng());

        Set<UUID> excluded = new HashSet<>(tripRepo.findExcludedDriversForTrip(trip.id()));
        int timeoutSeconds = Math.max(5, dispatchSettingsPort.dispatchOfferTimeoutSeconds());

        for (int attempt = 0; attempt < MAX_CANDIDATE_ATTEMPTS; attempt++) {
            Optional<DriverDispatchQueryPort.CandidateDriver> candidateOpt = driverDispatchPort.findNearestCandidate(
                    pickup, trip.carClass(), trip.womenOnly(), excluded, DISPATCH_RADIUS_METERS);
            if (candidateOpt.isEmpty()) {
                tripRepo.markNoDriverFound(trip.id(), trip.version());
                tripRepo.insertEvent(
                        trip.id(), "NO_DRIVER_FOUND", TripStatus.SEARCHING_DRIVER, TripStatus.NO_DRIVER_FOUND,
                        null, "SYSTEM", null);
                eventPublisher.publishEvent(new TripDomainEvents.TripStatusChangedEvent(
                        trip.id(), TripStatus.SEARCHING_DRIVER, TripStatus.NO_DRIVER_FOUND,
                        trip.commuterId(), null, false, 0.0, now));
                return;
            }

            DriverDispatchQueryPort.CandidateDriver candidate = candidateOpt.get();
            UUID offerId = UUID.randomUUID();
            int seqNo = tripRepo.nextOfferSequence(trip.id());
            Instant expiresAt = now.plusSeconds(timeoutSeconds);

            try {
                tripRepo.insertPendingOffer(offerId, trip.id(), candidate.driverId(), seqNo, expiresAt, now);
            } catch (DataIntegrityViolationException ex) {
                // Driver raced into another pending offer on ux_offers_pending_driver; skip and continue
                excluded.add(candidate.driverId());
                continue;
            }

            tripRepo.insertEvent(
                    trip.id(), "OFFER_ISSUED", TripStatus.SEARCHING_DRIVER, TripStatus.SEARCHING_DRIVER,
                    candidate.driverId(), "SYSTEM", null);

            int pickupEta = Math.max(60, (int) Math.round(candidate.distanceMeters() / ASSUMED_CITY_SPEED_MPS));
            eventPublisher.publishEvent(new TripDomainEvents.DispatchOfferIssuedEvent(
                    offerId,
                    trip.id(),
                    candidate.driverId(),
                    trip.orderType(),
                    trip.carClass(),
                    trip.womenOnly(),
                    trip.lockedFareMinorUnits(),
                    trip.currency(),
                    candidate.distanceMeters(),
                    pickupEta,
                    trip.plannedDistanceMeters(),
                    pickupStop.address(),
                    pickupStop.barrierCodeSnapshot(),
                    pickupStop.lat(),
                    pickupStop.lng(),
                    stops.size(),
                    expiresAt
            ));
            return;
        }
    }
}
