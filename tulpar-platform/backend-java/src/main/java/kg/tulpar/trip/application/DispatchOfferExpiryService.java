package kg.tulpar.trip.application;

import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.common.domain.enums.TripStatus;
import kg.tulpar.trip.domain.events.TripDomainEvents;
import kg.tulpar.trip.infrastructure.persistence.DispatchOfferJdbcRepository;
import kg.tulpar.trip.infrastructure.persistence.TripJdbcRepository;
import kg.tulpar.trip.infrastructure.persistence.TripTelemetryJdbcRepository;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

@Service
public class DispatchOfferExpiryService {

    private final TripJdbcRepository tripRepo;
    private final DispatchOfferJdbcRepository offerRepo;
    private final TripTelemetryJdbcRepository telemetryRepo;
    private final DispatchOfferDispatcher offerDispatcher;
    private final ApplicationEventPublisher eventPublisher;
    private final TimeProvider timeProvider;

    public DispatchOfferExpiryService(
            TripJdbcRepository tripRepo,
            DispatchOfferJdbcRepository offerRepo,
            TripTelemetryJdbcRepository telemetryRepo,
            DispatchOfferDispatcher offerDispatcher,
            ApplicationEventPublisher eventPublisher,
            TimeProvider timeProvider
    ) {
        this.tripRepo = tripRepo;
        this.offerRepo = offerRepo;
        this.telemetryRepo = telemetryRepo;
        this.offerDispatcher = offerDispatcher;
        this.eventPublisher = eventPublisher;
        this.timeProvider = timeProvider;
    }

    @Transactional
    public void expireOfferAndAdvance(UUID tripId, UUID offerId) {
        // Strict lock order: trips FOR UPDATE -> dispatch_offers FOR UPDATE
        TripJdbcRepository.TripRow trip = tripRepo.findTripByIdForUpdate(tripId).orElse(null);
        DispatchOfferJdbcRepository.OfferRow offer = offerRepo.findOfferByIdForUpdate(tripId, offerId).orElse(null);
        if (trip == null || offer == null || !"PENDING".equals(offer.status())) {
            return;
        }
        Instant now = timeProvider.now();
        if (offer.expiresAt().isAfter(now)) {
            return;
        }
        offerRepo.updateOfferStatus(offerId, "EXPIRED", now);
        telemetryRepo.insertEvent(tripId, "OFFER_EXPIRED", trip.status(), trip.status(), offer.driverId(), "SYSTEM", null);
        eventPublisher.publishEvent(new TripDomainEvents.DispatchOfferCancelledEvent(
                offerId, tripId, offer.driverId(), "TIMEOUT"));

        if (trip.status() == TripStatus.SEARCHING_DRIVER) {
            offerDispatcher.advanceDispatchLocked(trip, now);
        }
    }

    @Transactional
    public void recoverStrandedSearchingTrip(UUID tripId) {
        TripJdbcRepository.TripRow trip = tripRepo.findTripByIdForUpdate(tripId).orElse(null);
        if (trip == null || trip.status() != TripStatus.SEARCHING_DRIVER || offerRepo.hasPendingOfferForTrip(tripId)) {
            return;
        }
        offerDispatcher.advanceDispatchLocked(trip, timeProvider.now());
    }
}
