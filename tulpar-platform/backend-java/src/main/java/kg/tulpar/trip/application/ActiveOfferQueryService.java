package kg.tulpar.trip.application;

import kg.tulpar.common.domain.GeoPoint;
import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.common.domain.enums.CarClass;
import kg.tulpar.common.domain.enums.OrderType;
import kg.tulpar.driver.domain.DriverDispatchQueryPort;
import kg.tulpar.trip.infrastructure.persistence.DispatchOfferJdbcRepository;
import kg.tulpar.trip.infrastructure.persistence.TripJdbcRepository;
import kg.tulpar.trip.infrastructure.persistence.TripStopJdbcRepository;
import kg.tulpar.trip.infrastructure.persistence.TripTelemetryJdbcRepository;
import kg.tulpar.trip.infrastructure.websocket.StompTripEventBroadcaster;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Recovers the currently pending dispatch offer for a driver after reconnect or app restart.
 */
@Service
public class ActiveOfferQueryService {

    public record ActiveOfferView(
            UUID offerId,
            UUID tripId,
            OrderType orderType,
            CarClass carClass,
            boolean womenOnly,
            long lockedFareMinorUnits,
            String currency,
            Integer pickupDistanceMeters,
            Integer pickupEtaSeconds,
            int tripDistanceMeters,
            StompTripEventBroadcaster.PickupBrief pickup,
            String dropoffAddress,
            int stopsCount,
            Instant expiresAt
    ) {
    }

    private final DispatchOfferJdbcRepository offerRepo;
    private final TripJdbcRepository tripRepo;
    private final TripStopJdbcRepository stopRepo;
    private final TripTelemetryJdbcRepository telemetryRepo;
    private final DriverDispatchQueryPort driverDispatchPort;
    private final TimeProvider timeProvider;

    public ActiveOfferQueryService(
            DispatchOfferJdbcRepository offerRepo,
            TripJdbcRepository tripRepo,
            TripStopJdbcRepository stopRepo,
            TripTelemetryJdbcRepository telemetryRepo,
            DriverDispatchQueryPort driverDispatchPort,
            TimeProvider timeProvider
    ) {
        this.offerRepo = offerRepo;
        this.tripRepo = tripRepo;
        this.stopRepo = stopRepo;
        this.telemetryRepo = telemetryRepo;
        this.driverDispatchPort = driverDispatchPort;
        this.timeProvider = timeProvider;
    }

    @Transactional(readOnly = true)
    public Optional<ActiveOfferView> getActiveOfferForDriver(UUID driverId) {
        Instant now = timeProvider.now();
        Optional<DispatchOfferJdbcRepository.OfferRow> offerOpt =
                offerRepo.findActivePendingOfferForDriver(driverId, now);
        if (offerOpt.isEmpty()) {
            return Optional.empty();
        }
        DispatchOfferJdbcRepository.OfferRow offer = offerOpt.get();
        Optional<TripJdbcRepository.TripRow> tripOpt = tripRepo.findTripById(offer.tripId());
        if (tripOpt.isEmpty()) {
            return Optional.empty();
        }
        TripJdbcRepository.TripRow trip = tripOpt.get();
        List<TripStopJdbcRepository.TripStopRow> stops = stopRepo.findStopsByTripId(trip.id());
        if (stops.isEmpty()) {
            return Optional.empty();
        }
        TripStopJdbcRepository.TripStopRow pickupStop = stops.getFirst();
        TripStopJdbcRepository.TripStopRow dropoffStop = stops.getLast();

        Integer pickupDist = null;
        Integer pickupEta = null;
        Optional<DriverDispatchQueryPort.DriverSnapshot> driverOpt = driverDispatchPort.getDriverSnapshot(driverId);
        if (driverOpt.isPresent() && driverOpt.get().lat() != null && driverOpt.get().lng() != null) {
            int straight = telemetryRepo.computeSegmentMeters(
                    new GeoPoint(driverOpt.get().lat(), driverOpt.get().lng()),
                    new GeoPoint(pickupStop.lat(), pickupStop.lng())
            );
            pickupDist = straight;
            pickupEta = TripEtaEstimator.estimatePickupEtaFromMeters(straight);
        }

        return Optional.of(new ActiveOfferView(
                offer.id(),
                trip.id(),
                trip.orderType(),
                trip.carClass(),
                trip.womenOnly(),
                trip.lockedFareMinorUnits(),
                trip.currency(),
                pickupDist,
                pickupEta,
                trip.plannedDistanceMeters(),
                new StompTripEventBroadcaster.PickupBrief(
                        pickupStop.address(), pickupStop.barrierCodeSnapshot(), pickupStop.lat(), pickupStop.lng()),
                dropoffStop.address(),
                stops.size(),
                offer.expiresAt()
        ));
    }
}
