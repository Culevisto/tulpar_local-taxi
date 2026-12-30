package kg.tulpar.trip.application;

import kg.tulpar.common.domain.GeoPoint;
import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.common.domain.enums.TripStatus;
import kg.tulpar.driver.domain.DriverDispatchQueryPort;
import kg.tulpar.trip.domain.DispatchSettingsPort;
import kg.tulpar.trip.domain.events.TripDomainEvents;
import kg.tulpar.trip.infrastructure.persistence.DispatchOfferJdbcRepository;
import kg.tulpar.trip.infrastructure.persistence.TripJdbcRepository;
import kg.tulpar.trip.infrastructure.persistence.TripStopJdbcRepository;
import kg.tulpar.trip.infrastructure.persistence.TripTelemetryJdbcRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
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
public class DispatchOfferDispatcher {

    private static final Logger log = LoggerFactory.getLogger(DispatchOfferDispatcher.class);
    private static final int DISPATCH_RADIUS_METERS = 5000;
    private static final int MAX_CANDIDATE_ATTEMPTS = 5;
    private static final double ASSUMED_CITY_SPEED_MPS = 8.0;

    private final TripJdbcRepository tripRepo;
    private final TripStopJdbcRepository stopRepo;
    private final DispatchOfferJdbcRepository offerRepo;
    private final TripTelemetryJdbcRepository telemetryRepo;
    private final DriverDispatchQueryPort driverDispatchPort;
    private final DispatchSettingsPort dispatchSettingsPort;
    private final ApplicationEventPublisher eventPublisher;
    private final TimeProvider timeProvider;

    public DispatchOfferDispatcher(
            TripJdbcRepository tripRepo,
            TripStopJdbcRepository stopRepo,
            DispatchOfferJdbcRepository offerRepo,
            TripTelemetryJdbcRepository telemetryRepo,
            DriverDispatchQueryPort driverDispatchPort,
            DispatchSettingsPort dispatchSettingsPort,
            ApplicationEventPublisher eventPublisher,
            TimeProvider timeProvider
    ) {
        this.tripRepo = tripRepo;
        this.stopRepo = stopRepo;
        this.offerRepo = offerRepo;
        this.telemetryRepo = telemetryRepo;
        this.driverDispatchPort = driverDispatchPort;
        this.dispatchSettingsPort = dispatchSettingsPort;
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
        if (trip == null || trip.status() != TripStatus.SEARCHING_DRIVER || offerRepo.hasPendingOfferForTrip(tripId)) {
            return;
        }
        advanceDispatchLocked(trip, timeProvider.now());
    }

    public void advanceDispatchLocked(TripJdbcRepository.TripRow trip, Instant now) {
        List<TripStopJdbcRepository.TripStopRow> stops = stopRepo.findStopsByTripId(trip.id());
        if (stops.isEmpty()) {
            return;
        }
        TripStopJdbcRepository.TripStopRow pickupStop = stops.getFirst();
        GeoPoint pickup = new GeoPoint(pickupStop.lat(), pickupStop.lng());

        Set<UUID> excluded = new HashSet<>(offerRepo.findExcludedDriversForTrip(trip.id()));
        int timeoutSeconds = Math.max(5, dispatchSettingsPort.dispatchOfferTimeoutSeconds());

        for (int attempt = 0; attempt < MAX_CANDIDATE_ATTEMPTS; attempt++) {
            Optional<DriverDispatchQueryPort.CandidateDriver> candidateOpt = driverDispatchPort.findNearestCandidate(
                    pickup, trip.carClass(), trip.womenOnly(), excluded, DISPATCH_RADIUS_METERS);
            if (candidateOpt.isEmpty()) {
                markNoDriverFoundLocked(trip, now);
                return;
            }

            DriverDispatchQueryPort.CandidateDriver candidate = candidateOpt.get();
            UUID offerId = UUID.randomUUID();
            int seqNo = offerRepo.nextOfferSequence(trip.id());
            Instant expiresAt = now.plusSeconds(timeoutSeconds);

            boolean inserted = offerRepo.insertPendingOfferIfNoConflict(
                    offerId, trip.id(), candidate.driverId(), seqNo, expiresAt, now);
            if (!inserted) {
                // Driver raced into another pending offer on ux_offers_pending_driver; exclude and retry safely.
                excluded.add(candidate.driverId());
                continue;
            }

            telemetryRepo.insertEvent(
                    trip.id(), "OFFER_ISSUED", TripStatus.SEARCHING_DRIVER, TripStatus.SEARCHING_DRIVER,
                    candidate.driverId(), "SYSTEM", null);

            TripStopJdbcRepository.TripStopRow dropoffStop = stops.getLast();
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
                    dropoffStop.address(),
                    stops.size(),
                    expiresAt
            ));
            return;
        }

        // Exhausted max concurrent conflict retries without issuing an offer; never leave trip stranded.
        markNoDriverFoundLocked(trip, now);
    }

    private void markNoDriverFoundLocked(TripJdbcRepository.TripRow trip, Instant now) {
        tripRepo.markNoDriverFound(trip.id(), trip.version());
        telemetryRepo.insertEvent(
                trip.id(), "NO_DRIVER_FOUND", TripStatus.SEARCHING_DRIVER, TripStatus.NO_DRIVER_FOUND,
                null, "SYSTEM", null);
        eventPublisher.publishEvent(new TripDomainEvents.TripStatusChangedEvent(
                trip.id(), TripStatus.SEARCHING_DRIVER, TripStatus.NO_DRIVER_FOUND,
                trip.commuterId(), null, false, 0.0, now));
    }
}
